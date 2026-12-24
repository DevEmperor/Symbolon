#include "pipewirecamera.h"

#include "pipewire.h"

#include <spa/param/video/format-utils.h>

#include <array>
#include <cstring>

namespace symbolon {

namespace {
constexpr std::array kLayouts = {VideoScaler::Layout::I420, VideoScaler::Layout::YUY2, VideoScaler::Layout::NV12};
constexpr std::array<uint32_t, 3> kFormats = {SPA_VIDEO_FORMAT_I420, SPA_VIDEO_FORMAT_YUY2, SPA_VIDEO_FORMAT_NV12};
}  // namespace

PipeWireCamera::PipeWireCamera(const QString &name, QSize size, int fps, std::function<void()> changed) : m_size(size), m_changed(std::move(changed))
{
    PipeWire *pipewire = PipeWire::get();
    if (!pipewire)
        return;
    const PipeWire::Lock lock(pipewire);
    const QByteArray shown = name.toUtf8();
    pw_properties *properties = pw_properties_new(PW_KEY_MEDIA_TYPE, "Video", PW_KEY_MEDIA_CLASS, "Video/Source", PW_KEY_MEDIA_CATEGORY, "Capture", PW_KEY_MEDIA_ROLE, "Camera", PW_KEY_NODE_NAME,
                                                  "symbolon-camera", PW_KEY_NODE_VIRTUAL, "true", PW_KEY_APP_NAME, "Symbolon", PW_KEY_APP_ICON_NAME, "net.devemperor.Symbolon", nullptr);
    pw_properties_set(properties, PW_KEY_NODE_DESCRIPTION, shown.constData());
    pw_properties_set(properties, PW_KEY_NODE_NICK, shown.constData());
    m_stream = pw_stream_new(pipewire->core(), "Symbolon", properties);
    if (!m_stream)
        return;
    static const pw_stream_events events = [] {
        pw_stream_events e{};
        e.version = PW_VERSION_STREAM_EVENTS;
        e.state_changed = [](void *self, pw_stream_state, pw_stream_state state, const char *) {
            auto *camera = static_cast<PipeWireCamera *>(self);
            if (const bool used = state == PW_STREAM_STATE_STREAMING; camera->m_used.exchange(used) != used)
                camera->m_changed();
        };
        e.param_changed = [](void *self, uint32_t id, const spa_pod *param) { static_cast<PipeWireCamera *>(self)->formatChanged(id, param); };
        e.process = [](void *self) { static_cast<PipeWireCamera *>(self)->process(); };
        return e;
    }();
    m_listener = std::make_unique<spa_hook>();
    pw_stream_add_listener(m_stream, m_listener.get(), &events, this);

    std::array<uint8_t, 2048> space{};
    spa_pod_builder builder = SPA_POD_BUILDER_INIT(space.data(), static_cast<uint32_t>(space.size()));
    std::array<const spa_pod *, kFormats.size()> formats{};
    const spa_rectangle area = SPA_RECTANGLE(static_cast<uint32_t>(size.width()), static_cast<uint32_t>(size.height()));
    const spa_fraction speed = SPA_FRACTION(static_cast<uint32_t>(fps), 1);
    for (size_t i = 0; i < formats.size(); ++i) {
        formats.at(i) = static_cast<const spa_pod *>(spa_pod_builder_add_object(
            &builder, SPA_TYPE_OBJECT_Format, SPA_PARAM_EnumFormat, SPA_FORMAT_mediaType, SPA_POD_Id(SPA_MEDIA_TYPE_video), SPA_FORMAT_mediaSubtype, SPA_POD_Id(SPA_MEDIA_SUBTYPE_raw),
            SPA_FORMAT_VIDEO_format, SPA_POD_Id(kFormats.at(i)), SPA_FORMAT_VIDEO_size, SPA_POD_Rectangle(&area), SPA_FORMAT_VIDEO_framerate, SPA_POD_Fraction(&speed)));
    }
    if (pw_stream_connect(m_stream, PW_DIRECTION_OUTPUT, PW_ID_ANY, static_cast<pw_stream_flags>(PW_STREAM_FLAG_DRIVER | PW_STREAM_FLAG_MAP_BUFFERS), formats.data(), static_cast<uint32_t>(formats.size())) < 0) {
        pw_stream_destroy(m_stream);
        m_stream = nullptr;
    }
}

PipeWireCamera::~PipeWireCamera()
{
    if (!m_stream)
        return;
    const PipeWire::Lock lock(PipeWire::get());
    spa_hook_remove(m_listener.get());
    pw_stream_destroy(m_stream);
}

void PipeWireCamera::formatChanged(uint32_t id, const spa_pod *param)
{
    spa_video_info_raw info{};
    if (id != SPA_PARAM_Format || !param || spa_format_video_raw_parse(param, &info) < 0)
        return;
    for (size_t i = 0; i < kFormats.size(); ++i)
        if (kFormats.at(i) == info.format)
            m_layout = kLayouts.at(i);
    std::array<uint8_t, 512> space{};
    spa_pod_builder builder = SPA_POD_BUILDER_INIT(space.data(), static_cast<uint32_t>(space.size()));
    const auto *buffers = static_cast<const spa_pod *>(spa_pod_builder_add_object(
        &builder, SPA_TYPE_OBJECT_ParamBuffers, SPA_PARAM_Buffers, SPA_PARAM_BUFFERS_buffers, SPA_POD_CHOICE_RANGE_Int(4, 2, 8), SPA_PARAM_BUFFERS_blocks, SPA_POD_Int(1), SPA_PARAM_BUFFERS_size,
        SPA_POD_Int(VideoScaler::bytes(m_layout, m_size)), SPA_PARAM_BUFFERS_stride, SPA_POD_Int(VideoScaler::stride(m_layout, m_size.width())), SPA_PARAM_BUFFERS_dataType,
        SPA_POD_CHOICE_FLAGS_Int((1 << SPA_DATA_MemFd) | (1 << SPA_DATA_MemPtr))));
    pw_stream_update_params(m_stream, &buffers, 1);
}

void PipeWireCamera::show(const AVFrame *frame)
{
    if (!m_stream || !m_used)
        return;
    const VideoScaler::Layout layout = m_layout;
    {
        const std::scoped_lock lock(m_mutex);
        m_picture.resize(static_cast<size_t>(VideoScaler::bytes(layout, m_size)));
        m_pictureLayout = layout;
        if (!m_scaler.scale(frame, m_picture.data(), layout, m_size))
            return;
    }
    const PipeWire::Lock lock(PipeWire::get());
    pw_stream_trigger_process(m_stream);
}

void PipeWireCamera::process()
{
    pw_buffer *buffer = pw_stream_dequeue_buffer(m_stream);
    if (!buffer)
        return;
    spa_data &data = buffer->buffer->datas[0];
    const std::scoped_lock lock(m_mutex);
    const bool good = data.data && !m_picture.empty() && m_pictureLayout == m_layout && data.maxsize >= m_picture.size();
    if (good)
        std::memcpy(data.data, m_picture.data(), m_picture.size());
    data.chunk->offset = 0;
    data.chunk->stride = VideoScaler::stride(m_layout, m_size.width());
    data.chunk->size = good ? static_cast<uint32_t>(m_picture.size()) : 0;
    data.chunk->flags = good ? SPA_CHUNK_FLAG_NONE : SPA_CHUNK_FLAG_CORRUPTED;
    if (auto *head = static_cast<spa_meta_header *>(spa_buffer_find_meta_data(buffer->buffer, SPA_META_Header, sizeof(spa_meta_header)))) {
        head->flags = 0;
        head->seq = m_number++;
        head->pts = -1;
        head->dts_offset = 0;
    }
    pw_stream_queue_buffer(m_stream, buffer);
}

}  // namespace symbolon
