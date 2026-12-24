// The phone as a device like /dev/video7, which every program takes for a camera. The kernel module v4l2loopback makes it possible.
#pragma once

#include "videoscaler.h"
#include "virtualcamera.h"
#include "wire.h"

#include <atomic>
#include <mutex>
#include <thread>

namespace symbolon {

class LoopbackCamera : public VirtualCamera {
public:
    // The device that camera/symbolon-camera.c has made, or nothing. Those of other programs are left alone.
    static QString device();

    LoopbackCamera(const QString &path, QSize size, int fps, std::function<void()> changed);
    ~LoopbackCamera() override;

    bool ok() const override { return m_file >= 0; }
    void show(const AVFrame *frame) override;
    bool used() const override { return m_used; }
    QSize size() const { return m_size; }

private:
    void write();
    void watch();

    QSize m_size;
    const std::function<void()> m_changed;
    int m_file = -1;
    int m_end = -1;
    std::atomic<bool> m_used = false;
    VideoScaler m_scaler;
    std::mutex m_mutex;  // for the picture
    Bytes m_picture;
    std::thread m_thread;
};

}  // namespace symbolon
