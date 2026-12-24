// Turns a picture into another size and another way to store it.
#pragma once

#include <QSize>

#include <cstdint>

struct AVFrame;
struct SwsContext;

namespace symbolon {

class VideoScaler {
public:
    // How other programs take the pictures of a camera
    enum class Layout { I420, NV12, YUY2 };

    VideoScaler() = default;
    ~VideoScaler();
    VideoScaler(const VideoScaler &) = delete;

    static int stride(Layout layout, int width) { return layout == Layout::YUY2 ? width * 2 : width; }  // of its first part
    static int bytes(Layout layout, QSize size) { return layout == Layout::YUY2 ? size.width() * size.height() * 2 : size.width() * size.height() * 3 / 2; }

    // `to` has room for bytes(). All parts follow each other without gaps. Colours by BT.601 or BT.709, 16 to 235.
    bool scale(const AVFrame *from, uint8_t *to, Layout layout, QSize size, bool bt601 = false);

private:
    SwsContext *m_scale = nullptr;
};

}  // namespace symbolon
