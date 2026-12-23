// The notifications of the phone on this PC, with their buttons and with answers.
#pragma once

#include "phones.h"

#include <QVariantMap>

namespace symbolon {

class PhoneNotifications : public Feature {
    Q_OBJECT
    // Maps with key, app, title, text, time, clearable, reply, actions, icon and code; the newest first
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)

public:
    explicit PhoneNotifications(Phone *phone);

    QVariantList list() const;
    Q_INVOKABLE void dismiss(const QString &key);
    Q_INVOKABLE void dismissAll();
    Q_INVOKABLE void act(const QString &key, int index);
    Q_INVOKABLE void reply(const QString &key, const QString &text);

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();

private:
    struct Entry {
        QVariantMap shown;
        qint64 time = 0;
    };

    void arrived(const Message &message);
    void gone(const QString &key);
    QString noteOf(const QString &key) const;

    QHash<QString, Entry> m_entries;
};

}  // namespace symbolon
