// What the phone shows about this PC: battery of a notebook and whether the screen is locked. Also plays the sound that
// helps to find the PC.
#pragma once

#include "phones.h"

#include <QTimer>
#include <QVariantMap>

#include <atomic>
#include <memory>

namespace symbolon {

class PcStatus : public QObject {
    Q_OBJECT
public:
    PcStatus(const Services &services, Phones *phones, QObject *parent = nullptr);
    ~PcStatus() override;

    bool locked() const { return m_locked; }
    void begin();

signals:
    void lockedChanged(bool locked);
    void woke();  // after standby

private slots:
    void batteryChanged(const QString &interface, const QVariantMap &values, const QStringList &gone);
    void sessionChanged(const QString &interface, const QVariantMap &values, const QStringList &gone);
    void screenLocked(bool locked);
    void prepareForSleep(bool sleeping);

private:
    void send(Phone *phone);
    void ring(bool on, const QString &phoneName);

    const Services &m_services;
    Phones *const m_phones;
    bool m_hasBattery = false;
    int m_level = 0;
    bool m_charging = false;
    bool m_locked = false;
    std::shared_ptr<std::atomic<bool>> m_ringing;
    QTimer m_ringLimit;
};

}  // namespace symbolon
