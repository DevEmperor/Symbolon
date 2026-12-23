// Plays the phone's movement back evenly, no matter how unevenly the packets arrive.
//
// Every sample says when it was measured. The PC finds out how far its clock is from the phone's
// (the fastest packets tell), adds a small delay that covers the usual jitter, and then moves along
// the samples in the phone's own rhythm. On good Wi-Fi the delay settles at about 8 ms.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <deque>

namespace symbolon {

// Running totals: x and y in pixels, the others in 1/120 wheel notches.
struct Motion {
    double x = 0, y = 0;
    double scrollX = 0, scrollY = 0;
    double zoom = 0;

    bool operator==(const Motion &) const = default;
};

class Playback {
public:
    static constexpr double kMaxDelay = 30'000;

    void reset() { *this = Playback(); }

    // Any packet, moving or not, tells how far the clocks are apart. Times in µs.
    void observe(int64_t phoneTime, int64_t now)
    {
        const int64_t offset = now - phoneTime;
        if (!m_haveOffset || now - m_windowStart > 2'000'000) {
            m_previousMin = m_haveOffset ? m_currentMin : offset;
            m_currentMin = offset;
            m_windowStart = now;
            m_haveOffset = true;
        }
        m_currentMin = std::min(m_currentMin, offset);
    }

    void add(int64_t time, int64_t now, const Motion &total)
    {
        observe(time, now);
        if (total == m_target || time <= m_lastTime) {
            // nothing new, or overtaken by a newer packet; still take over what changed without its own time
            if (time == m_lastTime && !m_queue.empty())
                m_queue.back().total = m_target = total;
            else if (time == m_lastTime)
                push(time + 1, total);
            return;
        }
        const double late = static_cast<double>(now - time - minOffset());
        m_late += late > m_late ? 0.9 * 600 : -0.1 * 600;  // moves towards the 90th percentile
        m_late = std::clamp(m_late, 500.0, 24'000.0);

        const auto gap = static_cast<double>(time - m_lastTime);
        if (gap < 50'000)
            m_spacing += (std::clamp(gap, 2'000.0, 17'000.0) - m_spacing) * 0.1;

        if (m_queue.empty()) {
            // starts from rest: begin one interval before this sample instead of long ago
            m_from = {std::max(m_lastTime, time - static_cast<int64_t>(m_spacing)), m_position};
            m_clock = std::max<double>(m_from.time, std::min<double>(m_from.time, wanted(now)));
            m_lastAdvance = now;
        }
        push(time, total);
    }

    // A click happened at this exact place: be there now.
    void jumpTo(int64_t time, double x, double y)
    {
        while (!m_queue.empty() && m_queue.front().time <= time) {
            m_position = m_queue.front().total;
            m_queue.pop_front();
        }
        m_position.x = x;
        m_position.y = y;
        m_from = {time, m_position};
        m_clock = std::max<double>(m_clock, time);
        m_lastTime = std::max(m_lastTime, time);
        if (m_queue.empty()) {
            m_target.x = x;
            m_target.y = y;
        }
    }

    bool moving() const { return !m_queue.empty(); }
    const Motion &position() const { return m_position; }
    double delay() const { return std::min(m_late + m_spacing, kMaxDelay); }

    const Motion &advance(int64_t now)
    {
        const double elapsed = std::clamp<double>(now - m_lastAdvance, 0, 20'000);
        m_lastAdvance = now;
        // a little faster when behind, a little slower when ahead, never a visible jump
        const double behind = wanted(now) - m_clock;
        m_clock += elapsed * (1 + std::clamp(behind / 30'000, -0.2, 3.0));

        while (!m_queue.empty() && m_queue.front().time <= m_clock) {
            m_from = m_queue.front();
            m_position = m_from.total;
            m_queue.pop_front();
        }
        if (m_queue.empty()) {
            m_clock = std::min<double>(m_clock, m_lastTime);
            return m_position;
        }
        const Sample &to = m_queue.front();
        const double span = std::max<double>(1, to.time - m_from.time);
        const double t = std::clamp((m_clock - m_from.time) / span, 0.0, 1.0);
        const auto mix = [t](double a, double b) { return a + (b - a) * t; };
        m_position = {mix(m_from.total.x, to.total.x), mix(m_from.total.y, to.total.y),
                      mix(m_from.total.scrollX, to.total.scrollX), mix(m_from.total.scrollY, to.total.scrollY),
                      mix(m_from.total.zoom, to.total.zoom)};
        return m_position;
    }

private:
    struct Sample {
        int64_t time = 0;
        Motion total;
    };

    int64_t minOffset() const { return std::min(m_currentMin, m_previousMin); }
    double wanted(int64_t now) const { return static_cast<double>(now - minOffset()) - delay(); }
    void push(int64_t time, const Motion &total)
    {
        m_queue.push_back({time, total});
        m_target = total;
        m_lastTime = time;
    }

    std::deque<Sample> m_queue;
    Sample m_from;
    Motion m_position;
    Motion m_target;
    int64_t m_lastTime = INT64_MIN / 4;
    int64_t m_lastAdvance = 0;
    double m_clock = 0;
    double m_late = 3'000;
    double m_spacing = 8'000;

    bool m_haveOffset = false;
    int64_t m_windowStart = 0;
    int64_t m_currentMin = 0;
    int64_t m_previousMin = 0;
};

}  // namespace symbolon
