#include "glide.h"

#include <QColor>
#include <QCoreApplication>
#include <QGuiApplication>
#include <QStyleHints>

#include <algorithm>
#include <cmath>

namespace symbolon {

namespace {
constexpr qreal kNotch = 130;            // pixels for one notch of a wheel, with the usual three lines of the desktop
constexpr qreal kMostHaste = 2.6;        // whoever turns the wheel quickly wants to get far
constexpr int kNotchGlide = 190;         // ms
constexpr qreal kFinger = 1.7;           // pixels for one of the touchpad
constexpr qint64 kTrail = 90;            // ms of the movement that say how fast it was in the end
constexpr int kCoast = 1300;             // ms until it has come to rest
constexpr qreal kSlowest = 120;          // pixels a second, below that it stays where it is
constexpr qreal kFastest = 9000;

qreal number(const QObject *list, const char *name) { return list->property(name).toReal(); }
}  // namespace

QColor Glide::blend(const QColor &from, const QColor &to, qreal progress)
{
    const auto mix = [progress](qreal a, qreal b) { return a + (b - a) * progress; };
    const QColor a = from.toRgb();
    const QColor b = to.toRgb();
    const qreal alpha = std::clamp(mix(a.alphaF(), b.alphaF()), 0.0, 1.0);
    if (alpha <= 0)
        return QColor::fromRgbF(b.redF(), b.greenF(), b.blueF(), 0);
    const auto part = [&](qreal x, qreal y) { return float(std::clamp(mix(x * a.alphaF(), y * b.alphaF()) / alpha, 0.0, 1.0)); };
    return QColor::fromRgbF(part(a.redF(), b.redF()), part(a.greenF(), b.greenF()), part(a.blueF(), b.blueF()), float(alpha));
}

Glide::Glide(std::function<bool()> calm, QObject *parent) : QObject(parent), m_calm(std::move(calm))
{
    qRegisterAnimationInterpolator<QColor>([](const QColor &from, const QColor &to, qreal progress) -> QVariant { return blend(from, to, progress); });
    QCoreApplication::instance()->installEventFilter(this);
}

bool Glide::eventFilter(QObject *object, QEvent *event)
{
    if (event->type() == QEvent::MouseButtonPress || event->type() == QEvent::TouchBegin) {
        // whoever clicks wants to hit what is there now
        for (Ride *ride : std::as_const(m_rides))
            ride->stop();
        return false;
    }
    if (event->type() != QEvent::Wheel || !object->inherits("QQuickFlickable") || !object->property("interactive").toBool())
        return false;
    Ride *&ride = m_rides[object];
    if (!ride) {
        ride = new Ride(object, this);
        connect(object, &QObject::destroyed, this, [this, object] { delete m_rides.take(object); });
    }
    // what a list cannot use goes to the one around it
    event->setAccepted(ride->wheel(static_cast<QWheelEvent *>(event), m_calm()));
    return true;
}

Glide::Ride::Ride(QObject *list, QObject *parent) : QObject(parent), m_list(list)
{
    m_glide.setStartValue(0.0);
    m_glide.setEndValue(1.0);
    // Step by step, because the page may grow or start somewhere else in the meantime
    connect(&m_glide, &QVariantAnimation::valueChanged, this, [this](const QVariant &value) {
        const QPointF now = m_way * value.toReal();
        const QPointF step = now - std::exchange(m_done, now);
        const QPointF before = {number(m_list, "contentX"), number(m_list, "contentY")};
        move(step);
        // at the end there is nothing to wait for
        if (!step.isNull() && before == QPointF(number(m_list, "contentX"), number(m_list, "contentY")))
            stop();
    });
    connect(&m_glide, &QVariantAnimation::finished, this, &Ride::settle);
    m_rest.setSingleShot(true);
    m_rest.setInterval(250);
    connect(&m_rest, &QTimer::timeout, this, [this] {
        if (m_glide.state() != QAbstractAnimation::Running)
            settle();
    });
    m_clock.start();
}

// How far it can still go in this direction.
QPointF Glide::Ride::room(const QPointF &way) const
{
    const auto along = [this](qreal way, const char *at, const char *origin, const char *content, const char *size, const char *before, const char *after) {
        const qreal first = number(m_list, origin) - number(m_list, before);
        const qreal last = std::max(first, number(m_list, origin) + number(m_list, content) + number(m_list, after) - number(m_list, size));
        const qreal here = number(m_list, at);
        return way < 0 ? std::min(0.0, std::max(way, first - here)) : std::max(0.0, std::min(way, last - here));
    };
    return {along(way.x(), "contentX", "originX", "contentWidth", "width", "leftMargin", "rightMargin"),
            along(way.y(), "contentY", "originY", "contentHeight", "height", "topMargin", "bottomMargin")};
}

void Glide::Ride::move(const QPointF &by)
{
    const QPointF step = room(by);
    if (step.x() != 0)
        m_list->setProperty("contentX", number(m_list, "contentX") + step.x());
    if (step.y() != 0)
        m_list->setProperty("contentY", number(m_list, "contentY") + step.y());
}

void Glide::Ride::glide(const QPointF &by, int duration, QEasingCurve::Type curve)
{
    m_glide.stop();
    m_way = by;
    m_done = {};
    m_glide.setDuration(duration);
    m_glide.setEasingCurve(curve);
    m_glide.start();
}

bool Glide::Ride::wheel(const QWheelEvent *event, bool calm)
{
    const bool fingers = event->source() != Qt::MouseEventNotSynthesized && !event->pixelDelta().isNull();
    if (event->phase() == Qt::ScrollBegin) {
        stop();
        m_trail.clear();
    }
    if (event->phase() == Qt::ScrollEnd) {
        // the fingers are off the touchpad, and the page goes on for a while
        const qint64 now = m_clock.elapsed();
        m_trail.removeIf([now](const auto &step) { return now - step.first > kTrail; });
        QPointF sum;
        for (const auto &step : std::as_const(m_trail))
            sum += step.second;
        const QPointF speed = m_trail.size() < 2 ? QPointF() : sum * 1000.0 / kTrail;
        m_trail.clear();
        const qreal most = std::max(std::abs(speed.x()), std::abs(speed.y()));
        if (most < kSlowest || calm)
            return false;
        // this curve begins five times as fast as its average, so it takes over at the speed of the fingers
        glide(speed * std::min(1.0, kFastest / most) * (kCoast / 1000.0 / 5), kCoast, QEasingCurve::OutQuint);
        return true;
    }
    if (fingers) {
        const QPointF way = -QPointF(event->pixelDelta()) * kFinger;
        if (room(way).isNull())
            return false;
        begin();
        m_glide.stop();
        move(way);
        m_trail.append({m_clock.elapsed(), way});
        m_rest.start();
        return true;
    }
    if (event->angleDelta().isNull())
        return false;
    const qreal lines = std::clamp(QGuiApplication::styleHints()->wheelScrollLines(), 1, 20) / 3.0;
    QPointF way = -QPointF(event->angleDelta()) / 120.0 * kNotch * lines;
    // with Shift, or where nothing goes up and down, the wheel moves it sideways
    if (way.x() == 0 && number(m_list, "contentWidth") > number(m_list, "width") + 1 && number(m_list, "contentHeight") <= number(m_list, "height") + 1)
        way = {way.y(), 0};
    if (room(way).isNull())
        return false;
    begin();
    m_rest.start();
    const QPointF left = m_glide.state() == QAbstractAnimation::Running ? m_way - m_done : QPointF();
    const bool onward = QPointF::dotProduct(left, way) >= 0;
    // one after the other, without a pause
    m_haste = onward && m_notch.isValid() && m_notch.elapsed() < 110 ? std::min(kMostHaste, m_haste + 0.18 * std::abs(event->angleDelta().y() + event->angleDelta().x()) / 120.0) : 1;
    m_notch.start();
    way = way * m_haste + (onward ? left : QPointF());
    if (calm) {
        m_glide.stop();
        move(way);
    } else {
        glide(way, kNotchGlide, QEasingCurve::OutCubic);
    }
    return true;
}

// The pages listen to these two, as if Qt itself had moved the list.
void Glide::Ride::begin()
{
    if (!std::exchange(m_moving, true))
        QMetaObject::invokeMethod(m_list, "movementStarted");
}

void Glide::Ride::settle()
{
    if (m_list && std::exchange(m_moving, false))
        QMetaObject::invokeMethod(m_list, "movementEnded");
}

void Glide::Ride::stop()
{
    m_glide.stop();
    settle();
}

}  // namespace symbolon
