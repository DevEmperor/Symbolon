// Locking, sleeping, switching off: what the phone may do with this PC.
#pragma once

#include "phones.h"

namespace symbolon {

class Power : public QObject {
    Q_OBJECT
public:
    Power(const Services &services, Phones *phones, QObject *parent = nullptr);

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

private:
    void ask(const QString &method, const QString &ability);
    void adjustAwake();
    void logind(const QString &method, const QVariantList &arguments);

    const Services &m_services;
    QStringList m_can;
    bool m_steering = false;
    uint m_inhibition = 0;
    bool m_inhibiting = false;
};

}  // namespace symbolon
