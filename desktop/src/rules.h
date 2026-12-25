// Things that happen by themselves: when something is the case on the phone or on this PC, the other one does something.
// Whatever could open this PC for somebody else, such as unlocking it, is not among them.
#pragma once

#include "phones.h"

#include <QDateTime>
#include <QHash>
#include <QSet>
#include <QTimer>
#include <QVariantMap>

namespace symbolon {

class Rules : public QObject {
    Q_OBJECT
    // What the settings keep: id, on, when (connected, away, call, battery, full, plugged, unplugged, notification, locked,
    // unlocked, time), amount (minutes, percent, or the time in minutes after midnight), days ("12345", empty for all), app, words, act (lock, screen-off, sleep, pause, mute, command, message on this
    // PC, and ringer, dnd on the phone) and value. In addition last: when it has happened
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)
    // Actions that this PC does not know
    Q_PROPERTY(QStringList missing READ missing NOTIFY changed)

public:
    // What this PC can do: the name of the action, and its value
    Rules(const Services &services, Phones *phones, std::function<void(const QString &, const QString &)> here, QObject *parent = nullptr);

    QVariantList list() const;
    Q_INVOKABLE void save(const QString &id, const QVariantMap &rule);  // an empty id adds one
    Q_INVOKABLE void remove(const QString &id);
    Q_INVOKABLE void turn(const QString &id, bool on);
    // A new minute has begun: the day of the week, 1 for Monday, and the minutes after midnight
    Q_INVOKABLE void minuteBegins(int day, int minute);

    void pcLocked(bool locked);
    QStringList missing() const { return m_missing; }
    void setPossible(bool screenOff, bool sleep);

signals:
    void changed();

private:
    struct State {
        int level = -1;
        bool charging = false;
        QSet<QString> spent;  // rules about the battery that wait until it has changed for good
        qint64 left = 0;      // since when it is away; 0 at the beginning
        int absence = 0;      // counts, so that an old timer has nothing to say
    };

    QVariantList stored() const { return m_services.settings->value(QStringLiteral("rules")).toList(); }
    void store(const QVariantList &rules);
    void came(Phone *phone);
    void gone(Phone *phone);
    void received(Phone *phone, const Message &message);
    void battery(Phone *phone, int level, bool charging);
    // Every rule that is switched on and waits for this
    void when(const QString &what, Phone *phone, const std::function<bool(const QVariantMap &)> &fits = {});
    void run(const QVariantMap &rule, Phone *phone);
    void lookAtClock();

    const Services &m_services;
    Phones *const m_phones;
    const std::function<void(const QString &, const QString &)> m_here;
    QStringList m_missing;
    QHash<QString, State> m_states;      // by phone
    QHash<QString, qint64> m_last;       // by rule
    QHash<QString, QString> m_seen;      // notifications by phone and key, so that an update is not a new one
    QTimer m_clock;                      // only while there is a rule about the time
    QDateTime m_minute;                  // the last one that was looked at
};

}  // namespace symbolon
