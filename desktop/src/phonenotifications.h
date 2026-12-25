// The notifications of the phone on this PC, with their buttons and with answers, what was there earlier, and things that
// run at the moment, such as a delivery, a route or a download.
#pragma once

#include "keptlist.h"
#include "phones.h"

#include <QVariantMap>

namespace symbolon {

class PhoneNotifications : public Feature {
    Q_OBJECT
    // Maps with key, app, package (if the app can be opened), title, text, time, clearable, reply, actions, icon and code; the newest first
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)
    // What is gone from the phone: id, app, title, text, day, clock, icon and code. Kept as long as this program runs
    Q_PROPERTY(QVariantList earlier READ earlier NOTIFY changed)
    // Maps with key, app, title, text, icon, progress (0 to 1, -1 = unknown) and until (when a countdown ends, in ms)
    Q_PROPERTY(QVariantList live READ live NOTIFY liveChanged)

public:
    explicit PhoneNotifications(Phone *phone);

    QVariantList list() const;
    QVariantList earlier() const;
    QVariantList live() const { return m_live; }
    Q_INVOKABLE void dismiss(const QString &key);
    Q_INVOKABLE void dismissAll();
    Q_INVOKABLE void act(const QString &key, int index);
    Q_INVOKABLE void reply(const QString &key, const QString &text);
    Q_INVOKABLE void forget();  // everything that was there earlier

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void liveChanged();

private:
    struct Entry {
        QVariantMap shown;
        qint64 time = 0;
    };

    void renew();
    void arrived(const Message &message);
    void popUp(const Message &message, const Entry &entry);
    void open(const QString &package);
    void gone(const QString &key);
    void keep(const Entry &entry);
    void lives(const Message &message);
    QString noteOf(const QString &key) const;

    QHash<QString, Entry> m_entries;
    QList<Entry> m_earlier;  // the latest first
    mutable KeptList m_list, m_history;
    QVariantList m_live;
    int m_kept = 0;
};

}  // namespace symbolon
