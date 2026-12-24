// Files and texts to and from devices with LocalSend, a free app for phones and computers of all kinds. Its protocol is
// public (github.com/localsend/protocol); this is an implementation of version 2 of its own.
//
// Off at first. While it is on, this PC tells its name to the network, and whoever sends something has to be let in every
// time. The connections are encrypted, but nobody has checked who the other side is: the name is only what it says itself.
#pragma once

#include "http.h"
#include "tls.h"
#include "transfers.h"

#include <QDeadlineTimer>
#include <QElapsedTimer>
#include <QHostAddress>
#include <QThreadPool>
#include <QUdpSocket>

#include <condition_variable>
#include <set>
#include <thread>

namespace symbolon {

class LocalSend : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool on READ on WRITE setOn NOTIFY changed)
    Q_PROPERTY(QString problem READ problem NOTIFY changed)
    // key, name, detail, icon, usable
    Q_PROPERTY(QVariantList devices READ devices NOTIFY devicesChanged)
    // Somebody wants to send something: title, detail, text (true if it is one). Empty if nobody does
    Q_PROPERTY(QVariantMap asking READ asking NOTIFY askingChanged)
    // What has gone over, the latest first: key, name, detail, state (running, done, failed), progress, incoming, files
    Q_PROPERTY(QVariantList visits READ visits NOTIFY visitsChanged)

public:
    struct Around {
        std::function<QString()> name;
        std::function<QString()> folder;  // for what arrives
        quint16 port = 53317;
        bool onlyHere = false;            // tests: nothing leaves this PC
    };
    LocalSend(const Services &services, Around around, QObject *parent = nullptr);
    ~LocalSend() override;

    bool on() const { return m_listener >= 0; }
    Q_INVOKABLE void setOn(bool on);
    QString problem() const { return m_problem; }
    QVariantList devices() const;
    QVariantMap asking() const { return m_asking; }
    QVariantList visits() const;

    // The page is there: looks for devices again and again, and forgets those that have gone.
    Q_INVOKABLE void watch(bool on);
    Q_INVOKABLE void refresh();
    Q_INVOKABLE void send(const QString &device, const QList<QUrl> &urls);
    Q_INVOKABLE void sendText(const QString &device, const QString &text);
    Q_INVOKABLE void sendClipboard(const QString &device);
    Q_INVOKABLE void chooseFiles(const QString &device);
    Q_INVOKABLE void answer(bool yes);
    Q_INVOKABLE void cancel(int visit);
    Q_INVOKABLE void open(int visit);
    Q_INVOKABLE void showInFolder(int visit);

signals:
    void changed();
    void devicesChanged();
    void askingChanged();
    void visitsChanged();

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
    // Several files that go over together
    struct Visit {
        int id = 0;
        bool incoming = false;
        QString name;
        QString who;
        std::atomic<qint64> total = 0;
        std::atomic<qint64> done = 0;
        std::atomic<int> state = 0;
        std::atomic<bool> waiting = false;  // for the answer of the other side
        std::atomic<bool> cancelled = false;
        // with m_mutex
        QString problem;
        QStringList paths;
        std::set<TlsSocket *> sockets;
    };
    struct Wanted {
        QString name;
        qint64 size = 0;
        qint64 time = 0;
        QByteArray hash;
        QByteArray token;
        enum { Open, Coming, Here } state = Open;
    };
    // Somebody asks. All of it with m_mutex
    struct Offer {
        QString who;
        QString address;
        QHash<QString, Wanted> files;
        QStringList names;
        qint64 total = 0;
        QString text;
        bool isText = false;
        QString folder;  // comes with the answer
        enum { None, Yes, No, Gone } answer = None;
    };
    // Somebody has been let in. All of it with m_mutex
    struct Session {
        QByteArray id;
        QString address;
        QString folder;
        QHash<QString, Wanted> files;
        QHash<QString, QString> folders;  // one that exists already gets a new name, once for all its files
        std::shared_ptr<Visit> visit;
        int coming = 0;
        QElapsedTimer quiet;
    };
    struct Item {
        QString path;  // or
        QByteArray data;
        QString name;
        qint64 size = 0;
        qint64 time = 0;
    };

    bool start();
    void stop();
    QJsonObject describe() const;
    // --- finding each other
    QList<QNetworkInterface> networks() const;
    void announce(bool question);
    void listen();
    void heard(const QJsonObject &body, const QHostAddress &from);
    void introduce(const Peer &peer);
    // --- in the thread of a connection
    void accept(int listener);
    void serve(TlsSocket &socket, const QString &address);
    void prepare(TlsSocket &socket, const HttpHead &head, const QString &address);
    void take(TlsSocket &socket, const HttpHead &head, const QString &address);
    void takeCancel(const HttpHead &head, const QString &address);
    void deliver(const std::shared_ptr<Visit> &visit, const Peer &peer, const QList<Item> &items, const QString &text);
    std::optional<HttpHead> ask(const std::shared_ptr<Visit> &visit, const Peer &peer, const QByteArray &path, const QByteArray &body, QByteArray &answer);
    std::unique_ptr<TlsSocket> reach(const std::shared_ptr<Visit> &visit, const Peer &peer);
    // --- what is shown
    void begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text = {});
    std::shared_ptr<Visit> add(const QString &who, const QString &name, bool incoming);  // with m_mutex
    void end(const std::shared_ptr<Visit> &visit, const QString &problem = {});
    void question();
    void arrived(const std::shared_ptr<Visit> &visit);
    void tidy();
    std::shared_ptr<Visit> find(int visit) const;

    const Services &m_services;
    const Around m_around;
    TlsIdentity m_identity;
    QString m_problem;
    quint16 m_port = 0;
    std::atomic<int> m_listener = -1;
    std::atomic<bool> m_running = false;
    std::thread m_acceptor;
    QThreadPool m_threads;
    QUdpSocket m_radio;
    QTimer m_search;
    QTimer m_progress;
    QTimer m_tidy;
    QList<Peer> m_peers;
    QHash<QString, QElapsedTimer> m_introduced;  // by address
    QVariantMap m_asking;

    mutable std::mutex m_mutex;  // for these
    std::condition_variable m_answered;
    QJsonObject m_self;  // what the others are told
    std::shared_ptr<Offer> m_offer;
    std::shared_ptr<Session> m_session;
    QList<std::shared_ptr<Visit>> m_visits;
    std::set<TlsSocket *> m_sockets;
};

}  // namespace symbolon
