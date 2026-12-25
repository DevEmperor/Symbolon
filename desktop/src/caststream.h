// A media stream of a phone: its screen, its camera or its microphone. See "Media" in docs/PROTOCOL.md.
//
// The connection has a thread of its own, which also decodes. If this PC is too slow, the receipts come late, and the
// phone leaves out pictures.
#pragma once

#include "channel.h"

#include <QImage>
#include <QJsonObject>
#include <QObject>

#include <atomic>
#include <chrono>
#include <functional>
#include <memory>
#include <mutex>

struct AVFrame;

namespace symbolon {

enum class Packet : uint8_t { Format = 0, Picture = 1, Key = 2, Sound = 3, Seen = 4, WantKey = 5, Change = 6, End = 7, Alive = 8, Input = 9, State = 10 };

class CastStream : public QObject {
    Q_OBJECT
public:
    // Asks the phone. `request` says what for, and what it should be like.
    static std::shared_ptr<CastStream> open(ChannelServer *channel, const Id &phone, const QJsonObject &request);

    void stop();
    // The network has cut it off. Without a word that it is over, the phone lets it go on when it is asked again.
    void drop();
    void change(const QJsonObject &what);
    void wantKey();
    QImage newest();
    // Nothing has come for longer than the phone ever says nothing.
    bool silent() const;

    // They are called in the thread of the connection, and only to be set under the lock.
    std::mutex hooks;
    std::function<void(View samples, bool stereo)> sound;
    std::function<void(Packet what, uint32_t time, View data)> copy;  // everything, as it comes
    std::function<void(const AVFrame *)> picture;                     // every picture that is not already outdated

    // Somebody looks at it in the window. Otherwise there is no newest().
    std::atomic<bool> seen = true;

signals:
    void asked();  // the phone has the question
    void begun();
    void format(const QJsonObject &what);
    void state(const QJsonObject &what);  // how the camera is set
    void fresh();                      // there is a newer picture
    void over(const QString &reason);  // once. Empty if it was stopped here

private:
    CastStream() = default;
    void run(const QJsonObject &request, SecureSocket &socket);
    void write(Packet what, View data);

    std::atomic<std::chrono::steady_clock::time_point> m_heard = std::chrono::steady_clock::now();

    std::mutex m_writing;  // for these two
    SecureSocket *m_socket = nullptr;
    bool m_stopped = false;

    std::mutex m_showing;  // and for these
    bool m_told = false;   // the window knows about the newest picture but has not taken it yet
    QImage m_newest;
};

}  // namespace symbolon
