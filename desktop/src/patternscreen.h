// Two monitors that do not exist, for tests: the left one with a square that moves, the right one stands still.
#pragma once

#include "screensource.h"

#include <condition_variable>
#include <functional>
#include <mutex>
#include <vector>

namespace symbolon {

class PatternScreen : public ScreenSource {
    Q_OBJECT
public:
    explicit PatternScreen(std::function<void(const QString &)> note, bool pointer = true) : m_note(std::move(note)), m_pointer(pointer) {}

    void begin(int fps) override;
    QList<Monitor> monitors() const override { return {{QStringLiteral("Left"), {1280, 720}}, {QStringLiteral("Right"), {600, 900}}}; }
    void choose(int monitor) override;
    bool take(Frame &frame, std::chrono::milliseconds patience) override;
    void give() override {}
    void wake() override;
    bool canPoint() const override { return m_pointer; }
    void move(double x, double y) override;
    void button(int index, bool down) override;
    void wheel(int vertical, int horizontal) override;

private:
    const std::function<void(const QString &)> m_note;
    const bool m_pointer;
    std::mutex m_mutex;
    std::condition_variable m_wake;
    bool m_woken = false;
    std::chrono::milliseconds m_interval{33};
    std::chrono::steady_clock::time_point m_next;
    int m_monitor = 0;
    int m_count = 0;
    bool m_drawn = false;  // the one that stands still has been shown
    std::vector<uint32_t> m_pixels;
};

}  // namespace symbolon
