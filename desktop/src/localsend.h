// Files and texts to and from devices with LocalSend, a free app for phones and computers of all kinds. Its protocol is
// public (github.com/localsend/protocol); this is an implementation of version 2 of its own.
//
// Off at first. While it is on, this PC tells its name to the network, and whoever sends something has to be let in every
// time. The connections are encrypted, but nobody has checked who the other side is: the name is only what it says itself.
#pragma once

#include "exchange.h"
#include "http.h"
#include "tls.h"

#include <QElapsedTimer>
#include <QUdpSocket>

namespace symbolon {

class LocalSend : public Exchange {
    Q_OBJECT
public:
    LocalSend(const Services &services, Around around, QObject *parent = nullptr);
    ~LocalSend() override;

    void setOn(bool on) override;
    QVariantList devices() const override;
    void watch(bool on) override;
    void refresh() override;

private:
    struct Peer {
        QString id;  // the hash of its certificate
        QString name;
        QString model;
        QString type;
        QHostAddress address;
        quint16 port = 0;
        bool encrypted = true;
        QElapsedTimer seen;
    };
    struct Wanted {
        QString name;
        qint64 size = 0;
        qint64 time = 0;
        QByteArray hash;
        QByteArray token;
        enum { Open, Coming, Here } state = Open;
    };
    // Somebody has been let in. All of it with m_mutex
    struct Session {
        QByteArray id;
        QString address;
        QHash<QString, Wanted> files;
        Places places;
        std::shared_ptr<Visit> visit;
        int coming = 0;
        QElapsedTimer quiet;
    };

    void start();
    void stop();
    QJsonObject describe() const;
    // --- finding each other
    void announce(bool question);
    void listen();
    void heard(const QJsonObject &body, const QHostAddress &from);
    void introduce(const Peer &peer);
    void tidy();
    // --- in the thread of a connection
    void serve(int line, const QString &address) override;
    void talk(TlsSocket &socket, const QString &address);
    void prepare(TlsSocket &socket, const HttpHead &head, const QString &address);
    void take(TlsSocket &socket, const HttpHead &head, const QString &address);
    void takeCancel(const HttpHead &head, const QString &address);
    void deliver(const std::shared_ptr<Visit> &visit, const Peer &peer, const QList<Item> &items, const QString &text);
    std::optional<HttpHead> ask(const std::shared_ptr<Visit> &visit, const Peer &peer, const QByteArray &path, const QByteArray &body, QByteArray &answer);
    std::unique_ptr<TlsSocket> reach(const std::shared_ptr<Visit> &visit, const Peer &peer);

    QString nameOf(const QString &device) const override;
    void begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text) override;
    void dropped(const std::shared_ptr<Visit> &visit) override;

    TlsIdentity m_identity;
    QUdpSocket m_radio;
    QTimer m_search;
    QTimer m_tidy;
    QList<Peer> m_peers;
    QHash<QString, QElapsedTimer> m_introduced;  // by address

    // with m_mutex
    QJsonObject m_self;  // what the others are told
    std::shared_ptr<Session> m_session;
};

}  // namespace symbolon
