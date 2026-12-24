// A camera that only exists for other programs, which see in it what a phone sends.
//
// Every system has its own kind of it, see src/platform. On Linux there are two at once: one in PipeWire, which needs nothing, but is only seen
// by newer programs, and one that looks like a real device, which all of them know and which has to be set up once.
#pragma once

#include <QSize>
#include <QString>

#include <functional>
#include <memory>
#include <vector>

struct AVFrame;

namespace symbolon {

class VirtualCamera {
public:
    virtual ~VirtualCamera() = default;
    virtual bool ok() const = 0;
    // From any thread, but only from one at a time.
    virtual void show(const AVFrame *frame) = 0;
    // Another program is looking.
    virtual bool used() const = 0;

    // `changed` is called from any thread when a program begins or ends to look.
    static std::vector<std::unique_ptr<VirtualCamera>> make(const QString &name, QSize size, int fps, const std::function<void()> &changed);

    // Whether every program can see it: "ready", "setup" (this can be changed with a click), "module" (something has to be installed first)
    // or nothing if the system has no such thing.
    static QString everywhere();
    // Asks for the password of the system. `done` gets nothing if it worked, or what went wrong.
    static void setUp(bool on, const std::function<void(const QString &problem)> &done);
};

}  // namespace symbolon
