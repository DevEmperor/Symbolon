#include "tls.h"

#include <QCryptographicHash>

#include <openssl/bio.h>
#include <openssl/evp.h>
#include <openssl/pem.h>
#include <openssl/rand.h>
#include <openssl/rsa.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>

#include <algorithm>
#include <climits>

#include <arpa/inet.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

namespace symbolon {

namespace {
template <auto free> struct Free {
    template <typename T> void operator()(T *thing) const { free(thing); }
};
using KeyHolder = std::unique_ptr<EVP_PKEY, Free<EVP_PKEY_free>>;
using CertificateHolder = std::unique_ptr<X509, Free<X509_free>>;
using BioHolder = std::unique_ptr<BIO, Free<BIO_free>>;

QString hashOf(X509 *certificate)
{
    unsigned char *der = nullptr;
    const int size = i2d_X509(certificate, &der);
    if (size <= 0)
        return {};
    const QByteArray hash = QCryptographicHash::hash(QByteArrayView(der, size), QCryptographicHash::Sha256);
    OPENSSL_free(der);
    return QString::fromLatin1(hash.toHex());
}

// The key and the certificate, one after the other
QByteArray make()
{
    const KeyHolder key(EVP_RSA_gen(2048));
    const CertificateHolder certificate(X509_new());
    if (!key || !certificate)
        return {};
    unsigned char serial[8];
    RAND_bytes(serial, sizeof serial);
    serial[0] = (serial[0] & 0x7f) | 1;
    BIGNUM *number = BN_bin2bn(serial, sizeof serial, nullptr);
    BN_to_ASN1_INTEGER(number, X509_get_serialNumber(certificate.get()));
    BN_free(number);
    X509_set_version(certificate.get(), X509_VERSION_3);
    // a clock that is a little slow must not make it invalid
    X509_gmtime_adj(X509_getm_notBefore(certificate.get()), -86400);
    X509_gmtime_adj(X509_getm_notAfter(certificate.get()), 86400L * 3650);
    // every device in the network can read it, so it says nothing about this PC
    const std::unique_ptr<X509_NAME, Free<X509_NAME_free>> name(X509_NAME_new());
    X509_NAME_add_entry_by_txt(name.get(), "CN", MBSTRING_ASC, reinterpret_cast<const unsigned char *>("Symbolon"), -1, -1, 0);
    X509_set_subject_name(certificate.get(), name.get());
    X509_set_issuer_name(certificate.get(), name.get());
    X509_set_pubkey(certificate.get(), key.get());
    const BioHolder out(BIO_new(BIO_s_mem()));
    if (X509_sign(certificate.get(), key.get(), EVP_sha256()) <= 0 || !PEM_write_bio_PrivateKey(out.get(), key.get(), nullptr, nullptr, 0, nullptr, nullptr)
        || !PEM_write_bio_X509(out.get(), certificate.get()))
        return {};
    char *data = nullptr;
    const long size = BIO_get_mem_data(out.get(), &data);
    return QByteArray(data, size);
}

void setTime(int fd, int seconds)
{
    const timeval time{seconds, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &time, sizeof time);
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &time, sizeof time);
}
}  // namespace

TlsIdentity::TlsIdentity(const QByteArray &text)
{
    if (text.isEmpty() || !read(text))
        read(make());
}

bool TlsIdentity::read(const QByteArray &text)
{
    if (text.isEmpty())
        return false;
    const BioHolder in(BIO_new_mem_buf(text.constData(), static_cast<int>(text.size())));
    const KeyHolder key(PEM_read_bio_PrivateKey(in.get(), nullptr, nullptr, nullptr));
    const CertificateHolder certificate(PEM_read_bio_X509(in.get(), nullptr, nullptr, nullptr));
    const std::shared_ptr<SSL_CTX> context(SSL_CTX_new(TLS_method()), SSL_CTX_free);
    if (!key || !certificate || !context || SSL_CTX_use_certificate(context.get(), certificate.get()) != 1 || SSL_CTX_use_PrivateKey(context.get(), key.get()) != 1)
        return false;
    SSL_CTX_set_min_proto_version(context.get(), TLS1_2_VERSION);
    SSL_CTX_set_mode(context.get(), SSL_MODE_AUTO_RETRY);
    // nobody has signed these certificates; whoever connects compares the hash
    SSL_CTX_set_verify(context.get(), SSL_VERIFY_NONE, nullptr);
    SSL_CTX_set_session_cache_mode(context.get(), SSL_SESS_CACHE_OFF);
    // many programs hang up without saying goodbye
    SSL_CTX_set_options(context.get(), SSL_OP_IGNORE_UNEXPECTED_EOF);
    m_context = context;
    m_text = text;
    m_fingerprint = hashOf(certificate.get());
    return true;
}

TlsSocket::TlsSocket(int fd, const TlsIdentity &identity, bool server) : m_fd(fd), m_ssl(SSL_new(identity.context()))
{
    SSL_set_fd(m_ssl, fd);
    if (server)
        SSL_set_accept_state(m_ssl);
    else
        SSL_set_connect_state(m_ssl);
}

TlsSocket::~TlsSocket()
{
    SSL_free(m_ssl);
    ::close(m_fd);
}

int dial(const QHostAddress &address, quint16 port, int seconds)
{
    const int fd = ::socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0)
        return -1;
    setTime(fd, seconds);
    sockaddr_in to{};
    to.sin_family = AF_INET;
    to.sin_port = htons(port);
    to.sin_addr.s_addr = htonl(address.toIPv4Address());
    if (::connect(fd, reinterpret_cast<sockaddr *>(&to), sizeof to) != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

std::unique_ptr<TlsSocket> TlsSocket::connect(const QHostAddress &address, quint16 port, const TlsIdentity &identity, int seconds)
{
    const int fd = dial(address, port, seconds);
    return fd < 0 ? nullptr : std::make_unique<TlsSocket>(fd, identity, false);
}

bool TlsSocket::handshake() { return SSL_do_handshake(m_ssl) == 1; }

QString TlsSocket::fingerprint() const
{
    const CertificateHolder certificate(SSL_get1_peer_certificate(m_ssl));
    return certificate ? hashOf(certificate.get()) : QString();
}

qint64 TlsSocket::read(char *out, qint64 most) { return SSL_read(m_ssl, out, static_cast<int>(std::min<qint64>(most, INT_MAX))); }

bool TlsSocket::write(QByteArrayView data)
{
    while (!data.isEmpty()) {
        const int n = SSL_write(m_ssl, data.data(), static_cast<int>(std::min<qint64>(data.size(), 1 << 20)));
        if (n <= 0)
            return false;
        data = data.sliced(n);
    }
    return true;
}

void TlsSocket::setTimeout(int seconds) { setTime(m_fd, seconds); }

void TlsSocket::finish()
{
    // to close while something unread is still there would throw away what was written last
    SSL_shutdown(m_ssl);
    ::shutdown(m_fd, SHUT_WR);
    setTime(m_fd, 2);
    char rest[16 * 1024];
    for (int i = 0; i < 400 && ::recv(m_fd, rest, sizeof rest, 0) > 0; ++i) {}
}

bool TlsSocket::gone() const
{
    pollfd ask{m_fd, POLLRDHUP, 0};
    return ::poll(&ask, 1, 0) > 0 && (ask.revents & (POLLRDHUP | POLLHUP | POLLERR | POLLNVAL));
}

void TlsSocket::shutdown() { ::shutdown(m_fd, SHUT_RDWR); }

}  // namespace symbolon
