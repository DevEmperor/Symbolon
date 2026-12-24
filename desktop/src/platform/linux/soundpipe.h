// Sound that comes from a phone, handed over to PipeWire: to the loudspeakers, or as a microphone that programs can choose.
#pragma once

#include "soundbuffer.h"
#include "wire.h"

#include <QString>

#include <memory>

struct pw_stream;
struct spa_hook;

namespace symbolon {

class SoundPipe {
public:
    enum class Role { Speakers, Microphone };
    SoundPipe(Role role, const QString &phone);
    ~SoundPipe();
    SoundPipe(const SoundPipe &) = delete;

    bool ok() const { return m_stream != nullptr; }
    // 48 kHz, 16 bit, little-endian. From one thread, any one.
    void write(View samples, bool stereo);
    // How loud it was at last, 0 … 1
    float level() const { return m_level; }

private:
    void process();

    const std::unique_ptr<SoundBuffer> m_buffer = std::make_unique<SoundBuffer>();
    pw_stream *m_stream = nullptr;
    std::unique_ptr<spa_hook> m_listener;
    std::atomic<float> m_level = 0;
};

}  // namespace symbolon
