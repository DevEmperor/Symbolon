// For presentations: the light spot, which lies above all windows and lets every click through, and turning the slides
// with the volume keys of the phone.
#pragma once

#include "phones.h"

#include <QImage>
#include <QPointF>
#include <QTimer>

#include <memory>

class QScreen;

namespace symbolon {

// A small picture above everything else, somewhere on a screen.
class Overlay {
public:
    virtual ~Overlay() = default;
    virtual void show(QScreen *screen, const QPoint &corner) = 0;  // position on this screen
    virtual void hide() = 0;
};

class Laser : public QObject {
    Q_OBJECT
public:
    // `movePointer` is used where nothing can be drawn above other windows.
    Laser(const Services &services, Phones *phones, std::function<void(double, double)> movePointer, std::function<void(bool)> turnSlide, QObject *parent = nullptr);
    ~Laser() override;

private:
    void on();
    void off();
    void place();

    const Services &m_services;
    const std::function<void(double, double)> m_movePointer;
    const std::function<void(bool)> m_turnSlide;  // true = the next one
    std::unique_ptr<Overlay> m_overlay;
    bool m_on = false;
    const Phone *m_phone = nullptr;  // that holds the button
    QPointF m_position;  // of the middle, in the coordinates of all screens
    QTimer m_silence;    // the phone has gone while the button was held
};

}  // namespace symbolon
