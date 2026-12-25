// The strip at the top of a window that moves it, whatever lies in it.
#pragma once

#include <QPointF>
#include <QPointer>
#include <QQuickItem>
#include <QQuickWindow>

namespace symbolon {

// It only watches. A pointer handler over the buttons would do the same in QML, but it keeps every click for itself.
class MovingStrip : public QQuickItem {
    Q_OBJECT
    // The mouse marks text or pulls a slider somewhere in the window, so nothing else may follow it.
    Q_PROPERTY(bool taken READ taken NOTIFY takenChanged)

public:
    explicit MovingStrip(QQuickItem *parent = nullptr);
    bool taken() const { return m_taken; }

signals:
    void takenChanged();
    // on the strip, and nothing below has a use for it
    void doubleClicked();

protected:
    void itemChange(ItemChange change, const ItemChangeData &data) override;
    bool eventFilter(QObject *object, QEvent *event) override;

private:
    void take(bool taken);

    QPointer<QQuickWindow> m_window;
    QPointF m_from;
    bool m_pressed = false;  // and has not moved far
    bool m_inside = false;   // it was on the strip
    bool m_twice = false;    // it was the second one of a double click
    bool m_taken = false;
};

}  // namespace symbolon
