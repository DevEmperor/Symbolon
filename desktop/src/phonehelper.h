// The helper on the phone, which opens apps in windows of this PC and switches Wi-Fi, Bluetooth and the hotspot. Android
// only gives these rights to what a PC has started with the program adb: by cable, or over the Wi-Fi if the phone lets it.
#pragma once

#include "phones.h"

#include <QElapsedTimer>
#include <QSet>
#include <QTimer>

#include <functional>

namespace symbolon {

class PhoneHelper : public Feature {
    Q_OBJECT
    // "yes", "gone" (there was one until the phone ended it), "none", or empty if the app on the phone does not know about it
    Q_PROPERTY(QString state READ state NOTIFY changed)
    Q_PROPERTY(bool starting READ starting NOTIFY changed)
    // What it waits for: "wireless", "cable", "allow" or "phone"
    Q_PROPERTY(QString waits READ waits NOTIFY changed)
    // What is being changed on the phone at the moment: "stay" or "wireless", see change()
    Q_PROPERTY(QString changes READ changes NOTIFY changed)
    // Why it did not work, as a sentence
    Q_PROPERTY(QString problem READ problem NOTIFY changed)

public:
    explicit PhoneHelper(Phone *phone);

    QString state() const { return m_state; }
    bool starting() const { return m_starting; }
    QString waits() const { return m_waits; }
    QString changes() const { return m_changes; }
    QString problem() const { return m_problem; }

    Q_INVOKABLE void start();
    Q_INVOKABLE void cancel();
    // "stay": locking the phone does not end it any more. "wireless": it can be started without a cable, for which the phone asks.
    Q_INVOKABLE void change(const QString &what);

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void ready();  // there is one, for the first time since this program runs or since it was gone

private:
    static QString findAdb();
    void begin(bool quietly);
    void look();
    void reach(int port, int tries);
    void launch(const QString &serial);
    bool wireless() const;
    void finish(const QString &problem = {});
    void wait(const QString &what);
    void run(const QStringList &arguments, std::function<void(const QString &)> done);

    QString m_state;
    bool m_starting = false;
    bool m_quietly = false;     // nobody has asked for it, so nobody hears about it
    bool m_tried = false;       // since the phone has connected
    bool m_returns = false;     // it was there a moment ago, so the phone may be back on the cable in a moment
    bool m_charging = false;    // when it begins to, somebody has plugged it in
    bool m_asked = false;       // the phone was asked for the way over the Wi-Fi
    QString m_remote;           // and lets this PC in here
    int m_later = 0;            // ms until it is tried again
    QString m_waits;
    QString m_changes;
    QString m_problem;
    QString m_adb;
    QString m_secret;
    bool m_ownServer = false;   // adb was not running before
    int m_round = 0;            // answers for an earlier one do not count
    QSet<QString> m_begun;      // the phones on which it was started
    QTimer m_again;
    QTimer m_patience;
    QTimer m_retry;
};

}  // namespace symbolon
