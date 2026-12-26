// The lasting connection to every paired phone (TCP): messages in both directions, and extra connections for files.
//
// Each connection has a thread of its own that may block. Signals arrive in the main thread as queued calls.
#pragma once

#include "crypto.h"
#include "store.h"

#include <QByteArray>
#include <QJsonObject>
#include <QObject>

#include <atomic>
#include <condition_variable>
#include <functional>
#include <list>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <thread>

namespace symbolon {

struct Message {
    QJsonObject body;
    QByteArray blob;  // a picture that belongs to it, for example

    QString type() const { return body[QStringLiteral("type")].toString(); }
    QString text(const char *key) const { return body[QLatin1StringView(key)].toString(); }
};

// Whole pieces, encrypted, in order. One thread may read while another one writes.
class SecureSocket {
public:
    static constexpr size_t kPiece = 256 * 1024;  // for the contents of files

    SecureSocket(int fd, View receiveKey, View sendKey);
    ~SecureSocket();
    SecureSocket(const SecureSocket &) = delete;

    std::optional<Bytes> read();  // nothing if the connection is over
    bool write(View plain);
    std::optional<Message> readMessage();
    bool writeMessage(const Message &message);
    void setTimeout(int seconds);  // for reading
    bool pending() const;          // more has already arrived
    void finish();                 // nothing more will be written. The other side still gets everything up to here
    void shutdown();               // from any thread: ends a blocked read or write
    void expect(bool more);        // the other side has announced more, and sends it without a break
    bool stuck() const;            // from any thread: for seconds, nothing has moved, although there is something to write or to expect
    bool outside = false;          // the phone is not in the Wi-Fi, see far.h

private:
    std::atomic<std::chrono::steady_clock::rep> m_writing = 0;  // since when, or 0
    std::atomic<std::chrono::steady_clock::rep> m_awaiting = 0;
    const int m_fd;
    Cipher m_in;
    Cipher m_out;
    uint64_t m_readCount = 0;
    uint64_t m_writeCount = 0;
};

// A connection of somebody who does not speak the protocol above, such as a browser. Blocks as well.
class PlainSocket {
public:
    explicit PlainSocket(int fd) : m_fd(fd) {}
    ~PlainSocket();
    PlainSocket(const PlainSocket &) = delete;

    qint64 read(char *out, qint64 most);  // 0 or less if nothing more comes
    bool write(QByteArrayView data);
    void setTimeout(int seconds);         // for both directions
    void finish();                        // nothing more will be written; waits a moment until the other side has it all
    void shutdown();                      // from any thread

private:
    const int m_fd;
};

class ChannelServer : public QObject {
    Q_OBJECT
public:
    using WebHandler = std::function<void(PlainSocket &, const QString &address)>;
    // Both run in a thread of their own; when they return, the connection is closed.
    using StreamHandler = std::function<void(SecureSocket &)>;
    using PhoneStreamHandler = std::function<void(const Id &phone, const Message &request, SecureSocket &)>;

    explicit ChannelServer(QObject *parent = nullptr);
    ~ChannelServer() override;

    bool start(uint16_t port, QString &error);
    void stop();
    void setDevices(const std::vector<Device> &devices);
    void setPhoneStreamHandler(PhoneStreamHandler handler) { m_phoneStream = std::move(handler); }
    // Browsers knock on the same port, so that one gap in a firewall is enough. Both before start().
    void setWebHandler(WebHandler handler) { m_web = std::move(handler); }

    void send(const Id &phone, const QJsonObject &body, const QByteArray &blob = {});
    // Asks the phone for an extra connection. `failed` is called instead (in any thread) if none comes.
    void openStream(const Id &phone, StreamHandler handler, std::function<void()> failed = {});
    void disconnectPhone(const Id &phone);

signals:
    void opened(const symbolon::Id &phone, const QString &address);
    void closed(const symbolon::Id &phone);
    void received(const symbolon::Id &phone, const symbolon::Message &message);

private:
    struct Control {
        std::shared_ptr<SecureSocket> socket;
        std::mutex mutex;
        std::condition_variable wake;
        std::list<Message> queue;
        bool over = false;
    };
    struct Ticket {
        Id phone;
        StreamHandler handler;
        std::function<void()> failed;
        std::chrono::steady_clock::time_point until;
    };
    struct Worker {
        std::thread thread;
        std::shared_ptr<std::atomic<bool>> done;
    };

    void accept();
    void serve(int fd, const QString &address);
    void runControl(const Id &phone, const QString &address, std::shared_ptr<SecureSocket> socket);
    void expireTickets(bool all = false);

    int m_listener = -1;
    std::atomic<bool> m_running = false;
    std::thread m_acceptor;
    std::list<Worker> m_workers;  // accept thread only
    PhoneStreamHandler m_phoneStream;
    WebHandler m_web;

    std::mutex m_mutex;           // for everything below
    std::list<std::weak_ptr<PlainSocket>> m_browsers;
    std::vector<Device> m_devices;
    std::map<Id, std::shared_ptr<Control>> m_controls;
    std::map<uint32_t, Ticket> m_tickets;
    std::list<std::pair<Id, std::weak_ptr<SecureSocket>>> m_sockets;
};

}  // namespace symbolon

Q_DECLARE_METATYPE(symbolon::Message)
