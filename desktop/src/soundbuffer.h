// Evens out the arrival of sound from the network. No system calls, no locks: one thread writes, another one reads.
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>

namespace symbolon {

// Stereo, 16 bit. The two clocks are never quite the same, so now and then a single sample is left out or repeated,
// which nobody hears.
class SoundBuffer {
public:
    static constexpr int kRate = 48'000;

    void put(int16_t left, int16_t right)
    {
        const uint32_t at = m_written.load(std::memory_order_relaxed);
        if (at - m_read.load(std::memory_order_acquire) >= kSize)
            return;
        m_samples[at % kSize] = {left, right};
        m_written.store(at + 1, std::memory_order_release);
    }

    // Always fills `count` samples, with silence if there is nothing.
    void take(int16_t *out, int count)
    {
        uint32_t at = m_read.load(std::memory_order_relaxed);
        const uint32_t have = m_written.load(std::memory_order_acquire) - at;
        if (!m_playing) {
            // after a gap, it waits until there is enough again
            if (have < kTarget) {
                std::fill_n(out, count * 2, int16_t{0});
                return;
            }
            m_playing = true;
        }
        if (have > kMost)
            at += have - kTarget;
        const uint32_t left = m_written.load(std::memory_order_acquire) - at;
        // compared with the middle of the wave that comes from the pieces in which sound arrives
        const int correct = left > kTarget + kSlack ? 1 : left < kTarget / 2 ? -1 : 0;
        uint32_t used = 0;
        for (int i = 0; i < count; ++i) {
            if (used >= left) {
                m_playing = false;
                std::fill_n(out + i * 2, (count - i) * 2, int16_t{0});
                break;
            }
            const auto &sample = m_samples[(at + used) % kSize];
            out[i * 2] = sample[0];
            out[i * 2 + 1] = sample[1];
            used += i == 0 ? 1 + correct : 1;
        }
        m_read.store(at + std::min(used, left), std::memory_order_release);
    }

    int waiting() const { return static_cast<int>(m_written.load() - m_read.load()); }

private:
    static constexpr uint32_t kSize = 48'000;           // a second
    static constexpr uint32_t kTarget = kRate * 45 / 1000;
    static constexpr uint32_t kSlack = kRate * 25 / 1000;
    static constexpr uint32_t kMost = kRate * 200 / 1000;

    std::array<std::array<int16_t, 2>, kSize> m_samples{};
    std::atomic<uint32_t> m_written = 0;
    std::atomic<uint32_t> m_read = 0;
    bool m_playing = false;
};

}  // namespace symbolon
