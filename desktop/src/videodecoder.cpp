#include "videodecoder.h"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libswscale/swscale.h>
}

namespace symbolon {

VideoDecoder::VideoDecoder()
{
    // it would report every damaged picture, and those are asked for again anyway
    av_log_set_level(AV_LOG_FATAL);
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
    m_codec = codec ? avcodec_alloc_context3(codec) : nullptr;
    m_packet = av_packet_alloc();
    m_frame = av_frame_alloc();
    if (!m_codec)
        return;
    m_codec->thread_count = 1;
    m_codec->flags |= AV_CODEC_FLAG_LOW_DELAY;
    m_codec->max_pixels = 8192LL * 8192;
    if (avcodec_open2(m_codec, codec, nullptr) < 0)
        avcodec_free_context(&m_codec);
}

VideoDecoder::~VideoDecoder()
{
    sws_freeContext(m_scale);
    av_frame_free(&m_frame);
    av_packet_free(&m_packet);
    avcodec_free_context(&m_codec);
}

void VideoDecoder::reset()
{
    if (m_codec)
        avcodec_flush_buffers(m_codec);
    m_broken = false;
}

bool VideoDecoder::decode(View data)
{
    if (!m_codec) {
        m_broken = true;
        return false;
    }
    // the decoder reads a little beyond the end
    m_padded.assign(data.begin(), data.end());
    m_padded.resize(data.size() + AV_INPUT_BUFFER_PADDING_SIZE);
    m_packet->data = m_padded.data();
    m_packet->size = static_cast<int>(data.size());
    m_broken = avcodec_send_packet(m_codec, m_packet) < 0;
    bool fresh = false;
    while (avcodec_receive_frame(m_codec, m_frame) == 0) {
        fresh = true;
        // it holds the last good parts of an older one, which looks like smeared paint
        m_broken |= m_frame->decode_error_flags != 0 || (m_frame->flags & AV_FRAME_FLAG_CORRUPT);
        if (m_codec->has_b_frames == 0)
            break;
    }
    // it passes over some kinds of damage without a word, and then there is no picture
    m_broken |= !fresh && m_codec->has_b_frames == 0;
    return fresh;
}

QImage VideoDecoder::picture()
{
    const int width = m_frame->width;
    const int height = m_frame->height;
    if (width <= 0 || height <= 0)
        return {};
    m_scale = sws_getCachedContext(m_scale, width, height, static_cast<AVPixelFormat>(m_frame->format), width, height, AV_PIX_FMT_BGRA, SWS_POINT, nullptr, nullptr, nullptr);
    if (!m_scale)
        return {};
    // Android says BT.709 for everything it encodes here
    const int *colours = sws_getCoefficients(m_frame->colorspace == AVCOL_SPC_SMPTE170M || m_frame->colorspace == AVCOL_SPC_BT470BG ? SWS_CS_ITU601 : SWS_CS_ITU709);
    sws_setColorspaceDetails(m_scale, colours, m_frame->color_range == AVCOL_RANGE_JPEG, sws_getCoefficients(SWS_CS_DEFAULT), 1, 0, 1 << 16, 1 << 16);
    QImage image(width, height, QImage::Format_RGB32);
    uint8_t *const planes[] = {image.bits()};
    const int lines[] = {static_cast<int>(image.bytesPerLine())};
    sws_scale(m_scale, m_frame->data, m_frame->linesize, 0, height, planes, lines);
    return image;
}

}  // namespace symbolon
