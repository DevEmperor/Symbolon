// What one phone sees of this PC: pictures of a screen, its sound, and the finger on the picture as the pointer.
// See "Media" in docs/PROTOCOL.md.
//
// There is no queue: the next picture is only taken and encoded once the phone has seen enough of those before it. On a slow
// connection it gets fewer of them, but never old ones.
#pragma once

#include "channel.h"
#include "screensource.h"
#include "videoencoder.h"

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <memory>
#include <mutex>

namespace symbolon {

class SoundTap;

class ScreenShow {
public:
    explicit ScreenShow(const QJsonObject &request);
    ~ScreenShow();

    bool withPicture() const { return m_withPicture; }
    bool secondScreen() const { return m_secondScreen; }
    bool ofCamera() const { return m_ofCamera; }
    int fps() const { return m_fps; }

    // In the thread of the connection, until it is over.
    void run(SecureSocket &socket, bool dryRun);  // dryRun: a tone instead of the real sound

    // From any thread. The source has to live until run() is over, which is what wait() waits for.
    void begin(ScreenSource *source);
    void refuse(const QString &why);
    void stop(const QString &why);
    void wait();

private:
    using Clock = std::chrono::steady_clock;

    void send();
    void hangUp();
    void show();
    void heard(const Bytes &packet);
    void point(Reader &reader);
    bool write(uint8_t kind, uint32_t number, View data);
    uint32_t picture(uint8_t kind, View data);
    void tellFormat(QSize picture);
    void sound(bool on);
    bool full() const;
    void adapt(bool held);

    bool m_withPicture = true;
    bool m_secondScreen = false;
    bool m_ofCamera = false;
    bool m_dryRun = false;

    std::mutex m_mutex;  // for everything up to the next empty line
    std::condition_variable m_wake;
    enum class State { Waiting, Running, Refused, Stopped } m_state = State::Waiting;
    QString m_reason;
    ScreenSource *m_source = nullptr;
    SecureSocket *m_socket = nullptr;
    bool m_heardAll = false;
    bool m_finished = false;
    int m_longest = 1600;
    int m_fps = 30;
    int m_most = 8'000'000;
    int m_monitor = 0;
    bool m_paused = false;
    bool m_soundWanted = false;
    bool m_changed = false;
    bool m_key = false;
    struct Flying {
        uint32_t number;
        Clock::time_point at;
    };
    std::deque<Flying> m_flying;
    Clock::duration m_trip = std::chrono::milliseconds(60);  // there and back, at its best

    std::mutex m_writing;
    uint32_t m_number = 0;

    // only the thread that sends
    VideoEncoder m_encoder;
    int m_rate = 0;
    int m_held = 0;
    int m_shown = 0;
    bool m_outside = false;  // the phone is not in the Wi-Fi
    Clock::time_point m_judged;
    Clock::time_point m_calmSince;
    size_t m_sent = 0;  // bytes since then
    Clock::duration m_quiet = std::chrono::seconds(20);
    std::atomic<Clock::time_point> m_quietUntil = Clock::time_point();  // no sound before that
    std::unique_ptr<SoundTap> m_tap;
    std::array<bool, 3> m_buttons{};  // only the thread of the connection
};

}  // namespace symbolon
