// The cameras of this PC (Video4Linux), as something a phone can look at like a screen.
#pragma once

#include "screensource.h"

#include <mutex>
#include <vector>

struct AVCodecContext;
struct AVFrame;
struct AVPacket;
struct SwsContext;

namespace symbolon {

class Webcam : public ScreenSource {
    Q_OBJECT
public:
    struct Device {
        QString path;
        QString name;
    };
    // Those that give pictures this program understands. Virtual ones are left out, they only show what another program sends.
    static QList<Device> all();

    Webcam();
    ~Webcam() override;

    void begin(int fps) override;
    QList<Monitor> monitors() const override;
    void choose(int monitor) override;
    bool take(Frame &frame, std::chrono::milliseconds patience) override;
    void give() override {}
    void wake() override;

    bool canPoint() const override { return false; }
    void move(double, double) override {}
    void button(int, bool) override {}
    void wheel(int, int) override {}

private:
    struct Part {
        void *data = nullptr;
        size_t size = 0;
    };
    QString open(const QString &path);  // empty if it runs, otherwise why it does not
    void close();
    bool convert(const uint8_t *data, size_t size);

    mutable std::mutex m_mutex;  // for the list
    QList<Device> m_devices;
    QList<QSize> m_sizes;
    int m_wake = -1;

    // only the thread that takes pictures
    int m_chosen = -1;
    int m_file = -1;
    uint32_t m_format = 0;
    QSize m_size;
    int m_stride = 0;
    std::vector<Part> m_parts;
    AVCodecContext *m_codec = nullptr;
    AVPacket *m_packet = nullptr;
    AVFrame *m_frame = nullptr;
    SwsContext *m_scale = nullptr;
    std::vector<uint8_t> m_padded;
    std::vector<uint8_t> m_pixels;
};

}  // namespace symbolon
