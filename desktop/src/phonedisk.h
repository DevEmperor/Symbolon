// The storage of the phone, over a connection that stays open as long as it is needed. Every function blocks and may be
// called from any thread but the main one; one question at a time.
#pragma once

#include "channel.h"

#include <mutex>

namespace symbolon {

class PhoneDisk {
public:
    PhoneDisk(ChannelServer *channel, const Id &phone);
    ~PhoneDisk();
    PhoneDisk(const PhoneDisk &) = delete;

    // The answer has "ok"; if that is false, "error" says why. `blob` takes a picture that comes with it.
    QJsonObject ask(const QJsonObject &question, QByteArray *blob = nullptr);
    // Hands the contents to `sink` piece by piece; it returns false to stop. Returns the reason if it did not work.
    // `begin` hears how large the whole file is before the first piece.
    QString read(const QString &path, qint64 offset, qint64 length, const std::function<bool(View)> &sink, const std::function<void(qint64)> &begin = {});
    // Takes `size` bytes from `source`, which returns nothing if it cannot go on. `more` goes along with the question.
    QString write(const QString &path, qint64 size, qint64 time, const std::function<QByteArray()> &source, const QJsonObject &more = {}, QJsonObject *answered = nullptr);
    // Copies a file to `to` on this PC, which appears there only when it is complete, with its `time`. `progress` hears how much
    // has arrived since the last time and returns false to stop.
    QString save(const QString &path, const QString &to, qint64 time, const std::function<bool(qint64)> &progress);
    // From any thread: ends what is going on.
    void close();

private:
    // The socket belongs to the thread of the connection, which waits here until nobody needs it any more.
    struct Lease {
        std::mutex mutex;
        std::condition_variable wake;
        SecureSocket *socket = nullptr;
        bool answered = false;
        bool busy = false;
        bool over = false;
    };
    // As long as it exists, the socket does as well.
    struct Use {
        std::shared_ptr<Lease> lease;
        ~Use();
        SecureSocket *operator->() const { return lease->socket; }
        explicit operator bool() const { return lease != nullptr; }
    };

    std::unique_ptr<Use> open(QString &error);
    QJsonObject question(const QJsonObject &question, QByteArray *blob);
    QString lost();

    ChannelServer *const m_channel;
    const Id m_phone;
    std::mutex m_question;
    std::mutex m_leaseMutex;
    std::shared_ptr<Lease> m_lease;
};

}  // namespace symbolon
