// The switches and sliders of the phone: torch, ringer, do not disturb, volumes, brightness …
#pragma once

#include "phones.h"

#include <QTimer>
#include <QVariantMap>

namespace symbolon {

class Controls : public Feature {
    Q_OBJECT
    // What each one is set to: "torch": true, "ringer": "vibrate", "music": 40 (percent) …
    Q_PROPERTY(QVariantMap state READ state NOTIFY changed)
    // "yes", or the name of the permission that is missing. What the phone does not have is not in here.
    Q_PROPERTY(QVariantMap can READ can NOTIFY changed)
    // The ones that have been changed here and whose answer is still on its way
    Q_PROPERTY(QStringList waiting READ waiting NOTIFY changed)

public:
    explicit Controls(Phone *phone);

    QVariantMap state() const;
    QVariantMap can() const { return m_can; }
    QStringList waiting() const { return m_wanted.keys(); }

    // Shows the new value at once. If the phone does not agree within four seconds, the old one comes back.
    Q_INVOKABLE void set(const QString &what, const QVariant &value);

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void refused(const QString &what, const QString &reason);

private:
    struct Wanted {
        QVariant value;
        qint64 until = 0;
    };

    void expire();

    QVariantMap m_state;
    QVariantMap m_can;
    QHash<QString, Wanted> m_wanted;
    QTimer m_expiry;
};

}  // namespace symbolon
