// Turns pictures of the screen into H.264: with the graphics card if it can, otherwise with the processor.
#pragma once

#include "wire.h"

#include <QSize>
#include <QString>

#include <atomic>
#include <functional>

struct AVBufferRef;
struct AVCodec;
struct AVCodecContext;
struct AVFrame;
struct AVPacket;
struct SwsContext;

namespace symbolon {

class VideoEncoder {
public:
    using Out = std::function<void(View picture, bool key)>;

    VideoEncoder();
    ~VideoEncoder();
    VideoEncoder(const VideoEncoder &) = delete;

    // Finds the first encoder that works. `rate` is in bits per second.
    bool open(QSize size, int fps, int rate);
    QSize size() const { return m_size; }
    QString name() const { return m_name; }

    // `data` is BGRx in rows of `stride` bytes and of any size, it is made to fit. False if the encoder has given up.
    bool encode(const uint8_t *data, int stride, QSize from, bool key, const Out &out);
    // The last picture once more, which makes it sharper.
    bool repeat(bool key, const Out &out);
    // The next picture may then be one that stands on its own.
    bool setRate(int rate);

    // From now on, only the processor does it.
    static void avoidCards() { s_avoidCards = true; }

private:
    bool openWith(const char *name, const QString &device, bool lowPower);
    bool convert(const uint8_t *data, int stride, QSize from);
    bool pack(bool key, const Out &out);
    bool leaveCard();
    void close();

    static inline std::atomic<bool> s_avoidCards = false;

    QSize m_size;
    int m_fps = 30;
    int m_rate = 0;
    QString m_name;
    QString m_device;
    bool m_lowPower = false;
    int64_t m_count = 0;
    bool m_fresh = true;  // nothing has been encoded yet
    AVCodecContext *m_codec = nullptr;
    AVBufferRef *m_card = nullptr;
    AVFrame *m_frame = nullptr;     // in the memory of the processor
    AVFrame *m_onCard = nullptr;
    AVPacket *m_packet = nullptr;
    SwsContext *m_scale = nullptr;
    QSize m_from;
};

}  // namespace symbolon
