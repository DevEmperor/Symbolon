// The helper on the phone, which opens apps in windows of this PC and switches Wi-Fi, Bluetooth and the hotspot. Android
// only gives these rights to what a PC has started by cable, with the program adb.
#pragma once

#include "phones.h"

#include <QElapsedTimer>
#include <QSet>
#include <QTimer>

#include <functional>

namespace symbolon {

class PhoneHelper : public Feature {
    Q_OBJECT
    // "yes", "gone" (there was one until the phone restarted), "none", or empty if the app on the phone does not know about it
    Q_PROPERTY(QString state READ state NOTIFY changed)
    Q_PROPERTY(bool starting READ starting NOTIFY changed)
    // What it waits for: "cable", "allow" or "phone"
    Q_PROPERTY(QString waits READ waits NOTIFY changed)
    // Why it did not work, as a sentence
    Q_PROPERTY(QString problem READ problem NOTIFY changed)

public:
    explicit PhoneHelper(Phone *phone);

    QString state() const { return m_state; }
    bool starting() const { return m_starting; }
    QString waits() const { return m_waits; }
    QString problem() const { return m_problem; }

    Q_INVOKABLE void start();
    Q_INVOKABLE void cancel();

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void ready();  // there is one, for the first time since this program runs or since it was gone

private:
    static QString findAdb();
    void begin(bool quietly);
    void look();
    void launch(const QString &serial);
    void finish(const QString &problem = {});
    void wait(const QString &what);
    void run(const QStringList &arguments, std::function<void(const QString &)> done);

    QString m_state;
    bool m_starting = false;
    bool m_quietly = false;     // nobody has asked for it, so nobody hears about it
    bool m_tried = false;       // since the phone has connected
    QString m_waits;
    QString m_problem;
    QString m_adb;
    QString m_secret;
    bool m_ownServer = false;   // adb was not running before
    int m_round = 0;            // answers for an earlier one do not count
    QSet<QString> m_begun;      // the phones on which it was started
    QTimer m_again;
    QTimer m_patience;
};

}  // namespace symbolon
