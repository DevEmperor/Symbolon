#include "movingstrip.h"

#include <QGuiApplication>
#include <QMouseEvent>
#include <QStyleHints>

#include <utility>

namespace symbolon {

namespace {
// Marking text and pulling a slider also begin with a press and a movement.
bool dragsItself(const QObject *item) { return item && (item->property("cursorPosition").isValid() || item->property("visualPosition").isValid()); }
}  // namespace

MovingStrip::MovingStrip(QQuickItem *parent) : QQuickItem(parent)
{
    // while a tooltip is open, a filter of the window itself would not see everything
    QCoreApplication::instance()->installEventFilter(this);
}

void MovingStrip::take(bool taken)
{
    if (std::exchange(m_taken, taken) != taken)
        emit takenChanged();
}

void MovingStrip::itemChange(ItemChange change, const ItemChangeData &data)
{
    if (change == ItemSceneChange) {
        m_window = data.window;
        m_pressed = false;
    }
    QQuickItem::itemChange(change, data);
}

bool MovingStrip::eventFilter(QObject *object, QEvent *event)
{
    if (object != m_window)
        return false;
    switch (event->type()) {
    case QEvent::MouseButtonPress:
    case QEvent::MouseButtonDblClick: {
        const auto *mouse = static_cast<QMouseEvent *>(event);
        m_from = mouse->scenePosition();
        m_pressed = mouse->button() == Qt::LeftButton;
        m_inside = m_pressed && isVisible() && isEnabled() && contains(mapFromScene(m_from));
        m_twice = event->type() == QEvent::MouseButtonDblClick;
        take(false);
        return false;
    }
    case QEvent::MouseButtonRelease: {
        auto *mouse = static_cast<QMouseEvent *>(event);
        const QObject *below = mouse->exclusiveGrabber(mouse->points().constFirst());
        const bool twice = std::exchange(m_twice, false) && std::exchange(m_pressed, false) && m_inside;
        m_pressed = false;
        take(false);
        // a list takes every press, in case it is pulled
        if (twice && (!below || below->inherits("QQuickFlickable")))
            emit doubleClicked();
        return false;
    }
    case QEvent::MouseMove: {
        auto *mouse = static_cast<QMouseEvent *>(event);
        if (!(mouse->buttons() & Qt::LeftButton))
            m_pressed = false;
        if (!m_pressed || (mouse->scenePosition() - m_from).manhattanLength() < QGuiApplication::styleHints()->startDragDistance())
            return false;
        m_pressed = false;
        const QEventPoint &point = mouse->points().constFirst();
        const QObject *below = mouse->exclusiveGrabber(point);
        take(dragsItself(below));
        if (m_taken || !m_inside)
            return false;
        // the button below was not meant
        if (below)
            mouse->setExclusiveGrabber(point, nullptr);
        m_window->startSystemMove();
        return true;
    }
    default:
        return false;
    }
}

}  // namespace symbolon
