#include "soundtap.h"

#include "pipewire.h"

#include <spa/param/audio/format-utils.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <deque>
#include <mutex>
#include <numbers>
#include <thread>

namespace symbolon {

namespace {
using namespace std::chrono_literals;
constexpr int kRate = 48'000;
constexpr size_t kPiece = kRate / 100 * 4;

// A tone, for tests.
class Tone : public SoundTap {
public:
    explicit Tone(Out out)
        : m_thread([this, out = std::move(out)] {
              std::array<int16_t, kPiece / 2> samples{};
              auto next = std::chrono::steady_clock::now();
              for (int64_t at = 0; !m_over;) {
                  for (size_t i = 0; i < samples.size(); i += 2, ++at)
                      samples[i] = samples[i + 1] = static_cast<int16_t>(8000 * std::sin(2 * std::numbers::pi * 440 * static_cast<double>(at) / kRate));
                  out({reinterpret_cast<const uint8_t *>(samples.data()), kPiece});
                  std::this_thread::sleep_until(next += 10ms);
              }
          })
    {
    }
    ~Tone() override
    {
        m_over = true;
        m_thread.join();
    }

private:
    std::atomic<bool> m_over = false;
    std::thread m_thread;
};

// Everything that goes to the loudspeakers, whatever their volume is.
class Loudspeakers : public SoundTap {
public:
    explicit Loudspeakers(Out out) : m_out(std::move(out))
    {
        PipeWire *pipewire = PipeWire::get();
        if (!pipewire)
            return;
        const PipeWire::Lock lock(pipewire);
        pw_properties *properties = pw_properties_new(PW_KEY_MEDIA_TYPE, "Audio", PW_KEY_MEDIA_CATEGORY, "Capture", PW_KEY_MEDIA_ROLE, "Music", PW_KEY_STREAM_CAPTURE_SINK, "true",
                                                      PW_KEY_NODE_NAME, "symbolon-sound", PW_KEY_APP_NAME, "Symbolon", PW_KEY_APP_ICON_NAME, "net.devemperor.Symbolon",
                                                      PW_KEY_NODE_LATENCY, "480/48000", nullptr);
        m_stream = pw_stream_new(pipewire->core(), "Symbolon", properties);
        if (!m_stream)
            return;
        static const pw_stream_events events = [] {
            pw_stream_events e{};
            e.version = PW_VERSION_STREAM_EVENTS;
            e.process = [](void *self) { static_cast<Loudspeakers *>(self)->process(); };
            return e;
        }();
        pw_stream_add_listener(m_stream, &m_listener, &events, this);
        std::array<uint8_t, 1024> space{};
        spa_pod_builder builder = SPA_POD_BUILDER_INIT(space.data(), static_cast<uint32_t>(space.size()));
        spa_audio_info_raw info{};
        info.format = SPA_AUDIO_FORMAT_S16_LE;
        info.rate = kRate;
        info.channels = 2;
        info.position[0] = SPA_AUDIO_CHANNEL_FL;
        info.position[1] = SPA_AUDIO_CHANNEL_FR;
        const spa_pod *format = spa_format_audio_raw_build(&builder, SPA_PARAM_EnumFormat, &info);
        if (pw_stream_connect(m_stream, PW_DIRECTION_INPUT, PW_ID_ANY, static_cast<pw_stream_flags>(PW_STREAM_FLAG_AUTOCONNECT | PW_STREAM_FLAG_MAP_BUFFERS), &format, 1) < 0) {
            pw_stream_destroy(m_stream);
            m_stream = nullptr;
            return;
        }
        m_thread = std::thread([this] { run(); });
    }

    ~Loudspeakers() override
    {
        if (!m_stream)
            return;
        {
            const PipeWire::Lock lock(PipeWire::get());
            pw_stream_destroy(m_stream);
        }
        {
            const std::scoped_lock lock(m_mutex);
            m_over = true;
        }
        m_wake.notify_all();
        m_thread.join();
    }

    bool ok() const { return m_stream != nullptr; }

private:
    void process()
    {
        while (pw_buffer *buffer = pw_stream_dequeue_buffer(m_stream)) {
            const spa_data &data = buffer->buffer->datas[0];
            if (data.data && data.chunk->size) {
                const uint32_t offset = std::min(data.chunk->offset, data.maxsize);
                const auto *from = static_cast<const uint8_t *>(data.data) + offset;
                const std::scoped_lock lock(m_mutex);
                m_waiting.insert(m_waiting.end(), from, from + std::min(data.chunk->size, data.maxsize - offset));
                // the connection is stuck: old sound is worth nothing
                if (m_waiting.size() > 12 * kPiece)
                    m_waiting.erase(m_waiting.begin(), m_waiting.end() - 2 * kPiece);
            }
            pw_stream_queue_buffer(m_stream, buffer);
        }
        m_wake.notify_all();
    }

    void run()
    {
        Bytes piece(kPiece);
        int quiet = 0;
        std::unique_lock lock(m_mutex);
        for (;;) {
            m_wake.wait(lock, [this] { return m_over || m_waiting.size() >= kPiece; });
            if (m_over)
                return;
            std::copy_n(m_waiting.begin(), kPiece, piece.begin());
            m_waiting.erase(m_waiting.begin(), m_waiting.begin() + kPiece);
            lock.unlock();
            // a little silence belongs to the music, so that its end is not cut off
            quiet = std::ranges::all_of(piece, [](uint8_t byte) { return byte == 0; }) ? quiet + 1 : 0;
            if (quiet < 20)
                m_out(piece);
            lock.lock();
        }
    }

    const Out m_out;
    pw_stream *m_stream = nullptr;
    spa_hook m_listener{};
    std::mutex m_mutex;
    std::condition_variable m_wake;
    std::deque<uint8_t> m_waiting;
    bool m_over = false;
    std::thread m_thread;
};
}  // namespace

std::unique_ptr<SoundTap> SoundTap::open(bool dryRun, Out out)
{
    if (dryRun)
        return std::make_unique<Tone>(std::move(out));
    auto tap = std::make_unique<Loudspeakers>(std::move(out));
    return tap->ok() ? std::move(tap) : nullptr;
}

}  // namespace symbolon
