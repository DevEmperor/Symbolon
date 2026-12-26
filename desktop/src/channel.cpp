#include "channel.h"

#include <QJsonDocument>

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstring>

#include <arpa/inet.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <unistd.h>

namespace symbolon {

namespace {
constexpr size_t kLargestPiece = 8 * 1024 * 1024;
constexpr auto kAlive = std::chrono::seconds(30);
constexpr int kSilence = 75;  // seconds without a word from the phone
constexpr auto kTicketTime = std::chrono::seconds(20);
constexpr auto kStuck = std::chrono::seconds(4);

bool readAll(int fd, uint8_t *out, size_t n)
{
    while (n > 0) {
        const ssize_t got = ::recv(fd, out, n, 0);
        if (got < 0 && errno == EINTR)
            continue;
        if (got <= 0)
            return false;
        out += got;
        n -= static_cast<size_t>(got);
    }
    return true;
}

bool writeAll(int fd, const uint8_t *data, size_t n)
{
    while (n > 0) {
        const ssize_t put = ::send(fd, data, n, MSG_NOSIGNAL);
        if (put < 0 && errno == EINTR)
            continue;
        if (put <= 0)
            return false;
        data += put;
        n -= static_cast<size_t>(put);
    }
    return true;
}

std::array<uint8_t, 4> lengthBytes(size_t n)
{
    return {static_cast<uint8_t>(n >> 24), static_cast<uint8_t>(n >> 16), static_cast<uint8_t>(n >> 8), static_cast<uint8_t>(n)};
}

size_t toLength(const std::array<uint8_t, 4> &b) { return size_t(b[0]) << 24 | size_t(b[1]) << 16 | size_t(b[2]) << 8 | b[3]; }

void setSocketTimeout(int fd, int option, int seconds)
{
    const timeval time{seconds, 0};
    setsockopt(fd, SOL_SOCKET, option, &time, sizeof time);
}
}  // namespace

// --- a browser --------------------------------------------------------------------------------------------

PlainSocket::~PlainSocket() { ::close(m_fd); }

qint64 PlainSocket::read(char *out, qint64 most)
{
    ssize_t got;
    do
        got = ::recv(m_fd, out, static_cast<size_t>(most), 0);
    while (got < 0 && errno == EINTR);
    return got;
}

bool PlainSocket::write(QByteArrayView data) { return writeAll(m_fd, reinterpret_cast<const uint8_t *>(data.data()), static_cast<size_t>(data.size())); }

void PlainSocket::setTimeout(int seconds)
{
    setSocketTimeout(m_fd, SO_RCVTIMEO, seconds);
    setSocketTimeout(m_fd, SO_SNDTIMEO, seconds);
}

void PlainSocket::finish()
{
    // to close while something unread is still there would throw away what was written last
    ::shutdown(m_fd, SHUT_WR);
    setSocketTimeout(m_fd, SO_RCVTIMEO, 2);
    char rest[16 * 1024];
    for (int i = 0; i < 400 && read(rest, sizeof rest) > 0; ++i) {}
}

void PlainSocket::shutdown() { ::shutdown(m_fd, SHUT_RDWR); }

// --- one connection ---------------------------------------------------------------------------------------

SecureSocket::SecureSocket(int fd, View receiveKey, View sendKey) : m_fd(fd), m_in(receiveKey), m_out(sendKey) {}

SecureSocket::~SecureSocket() { ::close(m_fd); }

std::optional<Bytes> SecureSocket::read()
{
    std::array<uint8_t, 4> head;
    if (!readAll(m_fd, head.data(), head.size()))
        return {};
    const size_t length = toLength(head);
    if (length < 16 || length > kLargestPiece)
        return {};
    Bytes sealed(length);
    if (!readAll(m_fd, sealed.data(), length))
        return {};
    return m_in.open(m_readCount++, head, sealed);
}

bool SecureSocket::write(View plain)
{
    const auto head = lengthBytes(plain.size() + 16);
    Bytes sealed = m_out.seal(m_writeCount++, head, plain);
    sealed.insert(sealed.begin(), head.begin(), head.end());
    m_writing = std::chrono::steady_clock::now().time_since_epoch().count();
    const bool sent = writeAll(m_fd, sealed.data(), sealed.size());
    m_writing = 0;
    return sent;
}

void SecureSocket::expect(bool more) { m_awaiting = more ? std::chrono::steady_clock::now().time_since_epoch().count() : 0; }

bool SecureSocket::stuck() const
{
    const auto now = std::chrono::steady_clock::now().time_since_epoch();
    return std::ranges::any_of(std::array{m_writing.load(), m_awaiting.load()}, [&](const auto since) {
        return since > 0 && now - std::chrono::steady_clock::duration(since) > kStuck;
    });
}

std::optional<Message> SecureSocket::readMessage()
{
    const auto plain = read();
    if (!plain)
        return {};
    Reader reader(*plain);
    const View json = reader.raw(reader.u32());
    if (!reader.ok)
        return {};
    const View blob = reader.raw(reader.left());
    return Message{QJsonDocument::fromJson(QByteArray(reinterpret_cast<const char *>(json.data()), static_cast<qsizetype>(json.size()))).object(),
                   QByteArray(reinterpret_cast<const char *>(blob.data()), static_cast<qsizetype>(blob.size()))};
}

bool SecureSocket::writeMessage(const Message &message)
{
    const QByteArray json = QJsonDocument(message.body).toJson(QJsonDocument::Compact);
    const auto view = [](const QByteArray &bytes) { return View(reinterpret_cast<const uint8_t *>(bytes.constData()), static_cast<size_t>(bytes.size())); };
    Writer w;
    w.data.reserve(static_cast<size_t>(json.size() + message.blob.size()) + 4);
    w.u32(static_cast<uint32_t>(json.size())).raw(view(json)).raw(view(message.blob));
    return write(w.data);
}

void SecureSocket::setTimeout(int seconds) { setSocketTimeout(m_fd, SO_RCVTIMEO, seconds); }

bool SecureSocket::pending() const
{
    int bytes = 0;
    return ::ioctl(m_fd, FIONREAD, &bytes) == 0 && bytes > 4;
}

void SecureSocket::finish() { ::shutdown(m_fd, SHUT_WR); }

void SecureSocket::shutdown() { ::shutdown(m_fd, SHUT_RDWR); }

// --- the server -------------------------------------------------------------------------------------------

ChannelServer::ChannelServer(QObject *parent) : QObject(parent)
{
    qRegisterMetaType<Message>();
}

ChannelServer::~ChannelServer() { stop(); }

bool ChannelServer::start(uint16_t port, QString &error)
{
    m_listener = ::socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
    const int on = 1;
    setsockopt(m_listener, SOL_SOCKET, SO_REUSEADDR, &on, sizeof on);
    sockaddr_in address{};
    address.sin_family = AF_INET;
    address.sin_port = htons(port);
    address.sin_addr.s_addr = htonl(INADDR_ANY);
    if (::bind(m_listener, reinterpret_cast<sockaddr *>(&address), sizeof address) != 0 || ::listen(m_listener, 16) != 0) {
        error = QString::fromLocal8Bit(std::strerror(errno));
        ::close(m_listener);
        m_listener = -1;
        return false;
    }
    m_running = true;
    m_acceptor = std::thread([this] { accept(); });
    return true;
}

void ChannelServer::stop()
{
    if (!m_running.exchange(false))
        return;
    ::shutdown(m_listener, SHUT_RDWR);
    {
        const std::scoped_lock lock(m_mutex);
        for (const auto &[phone, weak] : m_sockets) {
            if (const auto socket = weak.lock())
                socket->shutdown();
        }
        for (const auto &weak : m_browsers) {
            if (const auto socket = weak.lock())
                socket->shutdown();
        }
        for (const auto &[phone, control] : m_controls) {
            const std::scoped_lock inner(control->mutex);
            control->over = true;
            control->wake.notify_all();
        }
    }
    m_acceptor.join();
    for (Worker &worker : m_workers)
        worker.thread.join();
    m_workers.clear();
    ::close(m_listener);
    m_listener = -1;
    expireTickets(true);
}

void ChannelServer::setDevices(const std::vector<Device> &devices)
{
    const std::scoped_lock lock(m_mutex);
    m_devices = devices;
}

void ChannelServer::send(const Id &phone, const QJsonObject &body, const QByteArray &blob)
{
    const std::scoped_lock lock(m_mutex);
    const auto found = m_controls.find(phone);
    if (found == m_controls.end())
        return;
    const std::scoped_lock inner(found->second->mutex);
    found->second->queue.push_back({body, blob});
    found->second->wake.notify_all();
}

void ChannelServer::openStream(const Id &phone, StreamHandler handler, std::function<void()> failed)
{
    uint32_t number = 0;
    {
        const std::scoped_lock lock(m_mutex);
        if (m_controls.contains(phone)) {
            do
                randomBytes(reinterpret_cast<uint8_t *>(&number), sizeof number);
            while (number == 0 || m_tickets.contains(number));
            m_tickets[number] = {phone, std::move(handler), std::move(failed), std::chrono::steady_clock::now() + kTicketTime};
        }
    }
    if (number == 0) {
        if (failed)
            failed();
        return;
    }
    send(phone, {{QStringLiteral("type"), QStringLiteral("stream")}, {QStringLiteral("ticket"), static_cast<qint64>(number)}});
}

void ChannelServer::disconnectPhone(const Id &phone)
{
    const std::scoped_lock lock(m_mutex);
    if (const auto found = m_controls.find(phone); found != m_controls.end())
        found->second->socket->shutdown();
}

void ChannelServer::expireTickets(bool all)
{
    std::vector<std::function<void()>> failed;
    {
        const std::scoped_lock lock(m_mutex);
        const auto now = std::chrono::steady_clock::now();
        for (auto it = m_tickets.begin(); it != m_tickets.end();) {
            if (all || it->second.until < now || !m_controls.contains(it->second.phone)) {
                failed.push_back(std::move(it->second.failed));
                it = m_tickets.erase(it);
            } else {
                ++it;
            }
        }
    }
    for (const auto &call : failed) {
        if (call)
            call();
    }
}

void ChannelServer::accept()
{
    while (m_running) {
        pollfd wait{m_listener, POLLIN, 0};
        ::poll(&wait, 1, 1000);
        expireTickets();
        std::erase_if(m_workers, [](Worker &worker) {
            if (!*worker.done)
                return false;
            worker.thread.join();
            return true;
        });
        if (!m_running || !(wait.revents & POLLIN))
            continue;
        sockaddr_in from{};
        socklen_t size = sizeof from;
        const int fd = ::accept4(m_listener, reinterpret_cast<sockaddr *>(&from), &size, SOCK_CLOEXEC);
        if (fd < 0)
            continue;
        if (m_workers.size() > 200) {
            ::close(fd);
            continue;
        }
        char text[INET_ADDRSTRLEN] = {};
        inet_ntop(AF_INET, &from.sin_addr, text, sizeof text);
        const auto done = std::make_shared<std::atomic<bool>>(false);
        m_workers.push_back({std::thread([this, fd, address = QString::fromLatin1(text), done] {
                                 serve(fd, address);
                                 *done = true;
                             }),
                             done});
    }
}

// The same exchange as for the pointer (see Engine::handleHello), once per connection.
void ChannelServer::serve(int fd, const QString &address)
{
    const int on = 1;
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &on, sizeof on);
    const unsigned unanswered = 20'000;
    setsockopt(fd, IPPROTO_TCP, TCP_USER_TIMEOUT, &unanswered, sizeof unanswered);
    setSocketTimeout(fd, SO_RCVTIMEO, 10);
    setSocketTimeout(fd, SO_SNDTIMEO, 30);
    if (address == QLatin1StringView(kOutside)) {
        // the system would take megabytes, and they are far from being on the phone
        const int enough = 64 * 1024;
        setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &enough, sizeof enough);
    }

    std::array<char, 4> greeting{};
    if (m_web && ::recv(fd, greeting.data(), greeting.size(), MSG_PEEK | MSG_WAITALL) == ssize_t(greeting.size())
        && std::ranges::any_of(std::array{"GET ", "HEAD", "POST"}, [&](const char *verb) { return std::equal(greeting.begin(), greeting.end(), verb); })) {
        const auto socket = std::make_shared<PlainSocket>(fd);
        {
            const std::scoped_lock lock(m_mutex);
            std::erase_if(m_browsers, [](const auto &weak) { return weak.expired(); });
            m_browsers.push_back(socket);
        }
        // somebody may think for a while about where to save something, and the browser reads nothing until then
        const unsigned patient = 600'000;
        setsockopt(fd, IPPROTO_TCP, TCP_USER_TIMEOUT, &patient, sizeof patient);
        if (m_running)
            m_web(*socket, address);
        return;
    }

    constexpr size_t kHelloSize = 4 + 16 + 65 + 16 + 4 + 32;
    Bytes hello(kHelloSize);
    if (!readAll(fd, hello.data(), hello.size())) {
        ::close(fd);
        return;
    }
    Reader reader(hello);
    const View head = reader.raw(kHeader);
    const Id phone = reader.array<16>();
    const PublicKey phonePublic = reader.array<65>();
    const Nonce phoneNonce = reader.array<16>();
    const uint32_t ticket = reader.u32();
    const size_t signedLength = reader.position();
    const Key mac = reader.array<32>();
    if (head[0] != 'S' || head[1] != 'Y' || head[2] != kVersion || head[3] != ChannelHello) {
        ::close(fd);
        return;
    }

    std::optional<Key> key;
    bool apart = false;
    {
        const std::scoped_lock lock(m_mutex);
        const auto found = std::ranges::find(m_devices, phone, &Device::id);
        if (found != m_devices.end()) {
            key = found->key;
            apart = found->apart;
        }
    }
    if (!key || !equalConstantTime(mac, hmac(*key, {asBytes("channel"), View(hello).first(signedLength)}))) {
        const Bytes answer = Writer::packet(Unknown).raw(phone).raw(phoneNonce).data;
        writeAll(fd, answer.data(), answer.size());
        ::close(fd);
        return;
    }
    const KeyPair keys;
    const auto shared = keys.agree(phonePublic);
    if (!shared) {
        ::close(fd);
        return;
    }
    const Nonce nonce = randomArray<16>();
    Bytes secret(shared->begin(), shared->end());
    secret.insert(secret.end(), key->begin(), key->end());
    Bytes salt(phoneNonce.begin(), phoneNonce.end());
    salt.insert(salt.end(), nonce.begin(), nonce.end());
    const Bytes sessionKeys = hkdf(secret, salt, "symbolon channel", 64);

    Writer w = Writer::packet(ChannelWelcome);
    w.raw(phone).raw(keys.publicKey()).raw(nonce);
    w.raw(hmac(*key, {asBytes("channel welcome"), hello, w.data}));
    if (!writeAll(fd, w.data.data(), w.data.size())) {
        ::close(fd);
        return;
    }

    const auto socket = std::make_shared<SecureSocket>(fd, View(sessionKeys).first(32), View(sessionKeys).last(32));
    socket->outside = address == QLatin1StringView(kOutside);
    {
        const std::scoped_lock lock(m_mutex);
        std::erase_if(m_sockets, [](const auto &entry) { return entry.second.expired(); });
        m_sockets.emplace_back(phone, socket);
    }
    if (!m_running)
        return;
    // Only somebody who has the keys gets further than this: the first piece has to be right.
    const auto first = socket->readMessage();
    if (!first)
        return;
    if (apart) {
        // disconnected by hand: it learns that this is meant so, and stops asking all the time
        socket->writeMessage({{{QStringLiteral("type"), QStringLiteral("apart")}}, {}});
        return;
    }
    if (first->type() == QLatin1String("control")) {
        runControl(phone, address, socket);
    } else if (ticket != 0) {
        StreamHandler handler;
        {
            const std::scoped_lock lock(m_mutex);
            const auto found = m_tickets.find(ticket);
            if (found == m_tickets.end() || found->second.phone != phone)
                return;
            handler = std::move(found->second.handler);
            m_tickets.erase(found);
        }
        socket->setTimeout(60);
        handler(*socket);
    } else if (m_phoneStream) {
        socket->setTimeout(60);
        m_phoneStream(phone, *first, *socket);
    }
}

void ChannelServer::runControl(const Id &phone, const QString &address, std::shared_ptr<SecureSocket> socket)
{
    const auto control = std::make_shared<Control>();
    control->socket = socket;
    std::shared_ptr<Control> before;
    {
        const std::scoped_lock lock(m_mutex);
        before = std::exchange(m_controls[phone], control);
        // After an interruption, what was going on before can take half a minute to notice that the phone is back. Starting again is faster.
        for (const auto &[whose, weak] : m_sockets) {
            if (const auto stream = weak.lock(); stream && whose == phone && stream->stuck())
                stream->shutdown();
        }
    }
    if (before)
        before->socket->shutdown();
    socket->setTimeout(kSilence);
    emit opened(phone, address);

    std::thread writer([control] {
        std::unique_lock lock(control->mutex);
        while (!control->over) {
            if (!control->wake.wait_for(lock, kAlive, [&] { return control->over || !control->queue.empty(); }))
                control->queue.push_back({{{QStringLiteral("type"), QStringLiteral("alive")}}, {}});
            while (!control->over && !control->queue.empty()) {
                const Message message = std::move(control->queue.front());
                control->queue.pop_front();
                lock.unlock();
                const bool sent = control->socket->writeMessage(message);
                lock.lock();
                if (!sent) {
                    control->over = true;
                    control->socket->shutdown();
                }
            }
        }
    });

    while (const auto message = socket->readMessage()) {
        if (message->type() != QLatin1String("alive")) {
            emit received(phone, *message);
        } else if (message->body[QStringLiteral("ask")].toBool()) {
            // somebody looks at the phone and wants to see at once when this PC is gone
            const std::scoped_lock lock(control->mutex);
            control->queue.push_back({{{QStringLiteral("type"), QStringLiteral("alive")}, {QStringLiteral("answer"), true}}, {}});
            control->wake.notify_all();
        }
    }

    {
        const std::scoped_lock lock(control->mutex);
        control->over = true;
        control->wake.notify_all();
    }
    writer.join();
    bool last = false;
    {
        const std::scoped_lock lock(m_mutex);
        const auto found = m_controls.find(phone);
        if (found != m_controls.end() && found->second == control) {
            m_controls.erase(found);
            last = true;
        }
    }
    if (last)
        emit closed(phone);
}

}  // namespace symbolon
