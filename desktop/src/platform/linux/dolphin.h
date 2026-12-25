// The phone in the sidebar of Dolphin and of the file dialogs of KDE, while it is connected. If the plugins from desktop/kde are
// installed, they know what symbolon:/ means. Without them, such as in the AppImage, the entry leads to the server in dav.h.
#pragma once

#include "phones.h"

#include <QTimer>
#include <QUrl>

#include <functional>

namespace symbolon {

class Dolphin : public QObject {
    Q_OBJECT
public:
    enum Place { Shown, Hidden, Gone };

    Dolphin(const Services &services, Phones *phones);
    ~Dolphin() override;

    static bool installed();  // the plugins
    static bool possible();
    // What the phone is called in the addresses: symbolon://NAME/
    static QString host(const Phone *phone) { return QStringLiteral("phone-") + phone->hexId(); }
    // KDE keeps the places as XML. Returns the same text with this one shown, hidden or gone, and everything else untouched.
    // A hidden one keeps its position and the name the user has given it. Without `add`, only one that is there is changed.
    // It leads to `link`, or without one to symbolon:/
    static QByteArray changed(QByteArray places, const QString &host, const QString &name, Place place, bool add, const QUrl &link = {});

    // The phone has got another name. An entry that the user has renamed keeps theirs.
    static QByteArray renamed(QByteArray places, const QString &host, const QString &before, const QString &name);

    void forget(const Phone *phone);

private:
    bool write(const std::function<QByteArray(const QByteArray &)> &how);
    void update(bool late);
    void set(const QString &host, const QString &name, Place place, const QUrl &link = {});
    QString file() const;

    const Services &m_services;
    Phones *const m_phones;
    QHash<QString, Place> m_set;  // what was written last
    QTimer m_later;               // a short interruption changes nothing
};

}  // namespace symbolon
