#include "videoencoder.h"

#include <QDir>
#include <QFile>

#include <algorithm>
#include <chrono>
#include <thread>
#include <utility>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/hwcontext.h>
#include <libavutil/log.h>
#include <libavutil/opt.h>
#include <libswscale/swscale.h>
}

namespace symbolon {

namespace {
// The graphics cards that may be able to do it, those with a monitor first. Reading this does not wake a sleeping card.
QStringList cards()
{
    const QDir system(QStringLiteral("/sys/class/drm"));
    const auto text = [&](const QString &path) {
        QFile file(system.filePath(path));
        return file.open(QIODevice::ReadOnly) ? file.readAll().trimmed() : QByteArray();
    };
    QStringList found;
    for (const QString &node : system.entryList({QStringLiteral("renderD*")}, QDir::AllEntries)) {
        // these have an encoder of another kind, and are often switched off to save energy
        if (text(node + QStringLiteral("/device/vendor")) == "0x10de")
            continue;
        const QStringList cards = QDir(system.filePath(node + QStringLiteral("/device/drm"))).entryList({QStringLiteral("card*")}, QDir::AllEntries);
        const QStringList outputs = cards.isEmpty() ? QStringList() : system.entryList({cards.first() + QStringLiteral("-*")}, QDir::AllEntries);
        const bool monitor = std::ranges::any_of(outputs, [&](const QString &output) { return text(output + QStringLiteral("/status")) == "connected"; });
        const QString path = QStringLiteral("/dev/dri/") + node;
        monitor ? found.prepend(path) : found.append(path);
    }
    return found;
}
}  // namespace

VideoEncoder::VideoEncoder()
{
    // it would describe every attempt
    av_log_set_level(AV_LOG_FATAL);
}

VideoEncoder::~VideoEncoder()
{
    close();
    sws_freeContext(m_scale);
}

void VideoEncoder::close()
{
    av_frame_free(&m_frame);
    av_frame_free(&m_onCard);
    av_packet_free(&m_packet);
    avcodec_free_context(&m_codec);
    av_buffer_unref(&m_card);
}

bool VideoEncoder::open(QSize size, int fps, int rate)
{
    m_size = size;
    m_fps = fps;
    m_rate = rate;
    // what worked for the last size works for this one as well
    if (!m_name.isEmpty() && (m_device.isEmpty() || !s_avoidCards) && openWith(m_name.toLatin1().constData(), m_device, m_lowPower))
        return true;
    for (const QString &card : s_avoidCards ? QStringList() : cards()) {
        if (openWith("h264_vaapi", card, false) || openWith("h264_vaapi", card, true))
            return true;
    }
    for (const char *name : {"h264_videotoolbox", "h264_mf", "libx264", "libopenh264"}) {
        if (openWith(name, {}, false))
            return true;
    }
    return false;
}

bool VideoEncoder::openWith(const char *name, const QString &device, bool lowPower)
{
    close();
    const AVCodec *codec = avcodec_find_encoder_by_name(name);
    if (!codec)
        return false;
    m_codec = avcodec_alloc_context3(codec);
    m_codec->width = m_size.width();
    m_codec->height = m_size.height();
    m_codec->time_base = {1, m_fps};
    m_codec->framerate = {m_fps, 1};
    m_codec->bit_rate = m_rate;
    m_codec->rc_max_rate = m_rate;
    m_codec->rc_buffer_size = m_rate / 2;
    m_codec->gop_size = 100'000;  // only when somebody asks
    m_codec->max_b_frames = 0;
    m_codec->color_range = AVCOL_RANGE_MPEG;
    m_codec->colorspace = AVCOL_SPC_BT709;
    m_codec->color_primaries = AVCOL_PRI_BT709;
    m_codec->color_trc = AVCOL_TRC_BT709;
    m_codec->flags |= AV_CODEC_FLAG_LOW_DELAY;

    const std::string_view kind(name);
    AVDictionary *options = nullptr;
    if (!device.isEmpty()) {
        if (av_hwdevice_ctx_create(&m_card, AV_HWDEVICE_TYPE_VAAPI, device.toLocal8Bit().constData(), nullptr, 0) < 0)
            return close(), false;
        AVBufferRef *frames = av_hwframe_ctx_alloc(m_card);
        auto *pool = reinterpret_cast<AVHWFramesContext *>(frames->data);
        pool->format = AV_PIX_FMT_VAAPI;
        pool->sw_format = AV_PIX_FMT_NV12;
        pool->width = m_size.width();
        pool->height = m_size.height();
        pool->initial_pool_size = 6;
        if (av_hwframe_ctx_init(frames) < 0) {
            av_buffer_unref(&frames);
            return close(), false;
        }
        m_codec->hw_frames_ctx = frames;
        m_codec->pix_fmt = AV_PIX_FMT_VAAPI;
        m_codec->profile = AV_PROFILE_H264_CONSTRAINED_BASELINE;
        av_dict_set(&options, "rc_mode", "VBR", 0);
        av_dict_set(&options, "async_depth", "1", 0);
        av_dict_set_int(&options, "low_power", lowPower, 0);
    } else {
        m_codec->pix_fmt = kind == "libopenh264" || kind == "libx264" ? AV_PIX_FMT_YUV420P : AV_PIX_FMT_NV12;
        if (kind == "libx264") {
            av_dict_set(&options, "preset", "ultrafast", 0);
            av_dict_set(&options, "tune", "zerolatency", 0);
            av_dict_set(&options, "forced-idr", "1", 0);
            m_codec->thread_count = std::clamp(static_cast<int>(std::thread::hardware_concurrency()) / 2, 1, 6);
        } else if (kind == "h264_videotoolbox") {
            av_dict_set(&options, "realtime", "1", 0);
        }
    }
    const int opened = avcodec_open2(m_codec, codec, &options);
    av_dict_free(&options);
    if (opened < 0)
        return close(), false;

    m_packet = av_packet_alloc();
    m_frame = av_frame_alloc();
    m_frame->format = device.isEmpty() ? m_codec->pix_fmt : AV_PIX_FMT_NV12;
    m_frame->width = m_size.width();
    m_frame->height = m_size.height();
    m_frame->color_range = AVCOL_RANGE_MPEG;
    m_frame->colorspace = AVCOL_SPC_BT709;
    if (av_frame_get_buffer(m_frame, 0) < 0)
        return close(), false;
    m_name = QString::fromLatin1(name);
    m_device = device;
    m_lowPower = lowPower;
    m_from = {};
    m_fresh = true;
    return true;
}

bool VideoEncoder::convert(const uint8_t *data, int stride, QSize from)
{
    if (!m_scale || from != m_from) {
        sws_freeContext(m_scale);
        m_scale = sws_alloc_context();
        av_opt_set_int(m_scale, "srcw", from.width(), 0);
        av_opt_set_int(m_scale, "srch", from.height(), 0);
        av_opt_set_int(m_scale, "src_format", AV_PIX_FMT_BGR0, 0);
        av_opt_set_int(m_scale, "dstw", m_size.width(), 0);
        av_opt_set_int(m_scale, "dsth", m_size.height(), 0);
        av_opt_set_int(m_scale, "dst_format", m_frame->format, 0);
        av_opt_set_int(m_scale, "sws_flags", from == m_size ? SWS_POINT : SWS_BILINEAR, 0);
        av_opt_set_int(m_scale, "threads", 4, 0);
        if (sws_init_context(m_scale, nullptr, nullptr) < 0) {
            sws_freeContext(m_scale);
            m_scale = nullptr;
            return false;
        }
        const int *rgb = sws_getCoefficients(SWS_CS_DEFAULT);
        sws_setColorspaceDetails(m_scale, rgb, 1, sws_getCoefficients(SWS_CS_ITU709), 0, 0, 1 << 16, 1 << 16);
        m_from = from;
    }
    if (av_frame_make_writable(m_frame) < 0)
        return false;
    // several threads only work with frames, and those want to know who owns the pixels
    AVFrame *source = av_frame_alloc();
    source->format = AV_PIX_FMT_BGR0;
    source->width = from.width();
    source->height = from.height();
    source->data[0] = const_cast<uint8_t *>(data);
    source->linesize[0] = stride;
    source->buf[0] = av_buffer_create(source->data[0], static_cast<size_t>(stride) * from.height(), [](void *, uint8_t *) {}, nullptr, AV_BUFFER_FLAG_READONLY);
    const bool good = sws_scale_frame(m_scale, m_frame, source) >= 0;
    av_frame_free(&source);
    return good;
}

bool VideoEncoder::encode(const uint8_t *data, int stride, QSize from, bool key, const Out &out)
{
    return m_codec && convert(data, stride, from) && repeat(key, out);
}

bool VideoEncoder::repeat(bool key, const Out &out)
{
    if (!m_codec)
        return false;
    using Clock = std::chrono::steady_clock;
    static const int stuckInTest = qEnvironmentVariableIntValue("SYMBOLON_TEST_STUCK");
    // whoever takes the picture may need long, which says nothing about the card
    Clock::duration elsewhere{};
    const auto before = Clock::now();
    const bool good = pack(key, [&](View picture, bool alone) {
        const auto start = Clock::now();
        out(picture, alone);
        elsewhere += Clock::now() - start;
    });
    // a card needs a few milliseconds. The system frees one that got stuck after more than a second
    const bool stuck = m_card && (!good || Clock::now() - before - elsewhere > std::chrono::seconds(1));
    if (!stuck && (stuckInTest == 0 || m_count != stuckInTest))
        return good;
    return leaveCard() && pack(true, out);
}

// The driver of a card that got stuck ends every program that touches again what the card was working on, even if only to put it away. So all of
// that stays where it is, and the processor goes on with the same picture.
bool VideoEncoder::leaveCard()
{
    avoidCards();
    m_codec = nullptr;
    m_card = nullptr;
    m_onCard = nullptr;
    m_name.clear();
    AVFrame *last = std::exchange(m_frame, nullptr);
    bool good = open(m_size, m_fps, m_rate);
    if (good) {
        SwsContext *copy = sws_getContext(last->width, last->height, static_cast<AVPixelFormat>(last->format), m_frame->width, m_frame->height,
                                          static_cast<AVPixelFormat>(m_frame->format), SWS_POINT, nullptr, nullptr, nullptr);
        good = copy && sws_scale_frame(copy, m_frame, last) >= 0;
        sws_freeContext(copy);
    }
    av_frame_free(&last);
    return good;
}

bool VideoEncoder::pack(bool key, const Out &out)
{
    AVFrame *frame = m_frame;
    if (m_card) {
        av_frame_free(&m_onCard);
        m_onCard = av_frame_alloc();
        if (av_hwframe_get_buffer(m_codec->hw_frames_ctx, m_onCard, 0) < 0 || av_hwframe_transfer_data(m_onCard, m_frame, 0) < 0)
            return false;
        m_onCard->color_range = AVCOL_RANGE_MPEG;
        m_onCard->colorspace = AVCOL_SPC_BT709;
        frame = m_onCard;
    }
    frame->pts = m_count++;
    frame->pict_type = key || m_fresh ? AV_PICTURE_TYPE_I : AV_PICTURE_TYPE_NONE;
    m_fresh = false;
    if (avcodec_send_frame(m_codec, frame) < 0)
        return false;
    int result = 0;
    while ((result = avcodec_receive_packet(m_codec, m_packet)) >= 0) {
        out({m_packet->data, static_cast<size_t>(m_packet->size)}, m_packet->flags & AV_PKT_FLAG_KEY);
        av_packet_unref(m_packet);
    }
    return result == AVERROR(EAGAIN);
}

bool VideoEncoder::setRate(int rate)
{
    m_rate = rate;
    if (m_name == QLatin1String("libx264") && m_codec) {
        // this one takes new values on the way
        m_codec->bit_rate = rate;
        m_codec->rc_max_rate = rate;
        m_codec->rc_buffer_size = rate / 2;
        return true;
    }
    return openWith(m_name.toLatin1().constData(), m_device, m_lowPower);
}

}  // namespace symbolon
