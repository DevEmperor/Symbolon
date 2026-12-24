// Files, texts and links to and from phones with Quick Share, which every newer Android phone has from the beginning. What
// goes over the line is in quickline.h.
//
// Sending needs no switch. While it is on, this PC tells its name to the network, and whoever sends something has to be let
// in every time. The connections are encrypted, and both sides show the same PIN if nobody sits in between.
#pragma once

#include "crypto.h"
#include "exchange.h"
#include "mdns.h"

namespace symbolon {

class Beacon;
class QuickLine;

class QuickShare : public Exchange {
    Q_OBJECT
    // For a phone that does not appear by itself: it gets what was chosen as soon as it has scanned this. Empty if it is not wanted
    Q_PROPERTY(QString code READ code NOTIFY codeChanged)

public:
    QuickShare(const Services &services, Around around, quint16 searchPort, QObject *parent = nullptr);
    ~QuickShare() override;

    void setOn(bool on) override;
    QVariantList devices() const override;
    void watch(bool on) override;
    void refresh() override;
    // There is something to share, so the phones close by may show themselves.
    Q_INVOKABLE void call(bool on);
    QString code() const { return m_code; }
    Q_INVOKABLE void showCode(const QList<QUrl> &urls, const QString &text);
    Q_INVOKABLE void hideCode();

    // What a device says about itself in the network
    struct About {
        QString name;     // empty if it hides
        int type = 0;     // 1 phone, 2 tablet, 3 laptop
        QByteArray code;  // stands for a QR code that it has scanned
        bool good = false;
    };
    static About readAbout(QByteArrayView data);

signals:
    void codeChanged();

private:
    // One file or text of somebody who sends
    struct Thing {
        enum Kind { File, Text, Link, Password } kind = File;
        QString name;
        qint64 size = 0;
        qint64 done = 0;
        bool here = false;
    };
    struct Wish {
        std::shared_ptr<Offer> offer;
        QHash<qint64, Thing> things;
    };
    struct Peer {
        QHostAddress address;
        quint16 port = 0;
    };
    // How this PC introduces itself
    struct Greeting {
        QByteArray endpoint;
        QByteArray about;
        QString name;
        std::optional<KeyPair> key;  // of the code that the other one has scanned
    };

    // A phone that has scanned the code. It shows that it has done so with a signature
    struct Scanned {
        QString name;
        KeyPair key;
    };

    void start();
    void stop();
    void publish();
    QByteArray about() const;
    void look();
    static QByteArray textOf(const Mdns::Service &service);
    // --- in the thread of a connection
    void serve(int line, const QString &address) override;
    std::optional<Wish> hear(QuickLine &line, const QString &address);
    std::shared_ptr<Visit> ask(QuickLine &line, const Wish &wish);  // nothing if it may not come in
    QString take(QuickLine &line, Wish &wish, Visit &visit);        // what went wrong, or nothing
    void show(const QString &who, const Thing &thing, const QString &text);
    void deliver(const std::shared_ptr<Visit> &visit, const Peer &peer, const Greeting &greeting, const QList<Item> &items, const QString &text);
    QString talk(QuickLine &line, Visit &visit, const Greeting &greeting, const QList<Item> &items, const QString &text);

    QString nameOf(const QString &device) const override;
    void begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text) override;

    QByteArray m_endpoint;   // four letters that stand for this PC until it is started again
    QByteArray m_random;
    Mdns m_mdns;
    std::unique_ptr<Beacon> m_beacon;
    bool m_calling = false;
    QTimer m_quiet;          // the phones have been called long enough
    QTimer m_brief;          // looks for them without the page, but not for long
    std::set<int> m_guests;  // lines of those who send, with m_mutex

    QString m_code;
    std::optional<KeyPair> m_codeKey;  // whoever scans the code gets to know the other half
    Bytes m_codeToken;
    Bytes m_codeName;
    QList<QUrl> m_codeUrls;
    QString m_codeText;
    std::optional<Scanned> m_scanned;  // for the next begin()
};

}  // namespace symbolon
