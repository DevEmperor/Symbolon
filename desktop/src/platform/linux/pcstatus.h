// What the phone shows about this PC: battery of a notebook, whether the screen is locked, and what it allows. Also plays
// the sound that helps to find the PC.
#pragma once

#include "phones.h"

#include <QTimer>
#include <QVariantMap>

#include <atomic>
#include <memory>

namespace symbolon {

class Power;

class PcStatus : public QObject {
    Q_OBJECT
public:
    PcStatus(const Services &services, Phones *phones, Power *power, QObject *parent = nullptr);
    ~PcStatus() override;

    bool locked() const { return m_locked; }
    void begin();

signals:
    void lockedChanged(bool locked);
    void fallsAsleep();
    void woke();  // after standby

private slots:
    void batteryChanged(const QString &interface, const QVariantMap &values, const QStringList &gone);
    void sessionChanged(const QString &interface, const QVariantMap &values, const QStringList &gone);
    void screenLocked(bool locked);
    void prepareForSleep(bool sleeping);

private:
    void send(Phone *phone);
    void sendAll();
    void ring(bool on, const QString &phoneName);

    const Services &m_services;
    Phones *const m_phones;
    Power *const m_power;
    bool m_hasBattery = false;
    int m_level = 0;
    bool m_charging = false;
    bool m_locked = false;
    std::shared_ptr<std::atomic<bool>> m_ringing;
    QTimer m_ringLimit;
};

}  // namespace symbolon
