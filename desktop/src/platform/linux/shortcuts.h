// Keys that open the small panel at the tray and the window from everywhere. KDE takes and keeps them, and shows them in its own
// settings as well. Other desktops can bind the commands "symbolon panel" and "symbolon window" in theirs.
#pragma once

#include <QHash>
#include <QKeySequence>
#include <QObject>
#include <QVariantMap>

class QDBusMessage;
class QWindow;

namespace symbolon {

class Shortcuts : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool possible READ possible NOTIFY changed)
    Q_PROPERTY(QVariantMap keys READ keys NOTIFY changed)  // "panel" and "window": how the keys are called, or nothing
    Q_PROPERTY(QString problem READ problem NOTIFY changed)
    Q_PROPERTY(QString recorded READ recorded WRITE record NOTIFY changed)  // the one that waits for its keys
public:
    explicit Shortcuts(QObject *parent = nullptr) : QObject(parent) {}

    void begin();
    void leave();  // the desktop forgets them

    bool possible() const { return m_possible; }
    QVariantMap keys() const;
    QString problem() const { return m_problem; }
    QString recorded() const { return m_recorded; }
    void record(const QString &name);

    // Takes what was pressed in the window for the one that is recorded. If it has to be another one, problem() says why.
    Q_INVOKABLE void take(int key, int modifiers);
    Q_INVOKABLE void drop(const QString &name);

    // What the keyboard has sent, in the way in which desktops write it down. Empty if it cannot be a shortcut.
    static QKeySequence written(int key, Qt::KeyboardModifiers modifiers);

    // Under Wayland a window may only ask to come to the front. After a key was pressed for exactly that, KWin is told to do it.
    static void bringForward(QWindow *window);

signals:
    void changed();
    void pressed(const QString &name);

private slots:
    void allowed(const QString &name, const QVariantMap &options);
    void heard(const QString &component, const QString &name, qlonglong time);
    void moved(const QStringList &action, const QDBusMessage &message);

private:
    QKeySequence store(const QString &name, const QKeySequence &keys, uint how);
    void complain(const QString &problem);

    bool m_possible = false;
    QHash<QString, QKeySequence> m_keys;
    QString m_problem, m_recorded;
};

}  // namespace symbolon
