// H.264 to pictures, on the CPU. One thread is enough for a phone, and more of them would each hold back a picture.
#pragma once

#include "wire.h"

#include <QImage>

struct AVCodecContext;
struct AVFrame;
struct AVPacket;
struct SwsContext;

namespace symbolon {

class VideoDecoder {
public:
    VideoDecoder();
    ~VideoDecoder();
    VideoDecoder(const VideoDecoder &) = delete;

    // True if there is a new picture. False can also mean that the data is damaged, see broken().
    bool decode(View data);
    bool broken() const { return m_broken; }
    // Turning it into something that can be shown takes longer than decoding, so only for pictures that will be seen.
    QImage picture();
    const AVFrame *frame() const { return m_frame; }
    void reset();

private:
    AVCodecContext *m_codec = nullptr;
    AVPacket *m_packet = nullptr;
    AVFrame *m_frame = nullptr;
    SwsContext *m_scale = nullptr;
    Bytes m_padded;
    bool m_broken = false;
};

}  // namespace symbolon
