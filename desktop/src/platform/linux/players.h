// The media players of this PC (MPRIS) for the remote control on the phone.
#pragma once

#include "phones.h"

#include <QDBusMessage>  // the slots below only work with the whole type
#include <QElapsedTimer>
#include <QTimer>
#include <QVariantMap>

class QNetworkAccessManager;

namespace symbolon {

class Players : public QObject {
    Q_OBJECT
    // The one that plays, for the window: id, name, title, artist, playing, next, previous, cover, and raise if its window can
    // be fetched. Empty without music.
    Q_PROPERTY(QVariantMap now READ now NOTIFY nowChanged)
public:
    Players(const Services &services, Phones *phones, QObject *parent = nullptr);

    void begin();
    // Pauses what is playing during a call of this phone, and goes on with it when no phone is in a call any more.
    void hold(const QString &phone, bool on);
    void pause();

    QVariantMap now() const { return m_now; }
    // play-pause, next, previous
    Q_INVOKABLE void act(const QString &action);
    // Brings the window of that player to the front
    Q_INVOKABLE void raise();

signals:
    void nowChanged();

private slots:
    void ownerChanged(const QString &name, const QString &before, const QString &now);
    void propertiesChanged(const QString &interface, const QVariantMap &values, const QStringList &gone, const QDBusMessage &message);
    void seeked(qlonglong position, const QDBusMessage &message);

private:
    struct Player {
        QString service;    // org.mpris.MediaPlayer2.vlc
        QString owner;      // :1.42
        uint process = 0;
        QString name;
        bool canRaise = false;
        QString program;    // the name of its .desktop file
        QVariantMap values;
        QVariantMap metadata;
        qint64 position = 0;  // ms, at the time of `since`
        QElapsedTimer since;
        qint64 changed = 0;   // the one that was used last comes first
    };

    void appeared(const QString &service);
    void take(Player &player, const QVariantMap &values);
    void askPosition(const QString &service);
    void askSoon(const QString &service);  // after a jump
    QList<const Player *> worthShowing() const;  // the one that plays first
    void updateNow();
    void tell(Phone *phone = nullptr);
    void sendCover(const QString &art, Phone *phone);
    void act(const Message &message);
    void call(const QString &service, const QString &method, const QVariantList &arguments = {});
    Player *byOwner(const QString &owner);
    QString artOf(const Player &player) const;

    const Services &m_services;
    Phones *const m_phones;
    QHash<QString, Player> m_players;      // by service
    QHash<QString, QByteArray> m_covers;   // by name; the ones of the current pieces
    QVariantMap m_now;
    QStringList m_held;
    QSet<QString> m_calling;              // the phones that are in a call
    QTimer m_soon;                         // several changes in a row become one message
    QNetworkAccessManager *m_network = nullptr;
};

}  // namespace symbolon
