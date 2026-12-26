// The way for phones that are not in the same network: over the internet, straight or over a relay. A small program of its own does that,
// see far/ and "From outside" in docs/PROTOCOL.md. It only runs while a phone may come that way. What it brings arrives at the usual
// port, from the address kOutside, and has to prove who it is like everything else.
#pragma once

#include "phones.h"
#include "store.h"

#include <QHash>
#include <QPointer>
#include <QTimer>
#include <QVariantMap>

class QProcess;

namespace symbolon {

class Far : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool possible READ possible CONSTANT)          // the program for it is there
    // "off", "waiting" (no phone wants to come that way), "starting", "ready", "offline" (no relay can be reached), "failed"
    Q_PROPERTY(QString state READ state NOTIFY changed)
    Q_PROPERTY(QString problem READ problem NOTIFY changed)

public:
    struct Around {
        Store *store;
        std::function<void()> save;
        quint16 port;
    };

    Far(const Services &services, Phones *phones, Around around, QObject *parent = nullptr);
    ~Far() override;

    bool possible() const { return !m_program.isEmpty(); }
    QString state() const;
    QString problem() const { return m_problem; }

    // Somebody has switched it here. The phones that are paired follow. One that is away does so when it comes back, and one with an
    // older app after its update.
    Q_INVOKABLE void set(bool on);
    // The addresses of relays to use instead of the public ones, with spaces between them. False if there is something else in it
    Q_INVOKABLE bool setRelays(const QString &relays);
    // The list of paired phones is another one.
    void refresh();
    // A phone has just been paired. It does the same as the others.
    void welcome(const Id &phone);
    // The PC was asleep.
    void networkChanged() { say(QStringLiteral("changed")); }

signals:
    void changed();

private:
    bool on() const { return possible() && m_services.settings->on("far"); }
    QString allowed() const;
    void start();
    void stop(bool patiently = false);
    void say(const QString &line);
    void heard(const QString &line);
    void received(Phone *phone, const Message &message);
    Device *device(const Phone *phone);
    // How things stand here, and whether the phone should do the same.
    void tell(Phone *phone);
    void tellAll();
    // Other relays, for the phones that need them right now. True if there are any.
    bool tellAhead();

    const Services &m_services;
    Phones *const m_phones;
    const Around m_around;
    const QString m_program;
    QPointer<QProcess> m_process;
    QTimer m_again;           // starts it once more after it has ended by itself
    int m_failed = 0;
    QString m_id;             // how phones call this PC
    QString m_relay;          // and where
    bool m_offline = false;
    QString m_problem;
    QHash<QString, QString> m_ways;  // by the id of the phone out there: "direct" or "relay"
};

}  // namespace symbolon
