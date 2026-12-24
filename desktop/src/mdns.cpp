#include "mdns.h"

#include "http.h"

#include <QNetworkDatagram>
#include <QRandomGenerator>

#include <algorithm>

namespace symbolon {

namespace {
const QHostAddress kGroup(QStringLiteral("224.0.0.251"));
constexpr int kForget = 35'000;  // ms without a sign until a device is gone
constexpr quint32 kShort = 120;  // s that a name and an address may be kept
constexpr quint32 kLong = 4500;

void put16(QByteArray &out, quint16 value)
{
    out.append(char(value >> 8));
    out.append(char(value));
}

void put32(QByteArray &out, quint32 value)
{
    put16(out, quint16(value >> 16));
    put16(out, quint16(value));
}

QByteArray nameBytes(const QByteArray &name)
{
    QByteArray out;
    for (const QByteArray &label : name.split('.')) {
        out.append(char(label.size()));
        out.append(label);
    }
    return out.append('\0');
}

void putRecord(QByteArray &out, const QByteArray &name, quint16 kind, bool only, quint32 seconds, const QByteArray &data)
{
    out.append(nameBytes(name));
    put16(out, kind);
    put16(out, only ? 0x8001 : 1);
    put32(out, seconds);
    put16(out, quint16(data.size()));
    out.append(data);
}
}  // namespace

// Reads a name, which may go on at another place of the packet. Labels are joined with dots, and none of ours has one inside.
struct Mdns::Name {
    QByteArray text;
    bool good = false;

    static Name read(const QByteArray &packet, qsizetype &at)
    {
        Name name;
        qsizetype here = at;
        bool jumped = false;
        for (int steps = 0; steps < 128 && here >= 0 && here < packet.size(); ++steps) {
            const quint8 length = quint8(packet[here]);
            if (length == 0) {
                if (!jumped)
                    at = here + 1;
                name.good = true;
                return name;
            }
            if ((length & 0xc0) == 0xc0) {
                if (here + 1 >= packet.size())
                    return name;
                if (!jumped)
                    at = here + 2;
                jumped = true;
                here = (length & 0x3f) << 8 | quint8(packet[here + 1]);
                continue;
            }
            if (length > 63 || here + 1 + length > packet.size() || name.text.size() > 255)
                return name;
            if (!name.text.isEmpty())
                name.text.append('.');
            name.text.append(packet.mid(here + 1, length));
            here += 1 + length;
        }
        return name;
    }
};

struct Mdns::Record {
    QByteArray name;
    quint16 kind = 0;
    quint32 seconds = 0;
    QByteArray target;  // of a pointer or a place
    quint16 port = 0;
    QHostAddress address;
    QByteArray data;
};

Mdns::Mdns(const QByteArray &type, quint16 port, bool onlyHere, QObject *parent)
    : QObject(parent), m_type(type + ".local"), m_talkPort(port), m_onlyHere(onlyHere), m_host("device-" + QByteArray::number(QRandomGenerator::global()->generate(), 16) + ".local")
{
    connect(&m_socket, &QUdpSocket::readyRead, this, &Mdns::listen);
    m_search.setInterval(10'000);
    connect(&m_search, &QTimer::timeout, this, &Mdns::ask);
    m_again.setInterval(30'000);
    connect(&m_again, &QTimer::timeout, this, [this] { announce(); });
    m_tidy.setInterval(5'000);
    connect(&m_tidy, &QTimer::timeout, this, &Mdns::tidy);
}

Mdns::~Mdns() { withdraw(); }

bool Mdns::open()
{
    if (m_socket.state() == QAbstractSocket::BoundState)
        return true;
    return m_socket.bind(QHostAddress::AnyIPv4, m_talkPort, QUdpSocket::ShareAddress | QUdpSocket::ReuseAddressHint);
}

void Mdns::closeIfIdle()
{
    if (m_name.isEmpty() && !m_search.isActive())
        m_socket.close();
}

void Mdns::say(const QByteArray &packet, const QNetworkInterface &network)
{
    m_socket.joinMulticastGroup(kGroup, network);  // fails if it has been done before
    m_socket.setMulticastInterface(network);
    QNetworkDatagram datagram(packet, kGroup, m_talkPort);
    datagram.setHopLimit(255);  // some believe nothing else, because it proves that it comes from here
    m_socket.writeDatagram(datagram);
}

// --- being found --------------------------------------------------------------------------------------------

bool Mdns::publish(const QByteArray &name, quint16 port, const QByteArray &entry)
{
    if (!m_name.isEmpty() && m_name != name)
        announce(true);
    if (!open())
        return false;
    m_name = name;
    m_port = port;
    m_entry = entry;
    announce();
    QTimer::singleShot(1000, this, [this] { announce(); });  // the first one may get lost
    m_again.start();
    return true;
}

void Mdns::withdraw()
{
    if (m_name.isEmpty())
        return;
    announce(true);
    m_name.clear();
    m_again.stop();
    closeIfIdle();
}

void Mdns::announce(bool goodbye)
{
    if (m_name.isEmpty())
        return;
    for (const QNetworkInterface &network : networksAround(m_onlyHere))
        say(answer(network, false, goodbye), network);
}

QByteArray Mdns::answer(const QNetworkInterface &network, bool asked, bool goodbye, quint16 id) const
{
    QList<QHostAddress> addresses;
    for (const QNetworkAddressEntry &entry : network.addressEntries()) {
        if (entry.ip().protocol() == QAbstractSocket::IPv4Protocol)
            addresses += entry.ip();
    }
    const QByteArray own = m_name + '.' + m_type;
    const quint16 more = quint16(2 + addresses.size());
    QByteArray out;
    put16(out, id);
    put16(out, 0x8400);  // an answer, from the one who knows
    put16(out, 0);
    put16(out, asked ? 1 : 1 + more);
    put16(out, 0);
    put16(out, asked ? more : 0);
    putRecord(out, m_type, Ptr, false, goodbye ? 0 : kLong, nameBytes(own));
    QByteArray place;
    put32(place, 0);  // no other one is better
    put16(place, m_port);
    putRecord(out, own, Srv, true, goodbye ? 0 : kShort, place + nameBytes(m_host));
    putRecord(out, own, Txt, true, goodbye ? 0 : kLong, char(m_entry.size()) + m_entry);
    for (const QHostAddress &address : std::as_const(addresses)) {
        QByteArray data;
        put32(data, address.toIPv4Address());
        putRecord(out, m_host, A, true, goodbye ? 0 : kShort, data);
    }
    return out;
}

// --- finding ------------------------------------------------------------------------------------------------

void Mdns::search(bool on)
{
    if (on == m_search.isActive())
        return;
    if (!on) {
        m_search.stop();
        m_tidy.stop();
        m_found.clear();
        closeIfIdle();
        emit changed();
        return;
    }
    if (!open())
        return;
    m_search.start();
    m_tidy.start();
    ask();
    QTimer::singleShot(1000, this, [this] {
        if (m_search.isActive())
            ask();
    });
}

void Mdns::ask()
{
    if (!open())
        return;
    QByteArray question(4, '\0');
    put16(question, 1);
    question.append(6, '\0');
    question.append(nameBytes(m_type));
    put16(question, Ptr);
    put16(question, 1);
    for (const QNetworkInterface &network : networksAround(m_onlyHere))
        say(question, network);
}

void Mdns::listen()
{
    while (m_socket.hasPendingDatagrams()) {
        const QNetworkDatagram datagram = m_socket.receiveDatagram(9000);
        const QHostAddress from(datagram.senderAddress().toIPv4Address());
        const QNetworkInterface network = QNetworkInterface::interfaceFromIndex(int(datagram.interfaceIndex()));
        if (datagram.data().size() >= 12 && nearby(from.toString()))
            heard(datagram.data(), from, quint16(datagram.senderPort()), network);
    }
}

void Mdns::heard(const QByteArray &packet, const QHostAddress &from, quint16 port, const QNetworkInterface &network)
{
    const auto word = [&packet](qsizetype at) { return quint16(at + 2 <= packet.size() ? quint8(packet[at]) << 8 | quint8(packet[at + 1]) : 0); };
    const bool answers = word(2) & 0x8000;
    const int questions = word(4);
    const int records = answers ? word(6) + word(8) + word(10) : 0;
    qsizetype at = 12;
    bool wanted = false;
    for (int i = 0; i < questions; ++i) {
        const Name name = Name::read(packet, at);
        if (!name.good || at + 4 > packet.size())
            return;
        const quint16 kind = word(at);
        at += 4;
        const QByteArray lower = name.text.toLower();
        wanted |= !m_name.isEmpty()
            && ((lower == m_type.toLower() && (kind == Ptr || kind == Any)) || (lower == (m_name + '.' + m_type).toLower() && (kind == Srv || kind == Txt || kind == Any))
                || (lower == m_host && (kind == A || kind == Any)));
    }
    if (wanted && !answers) {
        const QByteArray reply = answer(network, true, false, port == m_talkPort ? 0 : word(0));
        say(reply, network);
        if (port != m_talkPort)  // a simple program that only hears what is said to it alone
            m_socket.writeDatagram(reply, from, port);
    }
    QList<Record> list;
    for (int i = 0; i < records; ++i) {
        Record record;
        const Name name = Name::read(packet, at);
        if (!name.good || at + 10 > packet.size())
            break;
        record.name = name.text;
        record.kind = word(at);
        record.seconds = quint32(word(at + 4)) << 16 | word(at + 6);
        const qsizetype size = word(at + 8);
        at += 10;
        if (at + size > packet.size())
            break;
        qsizetype inside = at;
        if (record.kind == Ptr) {
            record.target = Name::read(packet, inside).text;
        } else if (record.kind == Srv && size > 6) {
            record.port = word(at + 4);
            inside = at + 6;
            record.target = Name::read(packet, inside).text;
        } else if (record.kind == A && size == 4) {
            record.address = QHostAddress(quint32(word(at)) << 16 | word(at + 2));
        } else if (record.kind == Txt) {
            record.data = packet.mid(at, size);
        }
        at += size;
        list += record;
    }
    if (!list.isEmpty() && m_search.isActive())
        learn(list, from);
}

void Mdns::learn(const QList<Record> &records, const QHostAddress &from)
{
    bool news = false;
    const QByteArray ending = '.' + m_type.toLower();
    const auto nameOf = [&ending](const QByteArray &full) { return full.toLower().endsWith(ending) ? full.chopped(ending.size()) : QByteArray(); };
    for (const Record &record : records) {
        const QByteArray name = record.kind == Ptr && record.name.toLower() == m_type.toLower() ? nameOf(record.target)
                              : record.kind == Srv || record.kind == Txt                        ? nameOf(record.name)
                                                                                                : QByteArray();
        if (name.isEmpty() || name == m_name)
            continue;
        if (record.seconds == 0) {
            news |= m_found.remove(name) > 0;
            continue;
        }
        if (!m_found.contains(name) && m_found.size() >= 64)
            continue;
        Service &service = m_found[name];
        const Service before = service;
        service.name = name;
        service.seen.start();
        if (record.kind == Srv) {
            service.port = record.port;
            // it may have several addresses. The one that has just spoken can be reached
            service.address = from;
            const bool same = std::ranges::any_of(records, [&](const Record &one) { return one.kind == A && one.address == from; });
            const auto other = std::ranges::find_if(records, [&](const Record &one) { return one.kind == A && one.name.toLower() == record.target.toLower() && nearby(one.address.toString()); });
            if (!same && other != records.end())
                service.address = other->address;
        } else if (record.kind == Txt) {
            service.entry = record.data;
        }
        news |= service.entry != before.entry || service.port != before.port || service.address != before.address;
    }
    if (news)
        emit changed();
    // whoever only says that there is something gets asked what
    for (const Service &service : std::as_const(m_found)) {
        if ((service.port != 0 && !service.entry.isEmpty()) || std::ranges::none_of(records, [&](const Record &one) { return one.kind == Ptr && nameOf(one.target) == service.name; }))
            continue;
        QByteArray question(4, '\0');
        put16(question, 2);
        question.append(6, '\0');
        for (const Kind kind : {Srv, Txt}) {
            question.append(nameBytes(service.name + '.' + m_type));
            put16(question, kind);
            put16(question, 1);
        }
        for (const QNetworkInterface &network : networksAround(m_onlyHere))
            say(question, network);
    }
}

void Mdns::tidy()
{
    if (m_found.removeIf([](const auto &one) { return one.value().seen.hasExpired(kForget); }) > 0)
        emit changed();
}

}  // namespace symbolon
