// The phone in the sidebar of Dolphin and of the file dialogs of KDE, while it is connected. Only there if the plugins from
// desktop/kde are installed, which know what symbolon:/ means.
#pragma once

#include "phones.h"

#include <QTimer>

namespace symbolon {

class Dolphin : public QObject {
    Q_OBJECT
public:
    enum Place { Shown, Hidden, Gone };

    Dolphin(const Services &services, Phones *phones);
    ~Dolphin() override;

    static bool installed();
    // What the phone is called in the addresses: symbolon://NAME/
    static QString host(const Phone *phone) { return QStringLiteral("phone-") + phone->hexId(); }
    // KDE keeps the places as XML. Returns the same text with this one shown, hidden or gone, and everything else untouched.
    // A hidden one keeps its position and the name the user has given it. Without `add`, only one that is there is changed.
    static QByteArray changed(QByteArray places, const QString &host, const QString &name, Place place, bool add);

    void forget(const Phone *phone);

private:
    void update(bool late);
    void set(const QString &host, const QString &name, Place place);
    QString file() const;

    const Services &m_services;
    Phones *const m_phones;
    QHash<QString, Place> m_set;  // what was written last
    QTimer m_later;               // a short interruption changes nothing
};

}  // namespace symbolon
