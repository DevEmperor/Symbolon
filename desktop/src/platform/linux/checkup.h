// Looks for what could keep phone and PC apart, or a feature from working: network, port, firewall, VPN, the rights for the
// mouse, and the parts of the desktop that are needed. And measures how fast the way to the phone is.
#pragma once

#include "phones.h"

#include <QVariantMap>

namespace symbolon {

class Checkup : public QObject {
    Q_OBJECT
    // Maps with id, state (good, warning, bad), title, text, and perhaps action: "firewall" and "mouse" can be put right from here
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)
    Q_PROPERTY(bool running READ running NOTIFY changed)
    Q_PROPERTY(QString firewall READ firewall NOTIFY changed)  // the name of one that is on, and has not been opened from here
    // state: "", measuring, done or failed; and then delay (ms), out and in (Mbit/s, seen from this PC)
    Q_PROPERTY(QVariantMap speed READ speed NOTIFY speedChanged)

public:
    struct Around {
        std::function<QString()> error;            // why the port could not be opened
        std::function<QStringList()> addresses;
        quint16 port = 0;
        std::function<Phone *()> phone;            // the current one
    };

    Checkup(const Services &services, Phones *phones, Around around, QObject *parent = nullptr);

    QVariantList list() const { return m_list; }
    bool running() const { return m_waiting > 0; }
    QString firewall() const { return m_opened ? QString() : m_firewall; }
    QVariantMap speed() const { return m_speed; }

    Q_INVOKABLE void look();
    Q_INVOKABLE void measure();  // the way to the current phone
    // Asks for the password of an administrator. `sharing` also lets through what devices without Symbolon say to be found
    Q_INVOKABLE void openFirewall(bool sharing = false);
    // The same, so that the phone may use the mouse and the keyboard. A package has already settled that.
    Q_INVOKABLE void allowMouse();

signals:
    void changed();
    void speedChanged();

private:
    enum class State { Good, Warning, Bad };
    void put(int place, const QString &id, State state, const QString &title, const QString &text, const QString &action = {});
    void askDesktop();
    void lookAtMouse(const QString &problem = {});
    void foundFirewall(const QString &name);

    const Services &m_services;
    Phones *const m_phones;
    const Around m_around;
    QVariantList m_list;
    QVariantMap m_speed;
    QString m_firewall;
    bool m_opened = false;   // the firewall, from here
    bool m_reached = false;  // a phone has come through since the program is running
    int m_waiting = 0;
    int m_round = 0;
};

}  // namespace symbolon
