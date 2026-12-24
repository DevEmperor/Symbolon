#include "videoscaler.h"

extern "C" {
#include <libavutil/frame.h>
#include <libswscale/swscale.h>
}

namespace symbolon {

VideoScaler::~VideoScaler() { sws_freeContext(m_scale); }

bool VideoScaler::scale(const AVFrame *from, uint8_t *to, Layout layout, QSize size, bool bt601)
{
    if (!from || from->width <= 0 || from->height <= 0)
        return false;
    const AVPixelFormat format = layout == Layout::I420 ? AV_PIX_FMT_YUV420P : layout == Layout::NV12 ? AV_PIX_FMT_NV12 : AV_PIX_FMT_YUYV422;
    const auto fromFormat = static_cast<AVPixelFormat>(from->format);
    m_scale = sws_getCachedContext(m_scale, from->width, from->height, fromFormat, size.width(), size.height(), format, SWS_BILINEAR, nullptr, nullptr, nullptr);
    if (!m_scale)
        return false;
    const bool rgb = fromFormat == AV_PIX_FMT_BGRA || fromFormat == AV_PIX_FMT_BGR0;
    const bool old = from->colorspace == AVCOL_SPC_SMPTE170M || from->colorspace == AVCOL_SPC_BT470BG;
    sws_setColorspaceDetails(m_scale, sws_getCoefficients(rgb ? SWS_CS_DEFAULT : old ? SWS_CS_ITU601 : SWS_CS_ITU709), rgb || from->color_range == AVCOL_RANGE_JPEG,
                             sws_getCoefficients(bt601 ? SWS_CS_ITU601 : SWS_CS_ITU709), 0, 0, 1 << 16, 1 << 16);
    const int width = size.width();
    const int area = width * size.height();
    uint8_t *planes[4] = {to};
    int lines[4] = {stride(layout, width)};
    if (layout == Layout::I420) {
        planes[1] = to + area;
        planes[2] = to + area + area / 4;
        lines[1] = lines[2] = width / 2;
    } else if (layout == Layout::NV12) {
        planes[1] = to + area;
        lines[1] = width;
    }
    return sws_scale(m_scale, from->data, from->linesize, 0, from->height, planes, lines) > 0;
}

}  // namespace symbolon
