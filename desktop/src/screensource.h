// The screens of this PC as pictures, and a pointer that can be put on any place of them. Every system has its own way.
#pragma once

#include <QList>
#include <QObject>
#include <QSize>
#include <QString>

#include <chrono>
#include <memory>

namespace symbolon {

struct Services;

class ScreenSource : public QObject {
    Q_OBJECT
public:
    // BGRx, in rows of `stride` bytes
    struct Frame {
        const uint8_t *data = nullptr;
        int stride = 0;
        QSize size;
    };
    struct Monitor {
        QString name;
        QSize size;
    };
    // The cameras of this PC work like monitors, only without a pointer
    enum class Wish { Monitors, SecondScreen, Camera };

    // What this system offers.
    static std::unique_ptr<ScreenSource> make(const Services &services, Wish wish);
    static bool hasCamera(bool dryRun);

    // Lets the user choose what may be seen, if that has not been settled before. Then comes ready() or failed().
    virtual void begin(int fps) = 0;

    // --- after ready(), from any thread ---
    virtual QList<Monitor> monitors() const = 0;
    virtual void choose(int monitor) = 0;
    // Waits for something new. The pixels stay until give(), and only one thread may ask.
    virtual bool take(Frame &frame, std::chrono::milliseconds patience) = 0;
    virtual void give() = 0;
    // Wakes up the one that waits.
    virtual void wake() = 0;

    virtual bool canPoint() const = 0;
    virtual void move(double x, double y) = 0;         // 0 … 1 on the chosen monitor
    virtual void button(int index, bool down) = 0;     // left, right, middle
    virtual void wheel(int vertical, int horizontal) = 0;  // 1/120 notches, up and right are positive

signals:
    void ready();
    void failed(const QString &why);  // as a sentence. Empty: the user has said no
    void over();                      // the desktop has ended it
};

}  // namespace symbolon
