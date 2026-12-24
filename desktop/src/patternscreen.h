// Two monitors that do not exist, for tests: the left one with a square that moves, the right one stands still. With the file of
// a picture in SYMBOLON_TEST_SCREEN there is a single one that shows it, see tools/pictures.
#pragma once

#include "screensource.h"

#include <QImage>
#include <condition_variable>
#include <functional>
#include <mutex>
#include <vector>

namespace symbolon {

class PatternScreen : public ScreenSource {
    Q_OBJECT
public:
    explicit PatternScreen(std::function<void(const QString &)> note, bool pointer = true);

    void begin(int fps) override;
    QList<Monitor> monitors() const override;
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
    const QImage m_picture;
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
