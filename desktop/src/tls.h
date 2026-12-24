// TLS for the talk with LocalSend, on blocking sockets. Both sides have a certificate they made themselves; its hash is how
// they know each other.
#pragma once

#include <QByteArray>
#include <QHostAddress>
#include <QString>

#include <memory>

typedef struct ssl_ctx_st SSL_CTX;
typedef struct ssl_st SSL;

namespace symbolon {

// A connection that waits this long at most, also later on. -1 if nobody answers.
int dial(const QHostAddress &address, quint16 port, int seconds);

class TlsIdentity {
public:
    // Reads what text() has written; makes a new one if there is nothing or it cannot be read.
    explicit TlsIdentity(const QByteArray &text = {});
    bool valid() const { return m_context != nullptr; }
    QByteArray text() const { return m_text; }          // with the private key
    QString fingerprint() const { return m_fingerprint; }  // SHA-256 of the certificate, in hex
    SSL_CTX *context() const { return m_context.get(); }

private:
    bool read(const QByteArray &text);
    std::shared_ptr<SSL_CTX> m_context;
    QByteArray m_text;
    QString m_fingerprint;
};

// Blocks, except for shutdown().
class TlsSocket {
public:
    TlsSocket(int fd, const TlsIdentity &identity, bool server);
    ~TlsSocket();
    TlsSocket(const TlsSocket &) = delete;

    // Nothing if nobody answers there.
    static std::unique_ptr<TlsSocket> connect(const QHostAddress &address, quint16 port, const TlsIdentity &identity, int seconds);

    int line() const { return m_fd; }
    bool handshake();
    QString fingerprint() const;   // of the other side
    qint64 read(char *out, qint64 most);
    bool write(QByteArrayView data);
    void setTimeout(int seconds);  // for both directions
    void finish();                 // nothing more will be written
    bool gone() const;             // the other side has hung up
    void shutdown();               // from any thread

private:
    const int m_fd;
    SSL *m_ssl = nullptr;
};

}  // namespace symbolon
