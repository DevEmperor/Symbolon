// Files and a text for any device in the same network, without Symbolon on it: a page in its browser, behind an address
// that nobody can guess and that a QR code shows. Whoever is allowed to can also send files back.
//
// The page is only there for a few minutes. It is not encrypted, because no browser would accept a certificate of a PC at
// home without a warning; that is said where it is switched on.
#pragma once

#include "transfers.h"

#include <QDeadlineTimer>
#include <QHash>

namespace symbolon {

class PlainSocket;

class WebShare : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool on READ on NOTIFY changed)
    // key, name, detail, icon, picture (a file, for the small picture)
    Q_PROPERTY(QVariantList items READ items NOTIFY changed)
    Q_PROPERTY(QString text READ text WRITE setText NOTIFY changed)
    Q_PROPERTY(bool receive READ receive WRITE setReceive NOTIFY changed)
    Q_PROPERTY(QString link READ link NOTIFY changed)
    Q_PROPERTY(QString shortLink READ shortLink NOTIFY changed)
    Q_PROPERTY(int addressCount READ addressCount NOTIFY changed)
    Q_PROPERTY(int left READ left NOTIFY tick)  // seconds
    // What has happened, the latest first: key, name, detail, state (running, done, failed), progress, incoming
    Q_PROPERTY(QVariantList visits READ visits NOTIFY visitsChanged)

public:
    struct Around {
        std::function<QStringList()> addresses;  // of this PC
        std::function<QString()> name;
        std::function<QString()> folder;         // for what is sent to this PC
        uint16_t port = 0;
    };
    WebShare(const Services &services, Around around, QObject *parent = nullptr);

    bool on() const { return m_on; }
    QVariantList items() const;
    QString text() const { return m_text; }
    Q_INVOKABLE void setText(const QString &text);
    bool receive() const { return m_receive; }
    Q_INVOKABLE void setReceive(bool on);
    QString link() const;
    QString shortLink() const { return link().section(QStringLiteral("//"), 1).section(u'/', 0, 0); }
    int addressCount() const;
    int left() const;
    QVariantList visits() const;

    Q_INVOKABLE void add(const QList<QUrl> &urls);
    Q_INVOKABLE void chooseFiles();
    Q_INVOKABLE void chooseFolder();
    Q_INVOKABLE void remove(int item);
    Q_INVOKABLE void clear();
    Q_INVOKABLE void start();
    Q_INVOKABLE void stop();
    Q_INVOKABLE void more();       // time
    Q_INVOKABLE void nextAddress();
    Q_INVOKABLE void copyLink();
    Q_INVOKABLE void open(const QString &visit);
    Q_INVOKABLE void showInFolder(const QString &visit);

    // In the thread of the connection
    void serve(PlainSocket &socket, const QString &address);

signals:
    void changed();
    void tick();
    void visitsChanged();

private:
    struct Item {
        int id = 0;
        QString path;
        QString name;
        bool folder = false;
        qint64 size = 0;
        int files = 1;
    };
    // One download or upload
    struct Visit {
        int id = 0;
        bool incoming = false;
        QString name;
        QString who;
        qint64 total = 0;
        std::atomic<qint64> done = 0;
        std::atomic<int> state = 0;  // 0 running, 1 done, 2 failed
        std::atomic<int> running = 0;  // connections: a video player opens several
        QString path;                // set before the state
    };
    // What a connection needs to know; never changed, only replaced
    struct Shelf {
        QByteArray secret;
        QList<Item> items;
        QString text;
        bool receive = false;
        int version = 0;
        QString name;
        QString folder;
    };
    struct Request {
        QByteArray verb;
        QString path;
        QString query;
        QHash<QByteArray, QByteArray> headers;
        QByteArray rest;  // what has already come of the body
        QString who;
        QByteArray secret;
    };

    static std::optional<Request> readRequest(PlainSocket &socket);
    static void answer(PlainSocket &socket, const Request &request, int status, const QByteArray &type, const QByteArray &body, const QByteArray &more = {});
    void download(PlainSocket &socket, const Request &request, const Item &item);
    void downloadZip(PlainSocket &socket, const Request &request, const QList<Item> &items, const QString &name);
    void upload(PlainSocket &socket, const Request &request, const Shelf &shelf);
    QByteArray page(const Shelf &shelf) const;
    static QByteArray smallPicture(const Item &item);

    bool going(const QByteArray &secret) const;
    std::shared_ptr<Visit> begin(const Request &request, const QString &name, qint64 total, bool incoming);
    void end(const std::shared_ptr<Visit> &visit, bool good);
    void arrived(const std::shared_ptr<Visit> &visit);
    std::shared_ptr<Visit> find(const QString &visit) const;
    bool busy() const;
    void publish();  // the shelf, after something has changed
    void look();

    const Services &m_services;
    const Around m_around;
    bool m_on = false;
    QList<Item> m_items;
    QString m_text;
    bool m_receive = false;
    QByteArray m_secret;
    int m_version = 0;
    int m_lastId = 0;
    QString m_address;  // the one that is shown, empty for the first
    QDeadlineTimer m_until{0};
    QTimer m_second;
    QTimer m_progress;

    mutable std::mutex m_mutex;  // for these
    std::shared_ptr<const Shelf> m_shelf;
    QList<std::shared_ptr<Visit>> m_visits;  // the latest first
};

}  // namespace symbolon
