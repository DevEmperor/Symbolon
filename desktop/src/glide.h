// How things move in the windows: how lists scroll, and how one colour turns into another.
#pragma once

#include <QElapsedTimer>
#include <QHash>
#include <QObject>
#include <QPointF>
#include <QPointer>
#include <QTimer>
#include <QVariantAnimation>
#include <QWheelEvent>

#include <functional>

namespace symbolon {

// Takes the wheel and the touchpad over for every list in every window. Qt itself goes 72 pixels with one notch and stops
// dead as soon as the fingers leave the touchpad, which is far from what one is used to from a browser.
class Glide : public QObject {
    Q_OBJECT

public:
    // `calm` says whether nothing is to glide.
    explicit Glide(std::function<bool()> calm, QObject *parent = nullptr);

    // Between a solid colour and a see-through one, Qt passes a much brighter or darker one. This is how paint would mix.
    static QColor blend(const QColor &from, const QColor &to, qreal progress);

protected:
    bool eventFilter(QObject *object, QEvent *event) override;

private:
    // One list on its way
    class Ride : public QObject {
    public:
        Ride(QObject *list, QObject *parent);
        QObject *list() const { return m_list; }
        // False if there is nothing more in this direction.
        bool wheel(const QWheelEvent *event, bool calm);
        void stop();

    private:
        QPointF room(const QPointF &way) const;
        void move(const QPointF &by);
        void glide(const QPointF &by, int duration, QEasingCurve::Type curve);
        void begin();
        void settle();

        QPointer<QObject> m_list;
        QVariantAnimation m_glide;
        QPointF m_way;            // of the glide, altogether
        QPointF m_done;           // and what of it has been made
        bool m_moving = false;
        QTimer m_rest;            // nothing has come for a while
        QElapsedTimer m_notch;    // since the last one
        qreal m_haste = 1;
        QElapsedTimer m_clock;
        QList<QPair<qint64, QPointF>> m_trail;  // of the fingers, for the speed at the end
    };

    std::function<bool()> m_calm;
    QHash<QObject *, Ride *> m_rides;
};

}  // namespace symbolon
