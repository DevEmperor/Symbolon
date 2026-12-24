// The phone as a camera in PipeWire. Programs find it by the camera portal, such as Firefox, OBS and those of GNOME.
#pragma once

#include "videoscaler.h"
#include "virtualcamera.h"
#include "wire.h"

#include <atomic>
#include <mutex>

struct pw_stream;
struct spa_hook;
struct spa_pod;

namespace symbolon {

class PipeWireCamera : public VirtualCamera {
public:
    PipeWireCamera(const QString &name, QSize size, int fps, std::function<void()> changed);
    ~PipeWireCamera() override;

    bool ok() const override { return m_stream != nullptr; }
    void show(const AVFrame *frame) override;
    bool used() const override { return m_used; }

private:
    void formatChanged(uint32_t id, const spa_pod *param);
    void process();

    const QSize m_size;
    const std::function<void()> m_changed;
    pw_stream *m_stream = nullptr;
    std::unique_ptr<spa_hook> m_listener;
    std::atomic<bool> m_used = false;
    std::atomic<VideoScaler::Layout> m_layout = VideoScaler::Layout::I420;
    VideoScaler m_scaler;
    std::mutex m_mutex;  // for these
    Bytes m_picture;
    VideoScaler::Layout m_pictureLayout = VideoScaler::Layout::I420;
    uint64_t m_number = 0;
};

}  // namespace symbolon
