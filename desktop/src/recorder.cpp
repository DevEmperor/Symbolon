#include "recorder.h"

#include <QFileInfo>
#include <QJsonDocument>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
}

namespace symbolon {

namespace {
constexpr int kRate = 48'000;

// The parts of a picture that describe the format (SPS and PPS), with their start codes.
QByteArray description(View key)
{
    QByteArray found;
    size_t from = 0;
    const auto startCode = [&](size_t i) { return i + 3 <= key.size() && key[i] == 0 && key[i + 1] == 0 && key[i + 2] == 1; };
    while (from + 3 < key.size()) {
        if (!startCode(from)) {
            ++from;
            continue;
        }
        size_t to = from + 3;
        while (to < key.size() && !startCode(to))
            ++to;
        const int type = key[from + 3] & 0x1f;
        if (type == 7 || type == 8) {
            size_t end = to;
            // the zero in front of the next start code belongs to that one
            while (to < key.size() && end > from && key[end - 1] == 0)
                --end;
            found.append(QByteArray::fromRawData("\0\0\0\1", 4)).append(reinterpret_cast<const char *>(key.data() + from + 3), static_cast<qsizetype>(end - from - 3));
        } else if (type == 5 || type == 1) {
            break;
        }
        from = to;
    }
    return found;
}
}  // namespace

Recorder::Recorder(QString path) : m_path(std::move(path)) {}

Recorder::~Recorder() { finish(); }

int64_t Recorder::steady(uint32_t time)
{
    if (!m_timed)
        m_lastTime = time;
    m_timed = true;
    m_time += static_cast<int32_t>(time - m_lastTime);
    m_lastTime = time;
    return m_time;
}

void Recorder::take(Packet what, uint32_t time, View data)
{
    if (what == Packet::Format) {
        const QJsonObject format = QJsonDocument::fromJson(QByteArray(reinterpret_cast<const char *>(data.data()), static_cast<qsizetype>(data.size()))).object();
        const int width = format[QStringLiteral("width")].toInt();
        const int height = format[QStringLiteral("height")].toInt();
        const bool sound = format[QStringLiteral("sound")].toBool();
        const int channels = format[QStringLiteral("channels")].toInt(2);
        if (width != m_width || height != m_height || sound != m_withSound || channels != m_channels)
            finish();
        m_width = width;
        m_height = height;
        m_withSound = sound;
        m_channels = channels;
        return;
    }
    if (what == Packet::Sound) {
        const int64_t at = steady(time);
        if (m_file && m_audio)
            sound(at, data);
        return;
    }
    if (what != Packet::Picture && what != Packet::Key)
        return;
    const int64_t at = steady(time);
    if (!m_file) {
        if (what != Packet::Key || !begin(data))
            return;
        m_first = at;
    }
    AVPacket *packet = av_packet_alloc();
    if (av_new_packet(packet, static_cast<int>(data.size())) == 0) {
        std::memcpy(packet->data, data.data(), data.size());
        // two pictures with the same time are not allowed
        m_lastPicture = std::max(at - m_first, m_lastPicture + 1);
        packet->pts = packet->dts = m_lastPicture;
        // only counts for the last one, which would otherwise be over at once
        packet->duration = 1'000'000 / 30;
        if (what == Packet::Key)
            packet->flags |= AV_PKT_FLAG_KEY;
        write(packet, m_video);
    }
    av_packet_free(&packet);
}

bool Recorder::begin(View key)
{
    const QByteArray start = description(key);
    if (start.isEmpty() || m_width <= 0)
        return false;
    QString path = m_path;
    for (int n = 2; QFileInfo::exists(path); ++n)
        path = m_path.chopped(4) + QStringLiteral(" (%1).mp4").arg(n);
    if (avformat_alloc_output_context2(&m_file, nullptr, "mp4", nullptr) < 0)
        return false;
    const auto fail = [this] {
        if (m_file->pb)
            avio_closep(&m_file->pb);
        avcodec_free_context(&m_encoder);
        av_frame_free(&m_frame);
        avformat_free_context(m_file);
        m_file = nullptr;
        m_video = m_audio = nullptr;
        return false;
    };

    m_video = avformat_new_stream(m_file, nullptr);
    m_video->time_base = {1, 90'000};
    AVCodecParameters *video = m_video->codecpar;
    video->codec_type = AVMEDIA_TYPE_VIDEO;
    video->codec_id = AV_CODEC_ID_H264;
    video->width = m_width;
    video->height = m_height;
    video->extradata = static_cast<uint8_t *>(av_mallocz(start.size() + AV_INPUT_BUFFER_PADDING_SIZE));
    std::memcpy(video->extradata, start.constData(), start.size());
    video->extradata_size = static_cast<int>(start.size());

    m_audio = nullptr;
    const AVCodec *aac = m_withSound ? avcodec_find_encoder(AV_CODEC_ID_AAC) : nullptr;
    if (aac) {
        m_encoder = avcodec_alloc_context3(aac);
        m_encoder->sample_rate = kRate;
        m_encoder->sample_fmt = AV_SAMPLE_FMT_FLTP;
        av_channel_layout_default(&m_encoder->ch_layout, m_channels);
        m_encoder->bit_rate = m_channels * 80'000;
        m_encoder->time_base = {1, kRate};
        m_encoder->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
        if (avcodec_open2(m_encoder, aac, nullptr) < 0)
            return fail();
        m_audio = avformat_new_stream(m_file, nullptr);
        m_audio->time_base = m_encoder->time_base;
        avcodec_parameters_from_context(m_audio->codecpar, m_encoder);
        m_frame = av_frame_alloc();
        m_frame->format = AV_SAMPLE_FMT_FLTP;
        m_frame->sample_rate = kRate;
        m_frame->nb_samples = m_encoder->frame_size;
        av_channel_layout_copy(&m_frame->ch_layout, &m_encoder->ch_layout);
        av_frame_get_buffer(m_frame, 0);
    }
    if (avio_open(&m_file->pb, path.toUtf8().constData(), AVIO_FLAG_WRITE) < 0 || avformat_write_header(m_file, nullptr) < 0)
        return fail();
    m_filled = 0;
    m_samples = 0;
    m_lastPicture = -1;
    m_files += path;
    return true;
}

void Recorder::sound(int64_t time, View data)
{
    // the phone leaves out silence, and a packet can be lost: the gap is filled so that the sound stays with the picture
    const int64_t due = (time - m_first) * kRate / 1'000'000;
    const int64_t have = m_samples + m_filled;
    const int count = static_cast<int>(data.size() / 2 / m_channels);
    const auto put = [this](const int16_t *samples) {
        if (m_filled == 0)
            av_frame_make_writable(m_frame);
        for (int c = 0; c < m_channels; ++c)
            reinterpret_cast<float *>(m_frame->data[c])[m_filled] = samples ? static_cast<float>(samples[c]) / 32768.0F : 0.0F;
        if (++m_filled == m_frame->nb_samples) {
            m_frame->pts = m_samples;
            m_samples += m_filled;
            m_filled = 0;
            encode(m_frame);
        }
    };
    if (due - have > kRate / 10) {
        for (int64_t i = have; i < due; ++i)
            put(nullptr);
    } else if (have - due > kRate / 5) {
        return;
    }
    std::array<int16_t, 2> samples{};
    for (int i = 0; i < count; ++i) {
        std::memcpy(samples.data(), data.data() + static_cast<size_t>(i) * 2 * m_channels, 2 * static_cast<size_t>(m_channels));
        put(samples.data());
    }
}

void Recorder::encode(const AVFrame *frame)
{
    if (avcodec_send_frame(m_encoder, frame) < 0)
        return;
    AVPacket *packet = av_packet_alloc();
    while (avcodec_receive_packet(m_encoder, packet) == 0) {
        av_packet_rescale_ts(packet, m_encoder->time_base, m_audio->time_base);
        packet->stream_index = m_audio->index;
        av_interleaved_write_frame(m_file, packet);
    }
    av_packet_free(&packet);
}

void Recorder::write(AVPacket *packet, AVStream *stream)
{
    av_packet_rescale_ts(packet, {1, 1'000'000}, stream->time_base);
    packet->stream_index = stream->index;
    av_interleaved_write_frame(m_file, packet);
}

void Recorder::finish()
{
    if (!m_file)
        return;
    if (m_encoder)
        encode(nullptr);
    av_write_trailer(m_file);
    avio_closep(&m_file->pb);
    avcodec_free_context(&m_encoder);
    av_frame_free(&m_frame);
    avformat_free_context(m_file);
    m_file = nullptr;
    m_video = m_audio = nullptr;
}

}  // namespace symbolon
