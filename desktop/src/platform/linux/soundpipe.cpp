#include "soundpipe.h"

#include "pipewire.h"

#include <spa/param/audio/format-utils.h>

#include <array>
#include <cstring>

namespace symbolon {

SoundPipe::SoundPipe(Role role, const QString &phone)
{
    PipeWire *pipewire = PipeWire::get();
    if (!pipewire)
        return;
    const PipeWire::Lock lock(pipewire);
    const QByteArray name = phone.toUtf8();
    pw_properties *properties = nullptr;
    if (role == Role::Microphone) {
        // "Audio/Source/Virtual" would be for a sink whose sound can be recorded, and nobody could connect to this one then
        properties = pw_properties_new(PW_KEY_MEDIA_TYPE, "Audio", PW_KEY_MEDIA_CLASS, "Audio/Source", PW_KEY_NODE_NAME, "symbolon-microphone", PW_KEY_NODE_VIRTUAL, "true", nullptr);
        pw_properties_setf(properties, PW_KEY_NODE_DESCRIPTION, "Microphone of %s", name.constData());
    } else {
        properties = pw_properties_new(PW_KEY_MEDIA_TYPE, "Audio", PW_KEY_MEDIA_CATEGORY, "Playback", PW_KEY_MEDIA_ROLE, "Music", PW_KEY_NODE_NAME, "symbolon-phone", PW_KEY_APP_NAME, "Symbolon",
                                       PW_KEY_APP_ICON_NAME, "net.devemperor.Symbolon", nullptr);
        pw_properties_set(properties, PW_KEY_NODE_DESCRIPTION, name.constData());
        pw_properties_set(properties, PW_KEY_MEDIA_NAME, name.constData());
    }
    pw_properties_set(properties, PW_KEY_NODE_LATENCY, "480/48000");
    m_stream = pw_stream_new(pipewire->core(), "Symbolon", properties);
    if (!m_stream)
        return;
    static const pw_stream_events events = [] {
        pw_stream_events e{};
        e.version = PW_VERSION_STREAM_EVENTS;
        e.process = [](void *self) { static_cast<SoundPipe *>(self)->process(); };
        return e;
    }();
    // lives as long as the stream, which removes it when it is destroyed
    m_listener = std::make_unique<spa_hook>();
    pw_stream_add_listener(m_stream, m_listener.get(), &events, this);

    std::array<uint8_t, 1024> space{};
    spa_pod_builder builder = SPA_POD_BUILDER_INIT(space.data(), static_cast<uint32_t>(space.size()));
    spa_audio_info_raw info{};
    info.format = SPA_AUDIO_FORMAT_S16_LE;
    info.rate = SoundBuffer::kRate;
    info.channels = 2;
    info.position[0] = SPA_AUDIO_CHANNEL_FL;
    info.position[1] = SPA_AUDIO_CHANNEL_FR;
    const spa_pod *format = spa_format_audio_raw_build(&builder, SPA_PARAM_EnumFormat, &info);
    auto flags = PW_STREAM_FLAG_MAP_BUFFERS | PW_STREAM_FLAG_RT_PROCESS;
    if (role == Role::Speakers)
        flags |= PW_STREAM_FLAG_AUTOCONNECT;
    if (pw_stream_connect(m_stream, PW_DIRECTION_OUTPUT, PW_ID_ANY, static_cast<pw_stream_flags>(flags), &format, 1) < 0) {
        pw_stream_destroy(m_stream);
        m_stream = nullptr;
    }
}

SoundPipe::~SoundPipe()
{
    if (!m_stream)
        return;
    const PipeWire::Lock lock(PipeWire::get());
    pw_stream_destroy(m_stream);
}

void SoundPipe::write(View samples, bool stereo)
{
    const size_t step = stereo ? 4 : 2;
    int loudest = 0;
    for (size_t at = 0; at + step <= samples.size(); at += step) {
        std::array<int16_t, 2> sample{};
        std::memcpy(sample.data(), samples.data() + at, step);
        if (!stereo)
            sample[1] = sample[0];
        loudest = std::max({loudest, std::abs(int{sample[0]}), std::abs(int{sample[1]})});
        m_buffer->put(sample[0], sample[1]);
    }
    m_level = static_cast<float>(loudest) / 32768.0F;
}

// In the thread of PipeWire that must never wait.
void SoundPipe::process()
{
    pw_buffer *buffer = pw_stream_dequeue_buffer(m_stream);
    if (!buffer)
        return;
    spa_data &data = buffer->buffer->datas[0];
    if (data.data) {
        constexpr uint32_t frame = 4;
        uint32_t count = data.maxsize / frame;
        if (buffer->requested)
            count = std::min<uint32_t>(count, static_cast<uint32_t>(buffer->requested));
        m_buffer->take(static_cast<int16_t *>(data.data), static_cast<int>(count));
        data.chunk->offset = 0;
        data.chunk->stride = frame;
        data.chunk->size = count * frame;
    }
    pw_stream_queue_buffer(m_stream, buffer);
}

}  // namespace symbolon
