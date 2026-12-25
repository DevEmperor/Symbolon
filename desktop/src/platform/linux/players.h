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
    struct Cover {
        QByteArray source;  // a sum of what the player gave
        QByteArray picture; // small, as a JPEG
        QString id;         // the same picture has the same one, whatever the player calls it
    };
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
        QElapsedTimer asked;        // since somebody has pressed a button here
        bool wanted = false;        // and whether it should play since then
        QElapsedTimer interrupted;  // since it says that it is paused, although nobody has asked here
        Cover cover;                // the one that is shown
        QString covered;            // the title it belongs to
        QElapsedTimer bare;         // since the player has another one that is not there yet, or none
    };

    void appeared(const QString &service);
    void take(Player &player, const QVariantMap &values);
    void askPosition(const QString &service);
    void askSoon(const QString &service);  // after a jump
    bool plays(const Player &player) const;  // also while it only waits for the network
    void want(Player &player, bool playing);
    void pauseOne(Player &player);
    void tellAgain(int later);  // when time alone changes what is shown
    QList<const Player *> worthShowing() const;  // the one that plays first
    void updateNow();
    void tell(Phone *phone = nullptr);
    void fetchCover(const QString &art);
    void keepCover(const QString &art, const QByteArray &data);
    void chooseCover(Player &player);
    void act(const Message &message);
    void call(const QString &service, const QString &method, const QVariantList &arguments = {});
    Player *byOwner(const QString &owner);
    QString artOf(const Player &player) const;

    const Services &m_services;
    Phones *const m_phones;
    QHash<QString, Player> m_players;      // by service
    QHash<QString, Cover> m_covers;        // by address; the ones of the current pieces
    QSet<QString> m_fetching;              // the ones that are on their way from the internet, or did not come
    QHash<QString, QSet<QString>> m_sent;  // the covers that each phone has
    QVariantMap m_now;
    QStringList m_held;
    QSet<QString> m_calling;              // the phones that are in a call
    QTimer m_soon;                         // several changes in a row become one message
    QNetworkAccessManager *m_network = nullptr;
};

}  // namespace symbolon
