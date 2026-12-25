// Locking, sleeping, switching off: what the phone may do with this PC.
#pragma once

#include "phones.h"

#include <QTimer>
#include <QVariantMap>

namespace symbolon {

class Power : public QObject {
    Q_OBJECT
    // What happens by itself after a while: action (pause, screen-off, lock, sleep, shutdown) and at (ms since 1970). Empty
    // when nothing is planned.
    Q_PROPERTY(QVariantMap planned READ planned NOTIFY changed)
    // What can be planned here
    Q_PROPERTY(QStringList plannable READ plannable NOTIFY changed)
public:
    Power(const Services &services, Phones *phones, QObject *parent = nullptr);

    QVariantMap planned() const { return m_plan; }
    QStringList plannable() const;
    // No minutes: what was planned does not happen
    Q_INVOKABLE void plan(const QString &action, int minutes);

    void begin();
    // What is possible and allowed, separated by spaces: "sleep restart shutdown screen-off unlock"
    QString abilities() const;
    bool can(const QString &action) const { return m_can.contains(action); }
    // Whoever calls this has made sure that it may be done.
    void act(const QString &action);
    // Keeps the screen from going dark while the phone steers, if that is switched on.
    void setSteering(bool steering);
    bool awake() const { return m_inhibition != 0; }

signals:
    void changed();
    void pauseWanted();  // the music, when the time has come

private:
    void lookAtPlan();
    void ask(const QString &method, const QString &ability);
    void adjustAwake();
    void logind(const QString &method, const QVariantList &arguments);

    const Services &m_services;
    QStringList m_can;
    QVariantMap m_plan;
    QTimer m_planned;
    bool m_warned = false;
    bool m_steering = false;
    uint m_inhibition = 0;
    bool m_inhibiting = false;
};

}  // namespace symbolon
