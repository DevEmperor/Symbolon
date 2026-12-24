// Finding a service in the network, and being found with one: multicast DNS (RFC 6762) and DNS-SD (RFC 6763), as far as one
// kind of service needs them. It gets along with Avahi and others that use the same port.
#pragma once

#include <QElapsedTimer>
#include <QHash>
#include <QHostAddress>
#include <QTimer>
#include <QUdpSocket>

namespace symbolon {

class Mdns : public QObject {
    Q_OBJECT
public:
    struct Service {
        QByteArray name;     // of this one
        QByteArray entry;    // what stands beside it: one text after the other, each with its length before
        QHostAddress address;
        quint16 port = 0;
        QElapsedTimer seen;
    };
    // `type` such as "_http._tcp". In tests nothing leaves this PC, and the port is another one.
    Mdns(const QByteArray &type, quint16 port, bool onlyHere, QObject *parent = nullptr);
    ~Mdns() override;

    // The others can find this PC, with a text such as "n=…". The same call again changes it. False if another program keeps the
    // port to itself.
    bool publish(const QByteArray &name, quint16 port, const QByteArray &entry);
    void withdraw();
    void search(bool on);
    bool searching() const { return m_search.isActive(); }
    void ask();
    const QHash<QByteArray, Service> &found() const { return m_found; }

signals:
    void changed();

private:
    enum Kind : quint16 { A = 1, Ptr = 12, Txt = 16, Srv = 33, Any = 255 };
    struct Name;
    struct Record;
    bool open();
    void closeIfIdle();
    void listen();
    void heard(const QByteArray &packet, const QHostAddress &from, quint16 port, const QNetworkInterface &network);
    void learn(const QList<Record> &records, const QHostAddress &from);
    void announce(bool goodbye = false);
    QByteArray answer(const QNetworkInterface &network, bool asked, bool goodbye, quint16 id = 0) const;
    void say(const QByteArray &packet, const QNetworkInterface &network);
    void tidy();

    const QByteArray m_type;  // with ".local"
    const quint16 m_talkPort;
    const bool m_onlyHere;
    QByteArray m_host;        // a name for this PC that says nothing about it
    QUdpSocket m_socket;
    QTimer m_search;
    QTimer m_again;           // some phones only see what is said while they look
    QTimer m_tidy;
    QByteArray m_name;        // of the own service, empty without one
    quint16 m_port = 0;
    QByteArray m_entry;
    QHash<QByteArray, Service> m_found;
};

}  // namespace symbolon
