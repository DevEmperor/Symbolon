#include "localsend.h"

#include "crypto.h"
#include "notifier.h"
#include "settings.h"

#include <QClipboard>
#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QGuiApplication>
#include <QJsonArray>
#include <QJsonDocument>
#include <QMimeDatabase>
#include <QNetworkDatagram>
#include <QNetworkInterface>
#include <QPointer>
#include <QStorageInfo>
#include <QUrlQuery>

#include <algorithm>

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

namespace symbolon {

namespace {
const QHostAddress kGroup(QStringLiteral("224.0.0.167"));
const QByteArray kApi = "/api/localsend/v2/";
constexpr int kMostFiles = 5000;
constexpr qint64 kBodyLimit = 8 * 1024 * 1024;
constexpr qint64 kPiece = 256 * 1024;
constexpr size_t kMostConnections = 12;
constexpr auto kThink = std::chrono::seconds(60);  // to answer the question
constexpr int kQuiet = 30'000;                     // ms without a file until a transfer counts as given up
constexpr int kForget = 35'000;                    // ms without a sign until a device is gone

enum State { Running, Done, Failed };

bool same(const QByteArray &a, const QByteArray &b)
{
    return equalConstantTime(View(reinterpret_cast<const uint8_t *>(a.constData()), size_t(a.size())), View(reinterpret_cast<const uint8_t *>(b.constData()), size_t(b.size())));
}

QByteArray randomText()
{
    const auto bytes = randomArray<18>();
    return QByteArray(reinterpret_cast<const char *>(bytes.data()), bytes.size()).toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals);
}

// What somebody else says about themselves, for one line
QString line(const QJsonValue &value, int most)
{
    QString text = value.toString().simplified();
    text.removeIf([](QChar c) { return c.category() == QChar::Other_Control || c.category() == QChar::Other_Format; });
    return text.size() > most ? text.left(most - 1) + u'…' : text;
}

// Below the folder, never hidden, and no path of another system
QString safeName(const QString &name)
{
    QStringList parts;
    for (QString part : harmless(QString(name).replace(u'\\', u'/')).split(u'/')) {
        while (part.startsWith(u'.'))
            part.remove(0, 1);
        parts += part.trimmed().isEmpty() ? QStringLiteral("file") : part;
    }
    return parts.join(u'/');
}

QByteArray typeOf(const QString &name) { return QMimeDatabase().mimeTypeForFile(name, QMimeDatabase::MatchExtension).name().toLatin1(); }

void reply(TlsSocket &socket, int status, const QJsonObject &body = {})
{
    const QByteArray text = body.isEmpty() ? QByteArray() : QJsonDocument(body).toJson(QJsonDocument::Compact);
    if (socket.write("HTTP/1.1 " + httpStatus(status) + "\r\nContent-Type: application/json\r\nContent-Length: " + QByteArray::number(text.size()) + "\r\nConnection: close\r\n\r\n" + text))
        socket.finish();
}

// The app shows this sentence on the other side.
void refuse(TlsSocket &socket, int status, const QString &why) { reply(socket, status, {{QStringLiteral("message"), why}}); }

QString askingNote() { return QStringLiteral("localsend-ask"); }
}  // namespace

LocalSend::LocalSend(const Services &services, Around around, QObject *parent) : QObject(parent), m_services(services), m_around(std::move(around))
{
    m_threads.setMaxThreadCount(16);
    connect(&m_radio, &QUdpSocket::readyRead, this, &LocalSend::listen);
    m_search.setInterval(10'000);
    connect(&m_search, &QTimer::timeout, this, &LocalSend::refresh);
    m_progress.setInterval(200);
    connect(&m_progress, &QTimer::timeout, this, [this] {
        const std::scoped_lock lock(m_mutex);
        if (std::ranges::none_of(m_visits, [](const auto &visit) { return visit->state == Running; }))
            m_progress.stop();
        QMetaObject::invokeMethod(this, &LocalSend::visitsChanged, Qt::QueuedConnection);
    });
    m_tidy.setInterval(5'000);
    connect(&m_tidy, &QTimer::timeout, this, &LocalSend::tidy);
    if (m_services.settings->on("localSend"))
        start();
}

LocalSend::~LocalSend() { stop(); }

void LocalSend::setOn(bool on)
{
    m_services.settings->set(QStringLiteral("localSend"), on);
    if (on == this->on())
        return;
    if (!on)
        stop();
    else
        start();
    emit changed();
}

bool LocalSend::start()
{
    m_problem.clear();
    const QString kept = m_services.secret(QStringLiteral("localsend"));
    if (!m_identity.valid() || m_identity.text() != kept.toLatin1())
        m_identity = TlsIdentity(kept.toLatin1());
    if (m_identity.text() != kept.toLatin1())
        m_services.keepSecret(QStringLiteral("localsend"), QString::fromLatin1(m_identity.text()));

    // LocalSend itself may run here as well. The others are told the port, so the next one is just as good
    int listener = -1;
    for (quint16 port = m_around.port; m_identity.valid() && listener < 0 && port < m_around.port + 4; ++port) {
        listener = ::socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
        const int yes = 1;
        setsockopt(listener, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof yes);
        sockaddr_in address{};
        address.sin_family = AF_INET;
        address.sin_port = htons(port);
        address.sin_addr.s_addr = htonl(m_around.onlyHere ? INADDR_LOOPBACK : INADDR_ANY);
        if (::bind(listener, reinterpret_cast<sockaddr *>(&address), sizeof address) != 0 || ::listen(listener, 16) != 0) {
            ::close(listener);
            listener = -1;
        }
        m_port = port;
    }
    if (listener < 0) {
        m_problem = tr("LocalSend cannot start, because other programs use its ports");
        return false;
    }
    if (!m_radio.bind(QHostAddress::AnyIPv4, m_around.port, QUdpSocket::ShareAddress | QUdpSocket::ReuseAddressHint))
        m_problem = tr("Another program keeps this PC from finding devices");
    m_listener = listener;
    m_running = true;
    m_acceptor = std::thread([this, listener] { accept(listener); });
    m_tidy.start();
    announce(true);
    return true;
}

void LocalSend::stop()
{
    if (!m_running.exchange(false))
        return;
    m_search.stop();
    m_tidy.stop();
    m_radio.close();
    ::shutdown(m_listener, SHUT_RDWR);
    {
        const std::scoped_lock lock(m_mutex);
        for (TlsSocket *socket : m_sockets)
            socket->shutdown();
        m_answered.notify_all();
    }
    m_acceptor.join();
    m_threads.waitForDone();
    ::close(m_listener);
    m_listener = -1;
    std::shared_ptr<Session> session;
    {
        const std::scoped_lock lock(m_mutex);
        session = std::exchange(m_session, nullptr);
    }
    if (session && session->visit)
        end(session->visit, tr("LocalSend was switched off"));
    m_peers.clear();
    m_introduced.clear();
    m_services.notifier->close(askingNote());
    m_asking.clear();
    emit askingChanged();
    emit devicesChanged();
}

// --- finding each other -------------------------------------------------------------------------------------

QList<QNetworkInterface> LocalSend::networks() const
{
    QList<QNetworkInterface> found;
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        const auto flags = interface.flags();
        const bool here = flags.testFlag(QNetworkInterface::IsLoopBack);
        if (!flags.testFlag(QNetworkInterface::IsUp) || here != m_around.onlyHere || (!here && !flags.testFlag(QNetworkInterface::CanMulticast)))
            continue;
        if (std::ranges::any_of(interface.addressEntries(), [](const QNetworkAddressEntry &entry) { return entry.ip().protocol() == QAbstractSocket::IPv4Protocol; }))
            found += interface;
    }
    return found;
}

void LocalSend::announce(bool question)
{
    QJsonObject body{{QStringLiteral("alias"), m_around.name()},
                     {QStringLiteral("version"), QStringLiteral("2.1")},
#if defined(Q_OS_WIN)
                     {QStringLiteral("deviceModel"), QStringLiteral("Windows")},
#elif defined(Q_OS_MACOS)
                     {QStringLiteral("deviceModel"), QStringLiteral("macOS")},
#else
                     {QStringLiteral("deviceModel"), QStringLiteral("Linux")},
#endif
                     {QStringLiteral("deviceType"), QStringLiteral("desktop")},
                     {QStringLiteral("fingerprint"), m_identity.fingerprint()},
                     {QStringLiteral("port"), m_port},
                     {QStringLiteral("protocol"), QStringLiteral("https")},
                     {QStringLiteral("download"), false}};
    {
        const std::scoped_lock lock(m_mutex);
        m_self = body;
    }
    body[QStringLiteral("announce")] = question;
    const QByteArray text = QJsonDocument(body).toJson(QJsonDocument::Compact);
    for (const QNetworkInterface &network : networks()) {
        m_radio.joinMulticastGroup(kGroup, network);  // fails if it has been done before
        m_radio.setMulticastInterface(network);
        m_radio.writeDatagram(text, kGroup, m_around.port);
    }
}

QJsonObject LocalSend::describe() const
{
    const std::scoped_lock lock(m_mutex);
    return m_self;
}

void LocalSend::refresh()
{
    if (on())
        announce(true);
}

void LocalSend::watch(bool on)
{
    if (!on)
        return m_search.stop();
    if (!this->on())
        return;
    refresh();
    m_search.start();
}

void LocalSend::listen()
{
    while (m_radio.hasPendingDatagrams()) {
        const QNetworkDatagram datagram = m_radio.receiveDatagram(16 * 1024);
        const QJsonObject body = QJsonDocument::fromJson(datagram.data()).object();
        const QHostAddress from(datagram.senderAddress().toIPv4Address());
        if (body.isEmpty() || !nearby(from.toString()))
            continue;
        heard(body, from);
        if (!body[QStringLiteral("announce")].toBool() || body[QStringLiteral("fingerprint")].toString() == m_identity.fingerprint())
            continue;
        const auto peer = std::ranges::find(m_peers, body[QStringLiteral("fingerprint")].toString().toLower(), &Peer::id);
        QElapsedTimer &last = m_introduced[from.toString()];
        if (peer == m_peers.end() || (last.isValid() && !last.hasExpired(1000)))
            continue;
        last.start();
        introduce(*peer);
    }
}

// Whoever asks who is there gets an answer, straight to its address, or to everybody if that does not work.
void LocalSend::introduce(const Peer &peer)
{
    if (!peer.encrypted)
        return announce(false);
    m_threads.start([this, peer] {
        QByteArray body;
        const auto head = ask({}, peer, kApi + "register", QJsonDocument(describe()).toJson(QJsonDocument::Compact), body);
        QMetaObject::invokeMethod(this, [this, peer, good = head && head->status == 200, body] {
            if (!m_running)
                return;
            if (!good)
                return announce(false);
            // the answer says who it is, but not where
            QJsonObject answer = QJsonDocument::fromJson(body).object();
            answer[QStringLiteral("port")] = peer.port;
            answer[QStringLiteral("protocol")] = QStringLiteral("https");
            heard(answer, peer.address);
        });
    });
}

void LocalSend::heard(const QJsonObject &body, const QHostAddress &from)
{
    Peer peer;
    peer.id = body[QStringLiteral("fingerprint")].toString().toLower().left(128);
    peer.name = line(body[QStringLiteral("alias")], 60);
    peer.model = line(body[QStringLiteral("deviceModel")], 40);
    peer.type = body[QStringLiteral("deviceType")].toString();
    peer.address = from;
    const int port = body[QStringLiteral("port")].toInt();
    peer.port = static_cast<quint16>(port);
    peer.encrypted = body[QStringLiteral("protocol")].toString() != QLatin1String("http");
    if (peer.id.isEmpty() || peer.id == m_identity.fingerprint() || port < 1 || port > 65535)
        return;
    if (peer.name.isEmpty())
        peer.name = tr("Another device");
    peer.seen.start();
    const auto known = std::ranges::find(m_peers, peer.id, &Peer::id);
    if (known != m_peers.end())
        *known = peer;
    else if (m_peers.size() < 64)
        m_peers += peer;
    emit devicesChanged();
}

QVariantList LocalSend::devices() const
{
    QVariantList list;
    for (const Peer &peer : m_peers) {
        const bool small = peer.type == QLatin1String("mobile");
        list.append(QVariantMap{{QStringLiteral("key"), peer.id},
                                {QStringLiteral("name"), peer.name},
                                {QStringLiteral("detail"), !peer.encrypted ? tr("Encryption is switched off there. Switch it on in LocalSend to send something") : peer.model},
                                {QStringLiteral("icon"), small ? QStringLiteral("phone") : QStringLiteral("monitor")},
                                {QStringLiteral("small"), small},
                                {QStringLiteral("usable"), peer.encrypted}});
    }
    return list;
}

void LocalSend::tidy()
{
    if (m_search.isActive() && m_peers.removeIf([](const Peer &peer) { return peer.seen.hasExpired(kForget); }) > 0)
        emit devicesChanged();
    m_introduced.removeIf([](const auto &entry) { return entry.value().hasExpired(60'000); });
    std::shared_ptr<Session> session;
    {
        const std::scoped_lock lock(m_mutex);
        if (m_session && m_session->visit && m_session->coming == 0 && m_session->quiet.hasExpired(kQuiet))
            session = std::exchange(m_session, nullptr);
    }
    if (session)
        end(session->visit, tr("%1 has stopped sending").arg(session->visit->who));
}

// --- somebody sends something -------------------------------------------------------------------------------

void LocalSend::accept(int listener)
{
    while (m_running) {
        sockaddr_in from{};
        socklen_t size = sizeof from;
        const int fd = ::accept4(listener, reinterpret_cast<sockaddr *>(&from), &size, SOCK_CLOEXEC);
        if (fd < 0) {
            if (m_running)
                std::this_thread::sleep_for(std::chrono::milliseconds(50));
            continue;
        }
        const QString address = QHostAddress(ntohl(from.sin_addr.s_addr)).toString();
        bool full;
        {
            const std::scoped_lock lock(m_mutex);
            full = m_sockets.size() >= kMostConnections;
        }
        if (full || !nearby(address)) {
            ::close(fd);
            continue;
        }
        auto socket = std::make_shared<TlsSocket>(fd, m_identity, true);
        {
            const std::scoped_lock lock(m_mutex);
            m_sockets.insert(socket.get());
        }
        m_threads.start([this, socket, address] {
            if (m_running)
                serve(*socket, address);
            const std::scoped_lock lock(m_mutex);
            m_sockets.erase(socket.get());
        });
    }
}

void LocalSend::serve(TlsSocket &socket, const QString &address)
{
    socket.setTimeout(15);
    if (!socket.handshake())
        return;
    const HttpSource source = [&socket](char *out, qint64 most) { return socket.read(out, most); };
    const auto head = readHttpHead(source);
    if (!head || !head->path.startsWith(QLatin1String(kApi)))
        return head ? reply(socket, 404) : void();
    const QString what = head->path.mid(kApi.size());
    if (what == QLatin1String("info") && head->verb == "GET")
        return reply(socket, 200, describe());
    if (head->verb != "POST")
        return reply(socket, 404);
    if (what == QLatin1String("register")) {
        const auto body = readHttpBody(*head, source, 64 * 1024);
        const QJsonObject who = QJsonDocument::fromJson(body.value_or(QByteArray())).object();
        if (who.isEmpty())
            return reply(socket, 400);
        QMetaObject::invokeMethod(this, [this, who, address] {
            if (m_running)
                heard(who, QHostAddress(address));
        });
        return reply(socket, 200, describe());
    }
    if (what == QLatin1String("prepare-upload"))
        return prepare(socket, *head, address);
    if (what == QLatin1String("upload"))
        return take(socket, *head, address);
    if (what == QLatin1String("cancel")) {
        takeCancel(*head, address);
        return reply(socket, 200);
    }
    reply(socket, 404);
}

void LocalSend::prepare(TlsSocket &socket, const HttpHead &head, const QString &address)
{
    const auto text = readHttpBody(head, [&socket](char *out, qint64 most) { return socket.read(out, most); }, kBodyLimit);
    const QJsonObject body = QJsonDocument::fromJson(text.value_or(QByteArray())).object();
    const QJsonObject files = body[QStringLiteral("files")].toObject();
    if (files.isEmpty() || files.size() > kMostFiles)
        return reply(socket, 400);
    const auto offer = std::make_shared<Offer>();
    offer->address = address;
    offer->who = line(body[QStringLiteral("info")][QStringLiteral("alias")], 60);
    if (offer->who.isEmpty())
        offer->who = tr("Another device");
    for (auto file = files.begin(); file != files.end(); ++file) {
        const QJsonObject entry = file.value().toObject();
        Wanted wanted;
        wanted.name = safeName(entry[QStringLiteral("fileName")].toString());
        wanted.size = entry[QStringLiteral("size")].toInteger(-1);
        wanted.hash = QByteArray::fromHex(entry[QStringLiteral("sha256")].toString().toLatin1());
        wanted.time = QDateTime::fromString(entry[QStringLiteral("metadata")][QStringLiteral("modified")].toString(), Qt::ISODateWithMs).toMSecsSinceEpoch();
        if (wanted.size < 0 || wanted.size > (1LL << 50) || file.key().size() > 200)
            return reply(socket, 400);
        offer->total += wanted.size;
        offer->names += wanted.name;
        offer->files.insert(file.key(), wanted);
        // a text comes as a file whose beginning is all of it
        if (files.size() == 1 && entry[QStringLiteral("fileType")].toString().startsWith(QLatin1String("text")) && !entry[QStringLiteral("preview")].toString().isEmpty()) {
            offer->isText = true;
            offer->text = entry[QStringLiteral("preview")].toString();
        }
    }
    offer->names.sort(Qt::CaseInsensitive);
    bool busy;
    {
        const std::scoped_lock lock(m_mutex);
        busy = m_offer || m_session || !m_running;
        if (!busy)
            m_offer = offer;
    }
    if (busy)
        return refuse(socket, 409, tr("This PC is busy with another transfer"));
    QMetaObject::invokeMethod(this, &LocalSend::question);

    auto result = Offer::None;
    {
        std::unique_lock lock(m_mutex);
        const auto until = std::chrono::steady_clock::now() + kThink;
        while (offer->answer == Offer::None && m_running && std::chrono::steady_clock::now() < until && !socket.gone())
            m_answered.wait_for(lock, std::chrono::milliseconds(250));
        result = offer->answer != Offer::None ? offer->answer : socket.gone() || !m_running ? Offer::Gone : Offer::No;
        m_offer.reset();
        if (result == Offer::Yes && !offer->isText) {
            m_session = std::make_shared<Session>();
            m_session->id = randomText();
            m_session->address = address;
            m_session->folder = offer->folder;
            m_session->files = offer->files;
            for (Wanted &file : m_session->files)
                file.token = randomText();
            m_session->quiet.start();
        }
    }
    QMetaObject::invokeMethod(this, &LocalSend::question);  // it is over
    if (result == Offer::Gone)
        return;
    if (result == Offer::No)
        return refuse(socket, 403, tr("Declined"));
    if (offer->isText)
        return reply(socket, 204);

    const auto giveUp = [&](const QString &why) {
        {
            const std::scoped_lock lock(m_mutex);
            m_session.reset();
        }
        QMetaObject::invokeMethod(this, [this, why] { m_services.warn(tr("That did not work"), why); });
        refuse(socket, 500, why);
    };
    if (!QDir().mkpath(offer->folder) || !QFileInfo(offer->folder).isWritable())
        return giveUp(tr("The folder %1 cannot be written").arg(offer->folder));
    if (QStorageInfo(offer->folder).bytesAvailable() < offer->total + 64 * 1024 * 1024)
        return giveUp(tr("There is not enough space on the PC"));
    QJsonObject answer;
    {
        const std::scoped_lock lock(m_mutex);
        if (!m_session)
            return;
        m_session->visit = add(offer->who, offer->names.size() == 1 ? offer->names.first() : tr("%n files", nullptr, static_cast<int>(offer->names.size())), true);
        m_session->visit->total = offer->total;
        QJsonObject tokens;
        for (auto file = m_session->files.cbegin(); file != m_session->files.cend(); ++file)
            tokens.insert(file.key(), QString::fromLatin1(file->token));
        answer = {{QStringLiteral("sessionId"), QString::fromLatin1(m_session->id)}, {QStringLiteral("files"), tokens}};
    }
    QMetaObject::invokeMethod(this, [this] {
        m_progress.start();
        emit visitsChanged();
    });
    reply(socket, 200, answer);
}

void LocalSend::take(TlsSocket &socket, const HttpHead &head, const QString &address)
{
    const QUrlQuery query(head.query);
    const auto value = [&query](const char *name) { return query.queryItemValue(QLatin1String(name), QUrl::FullyDecoded); };
    const QString id = value("fileId");
    if (id.isEmpty() || value("sessionId").isEmpty() || value("token").isEmpty())
        return reply(socket, 400);
    std::shared_ptr<Session> session;
    Wanted wanted;
    QString path;
    QString top;
    QFile file;
    {
        const std::scoped_lock lock(m_mutex);
        const auto entry = m_session && m_session->visit ? m_session->files.find(id) : QHash<QString, Wanted>::iterator();
        if (!m_session || !m_session->visit || entry == m_session->files.end() || m_session->address != address || !same(value("sessionId").toLatin1(), m_session->id)
            || !same(value("token").toLatin1(), entry->token) || entry->state != Wanted::Open) {
            // answered below
        } else {
            session = m_session;
            wanted = *entry;
            // two at the same time do not take the same name
            QString name = wanted.name;
            if (const qsizetype slash = name.indexOf(u'/'); slash > 0) {
                top = name.left(slash);
                if (!session->folders.contains(top))
                    session->folders[top] = freeName(session->folder, top);
                name = session->folders[top] + name.mid(slash);
                QDir().mkpath(QFileInfo(session->folder + u'/' + name).path());
            }
            name = freeName(session->folder, name);
            top = session->folder + u'/' + name.section(u'/', 0, 0);
            path = session->folder + u'/' + name;
            file.setFileName(path + QStringLiteral(".part"));
            if (file.open(QIODevice::WriteOnly | QIODevice::NewOnly)) {
                entry->state = Wanted::Coming;
                ++session->coming;
                session->visit->sockets.insert(&socket);
            }
        }
    }
    if (!session)
        return reply(socket, 403);
    if (!file.isOpen())
        return refuse(socket, 500, tr("The PC cannot save it"));
    if (head.headers.value("expect").toLower() == "100-continue")
        socket.write("HTTP/1.1 100 Continue\r\n\r\n");
    socket.setTimeout(60);
    Visit &visit = *session->visit;
    QCryptographicHash hash(QCryptographicHash::Sha256);
    qint64 size = 0;
    bool written = true;
    const bool whole = readHttpBody(head, [&socket](char *out, qint64 most) { return socket.read(out, most); }, wanted.size, [&](QByteArrayView piece) {
        written = file.write(piece.data(), piece.size()) == piece.size();
        size += piece.size();
        visit.done += piece.size();
        if (!wanted.hash.isEmpty())
            hash.addData(piece);
        return written && !visit.cancelled;
    });
    bool good = whole && size == wanted.size && file.flush();
    const bool intact = wanted.hash.isEmpty() || hash.result() == wanted.hash;
    if (good && wanted.time > 0)
        file.setFileTime(QDateTime::fromMSecsSinceEpoch(wanted.time), QFileDevice::FileModificationTime);
    file.close();
    good = good && intact && file.rename(path);
    if (!good) {
        file.remove();
        visit.done -= size;
    }
    bool over = false;
    {
        const std::scoped_lock lock(m_mutex);
        visit.sockets.erase(&socket);
        --session->coming;
        session->quiet.start();
        session->files[id].state = good ? Wanted::Here : Wanted::Open;  // it may be tried once more
        if (good && !visit.paths.contains(top))
            visit.paths += top;
        over = m_session == session && std::ranges::all_of(session->files, [](const Wanted &one) { return one.state == Wanted::Here; });
        if (over)
            m_session.reset();
    }
    if (good)
        reply(socket, 200);
    else if (!written)
        refuse(socket, 500, tr("There is not enough space on the PC"));
    else if (!intact)
        reply(socket, 422);
    else
        reply(socket, 400);
    if (over)
        end(session->visit);
}

void LocalSend::takeCancel(const HttpHead &head, const QString &address)
{
    const QByteArray id = QUrlQuery(head.query).queryItemValue(QStringLiteral("sessionId"), QUrl::FullyDecoded).toLatin1();
    std::shared_ptr<Session> session;
    {
        const std::scoped_lock lock(m_mutex);
        if (m_offer && m_offer->address == address && m_offer->answer == Offer::None) {
            m_offer->answer = Offer::Gone;
            m_answered.notify_all();
        }
        if (m_session && m_session->visit && m_session->address == address && same(id, m_session->id)) {
            session = std::exchange(m_session, nullptr);
            session->visit->cancelled = true;
            for (TlsSocket *socket : session->visit->sockets)
                socket->shutdown();
        }
    }
    if (session)
        end(session->visit, tr("%1 has cancelled").arg(session->visit->who));
}

// Shows what somebody asks, or takes it away again.
void LocalSend::question()
{
    std::shared_ptr<Offer> offer;
    {
        const std::scoped_lock lock(m_mutex);
        offer = m_offer && m_offer->answer == Offer::None ? m_offer : nullptr;
    }
    m_asking.clear();
    if (!offer) {
        m_services.notifier->close(askingNote());
        return emit askingChanged();
    }
    const int count = static_cast<int>(offer->names.size());
    const QString title = offer->isText ? tr("%1 sends a text").arg(offer->who)
                        : count == 1    ? tr("%1 wants to send a file").arg(offer->who)
                                        : tr("%1 wants to send %n files", nullptr, count).arg(offer->who);
    QString detail = offer->text.size() > 400 ? offer->text.left(399) + u'…' : offer->text;
    if (!offer->isText) {
        detail = offer->names.mid(0, 3).join(QStringLiteral(", "));
        if (count > 3)
            detail = tr("%1 and %n more", nullptr, count - 3).arg(detail);
        detail += QStringLiteral(", ") + sizeText(offer->total);
    }
    m_asking = {{QStringLiteral("title"), title}, {QStringLiteral("detail"), detail}, {QStringLiteral("text"), offer->isText}};
    emit askingChanged();
    const auto answer = [self = QPointer(this)](bool yes) {
        if (self)
            self->answer(yes);
    };
    m_services.notifier->show({.id = askingNote(), .title = title, .body = detail,
                               .actions = {{QStringLiteral("yes"), offer->isText ? tr("Copy") : tr("Accept")}, {QStringLiteral("no"), offer->isText ? tr("Close") : tr("Decline")}},
                               .urgent = true, .stays = true,
                               .activated = [answer](const QString &action, const QString &) {
                                   if (action != QLatin1String("default"))
                                       answer(action == QLatin1String("yes"));
                               },
                               .dismissed = [answer] { answer(false); }});
}

void LocalSend::answer(bool yes)
{
    QString text;
    {
        const std::scoped_lock lock(m_mutex);
        if (!m_offer || m_offer->answer != Offer::None)
            return;
        // a text has been read by now, whatever happens to it
        m_offer->answer = yes || m_offer->isText ? Offer::Yes : Offer::No;
        m_offer->folder = m_around.folder();
        if (yes)
            text = m_offer->text;
        m_answered.notify_all();
    }
    if (!text.isEmpty())
        m_services.copy(text);
    question();
}

// --- sending ------------------------------------------------------------------------------------------------

void LocalSend::send(const QString &device, const QList<QUrl> &urls)
{
    if (urls.isEmpty())
        return;
    begin(device, urls.size() == 1 ? QFileInfo(urls.first().toLocalFile()).fileName() : tr("%n files", nullptr, static_cast<int>(urls.size())), [urls] {
        QList<Item> items;
        for (const LocalFile &file : localFiles(urls))
            items += Item{.path = file.path, .name = file.name, .size = file.size, .time = file.time};
        return items;
    });
}

void LocalSend::sendText(const QString &device, const QString &text)
{
    if (text.isEmpty())
        return;
    begin(device, tr("Text"), [text] { return QList<Item>{Item{.data = text.toUtf8(), .name = QStringLiteral("text.txt"), .size = text.toUtf8().size()}}; }, text);
}

void LocalSend::sendClipboard(const QString &device)
{
    const QString text = QGuiApplication::clipboard()->text();
    if (text.isEmpty())
        return m_services.warn(tr("There is no text on the clipboard"), tr("Copy one first, then send it"));
    sendText(device, text);
}

void LocalSend::chooseFiles(const QString &device)
{
    const auto peer = std::ranges::find(m_peers, device, &Peer::id);
    if (peer == m_peers.end())
        return;
    auto *dialog = new QFileDialog(nullptr, tr("Files for %1").arg(peer->name));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::filesSelected, this, [this, dialog, device] { send(device, dialog->selectedUrls()); });
    dialog->open();
}

void LocalSend::begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text)
{
    const auto peer = std::ranges::find(m_peers, device, &Peer::id);
    if (peer == m_peers.end() || !peer->encrypted)
        return;
    std::shared_ptr<Visit> visit;
    {
        const std::scoped_lock lock(m_mutex);
        visit = add(peer->name, name, false);
        visit->waiting = true;
    }
    m_progress.start();
    emit visitsChanged();
    m_threads.start([this, visit, peer = *peer, items = std::move(items), text] { deliver(visit, peer, items(), text); });
}

std::unique_ptr<TlsSocket> LocalSend::reach(const std::shared_ptr<Visit> &visit, const Peer &peer)
{
    auto socket = TlsSocket::connect(peer.address, peer.port, m_identity, 5);
    if (!socket)
        return {};
    {
        // from now on, somebody can end it
        const std::scoped_lock lock(m_mutex);
        if (!m_running)
            return {};
        m_sockets.insert(socket.get());
        if (visit)
            visit->sockets.insert(socket.get());
    }
    if (socket->handshake() && socket->fingerprint() == peer.id)
        return socket;
    const std::scoped_lock lock(m_mutex);
    m_sockets.erase(socket.get());
    if (visit)
        visit->sockets.erase(socket.get());
    return {};
}

// One question and its answer
std::optional<HttpHead> LocalSend::ask(const std::shared_ptr<Visit> &visit, const Peer &peer, const QByteArray &path, const QByteArray &body, QByteArray &answer)
{
    const auto socket = reach(visit, peer);
    if (!socket)
        return {};
    // somebody there has to decide first
    socket->setTimeout(visit ? 180 : 10);
    std::optional<HttpHead> head;
    if (socket->write("POST " + path + " HTTP/1.1\r\nHost: " + peer.address.toString().toLatin1() + ':' + QByteArray::number(peer.port)
                      + "\r\nContent-Type: application/json\r\nContent-Length: " + QByteArray::number(body.size()) + "\r\nConnection: close\r\n\r\n" + body)) {
        const HttpSource source = [&socket](char *out, qint64 most) { return socket->read(out, most); };
        head = readHttpHead(source);
        if (head && head->status != 204)
            answer = readHttpBody(*head, source, 1024 * 1024).value_or(QByteArray());
    }
    const std::scoped_lock lock(m_mutex);
    m_sockets.erase(socket.get());
    if (visit)
        visit->sockets.erase(socket.get());
    return head;
}

void LocalSend::deliver(const std::shared_ptr<Visit> &visit, const Peer &peer, const QList<Item> &items, const QString &text)
{
    if (items.isEmpty())
        return end(visit, tr("Nothing in it can be read"));
    if (items.size() > kMostFiles)
        return end(visit, tr("More than %1 files at once are too many").arg(kMostFiles));
    QJsonObject files;
    qint64 total = 0;
    for (qsizetype i = 0; i < items.size(); ++i) {
        const Item &item = items[i];
        const QString id = QString::number(i);
        QJsonObject entry{{QStringLiteral("id"), id}, {QStringLiteral("fileName"), item.name}, {QStringLiteral("size"), item.size}, {QStringLiteral("fileType"), QString::fromLatin1(typeOf(item.name))}};
        if (!text.isEmpty())
            entry[QStringLiteral("preview")] = text;
        if (item.time > 0)
            entry[QStringLiteral("metadata")] = QJsonObject{{QStringLiteral("modified"), QDateTime::fromMSecsSinceEpoch(item.time).toUTC().toString(Qt::ISODateWithMs)}};
        files.insert(id, entry);
        total += item.size;
    }
    visit->total = total;
    QByteArray answer;
    const auto head = ask(visit, peer, kApi + "prepare-upload", QJsonDocument(QJsonObject{{QStringLiteral("info"), describe()}, {QStringLiteral("files"), files}}).toJson(QJsonDocument::Compact), answer);
    visit->waiting = false;
    if (!head)
        return end(visit, tr("%1 does not answer").arg(peer.name));
    switch (head->status) {
    case 200: break;
    case 204:
        visit->done = total;
        return end(visit);
    case 401: return end(visit, tr("%1 asks for a PIN. Switch it off in LocalSend there and try again").arg(peer.name));
    case 403: return end(visit, tr("%1 has declined").arg(peer.name));
    case 409: return end(visit, tr("%1 is busy with another transfer").arg(peer.name));
    case 429: return end(visit, tr("%1 wants a break. Try again in a few minutes").arg(peer.name));
    default: return end(visit, tr("%1 could not take it").arg(peer.name));
    }
    const QJsonObject session = QJsonDocument::fromJson(answer).object();
    const QByteArray id = QUrl::toPercentEncoding(session[QStringLiteral("sessionId")].toString());
    const QJsonObject tokens = session[QStringLiteral("files")].toObject();
    // whoever takes it can leave some of them out
    qint64 wanted = 0;
    for (qsizetype i = 0; i < items.size(); ++i)
        wanted += tokens.contains(QString::number(i)) ? items[i].size : 0;
    visit->total = wanted;

    QString problem;
    for (qsizetype i = 0; i < items.size() && problem.isEmpty() && !visit->cancelled; ++i) {
        const QString token = tokens[QString::number(i)].toString();
        if (token.isEmpty())
            continue;
        const Item &item = items[i];
        QFile file(item.path);
        if (!item.path.isEmpty() && (!file.open(QIODevice::ReadOnly) || file.size() != item.size)) {
            problem = tr("%1 has changed in the meantime").arg(item.name);
            break;
        }
        const auto socket = reach(visit, peer);
        if (!socket) {
            problem = tr("The connection to %1 was lost").arg(peer.name);
            break;
        }
        socket->setTimeout(60);
        bool good = socket->write("POST " + kApi + "upload?sessionId=" + id + "&fileId=" + QByteArray::number(i) + "&token=" + QUrl::toPercentEncoding(token) + " HTTP/1.1\r\nHost: "
                                  + peer.address.toString().toLatin1() + ':' + QByteArray::number(peer.port) + "\r\nContent-Type: " + typeOf(item.name)
                                  + "\r\nContent-Length: " + QByteArray::number(item.size) + "\r\nConnection: close\r\n\r\n");
        if (item.path.isEmpty()) {
            good = good && socket->write(item.data);
            visit->done += item.size;
        } else {
            QByteArray piece(kPiece, Qt::Uninitialized);
            for (qint64 left = item.size; good && left > 0;) {
                const qint64 n = file.read(piece.data(), std::min(left, kPiece));
                good = n > 0 && !visit->cancelled && socket->write(QByteArrayView(piece.constData(), n));
                left -= n;
                visit->done += std::max<qint64>(0, n);
            }
        }
        const auto result = good ? readHttpHead([&socket](char *out, qint64 most) { return socket->read(out, most); }) : std::nullopt;
        if (!result)
            problem = tr("The connection to %1 was lost").arg(peer.name);
        else if (result->status != 200)
            problem = tr("%1 could not take it").arg(peer.name);
        const std::scoped_lock lock(m_mutex);
        m_sockets.erase(socket.get());
        visit->sockets.erase(socket.get());
    }
    if (!problem.isEmpty() || visit->cancelled) {
        QByteArray ignored;
        ask({}, peer, kApi + "cancel?sessionId=" + id, {}, ignored);
    }
    end(visit, problem);
}

// --- what is shown ------------------------------------------------------------------------------------------

std::shared_ptr<LocalSend::Visit> LocalSend::add(const QString &who, const QString &name, bool incoming)
{
    static int last = 0;
    const auto visit = std::make_shared<Visit>();
    visit->id = ++last;
    visit->incoming = incoming;
    visit->who = who;
    visit->name = name;
    m_visits.prepend(visit);
    while (m_visits.size() > 30 && m_visits.last()->state != Running)
        m_visits.removeLast();
    return visit;
}

void LocalSend::end(const std::shared_ptr<Visit> &visit, const QString &problem)
{
    {
        const std::scoped_lock lock(m_mutex);
        if (visit->state != Running)
            return;
        visit->problem = visit->cancelled && visit->problem.isEmpty() && !visit->incoming ? tr("Cancelled") : problem;
        visit->state = visit->problem.isEmpty() && !visit->cancelled ? Done : Failed;
    }
    QMetaObject::invokeMethod(this, [this, visit] {
        emit visitsChanged();
        if (visit->state == Done && visit->incoming)
            arrived(visit);
    });
}

QVariantList LocalSend::visits() const
{
    const std::scoped_lock lock(m_mutex);
    QVariantList list;
    for (const auto &visit : m_visits) {
        const int state = visit->state;
        const qint64 total = visit->total;
        const qint64 done = std::clamp<qint64>(visit->done, 0, total);
        list.append(QVariantMap{
            {QStringLiteral("key"), visit->id},
            {QStringLiteral("name"), visit->name},
            {QStringLiteral("incoming"), visit->incoming},
            {QStringLiteral("state"), state == Running ? QStringLiteral("running") : state == Done ? QStringLiteral("done") : QStringLiteral("failed")},
            {QStringLiteral("progress"), total > 0 ? double(done) / double(total) : 0.0},
            {QStringLiteral("detail"), state == Failed      ? (visit->problem.isEmpty() ? tr("%1, was not finished").arg(visit->who) : visit->problem)
                                       : state == Running   ? (visit->waiting ? tr("Waiting for %1").arg(visit->who) : tr("%1, %2 of %3").arg(visit->who, sizeText(done), sizeText(total)))
                                       : visit->incoming    ? tr("From: %1, %2").arg(visit->who, sizeText(total))
                                                            : tr("To: %1, %2").arg(visit->who, sizeText(total))}});
    }
    return list;
}

std::shared_ptr<LocalSend::Visit> LocalSend::find(int visit) const
{
    const std::scoped_lock lock(m_mutex);
    const auto found = std::ranges::find_if(m_visits, [visit](const auto &one) { return one->id == visit; });
    return found == m_visits.end() ? nullptr : *found;
}

void LocalSend::cancel(int key)
{
    const auto visit = find(key);
    if (!visit || visit->state != Running)
        return;
    {
        const std::scoped_lock lock(m_mutex);
        visit->cancelled = true;
        for (TlsSocket *socket : visit->sockets)
            socket->shutdown();
        if (m_session && m_session->visit == visit)
            m_session.reset();
    }
    if (visit->incoming)
        end(visit, tr("Cancelled"));
}

void LocalSend::open(int key)
{
    const auto visit = find(key);
    if (!visit || visit->state != Done)
        return;
    // nothing is added any more
    if (visit->paths.size() == 1)
        openWithDesktop(QUrl::fromLocalFile(visit->paths.first()));
    else
        showInFolder(key);
}

void LocalSend::showInFolder(int key)
{
    if (const auto visit = find(key); visit && visit->state == Done && !visit->paths.isEmpty())
        showInFileManager(visit->paths);
}

void LocalSend::arrived(const std::shared_ptr<Visit> &visit)
{
    if (visit->paths.isEmpty())
        return;
    m_services.notifier->show({.id = QStringLiteral("localsend-%1").arg(visit->id),
                               .title = visit->name,
                               .body = tr("From: %1. It is in %2").arg(visit->who, QFileInfo(visit->paths.first()).dir().dirName()),
                               .actions = {{QStringLiteral("default"), tr("Open")}, {QStringLiteral("folder"), tr("Show in folder")}},
                               .activated = [self = QPointer(this), key = visit->id](const QString &action, const QString &) {
                                   if (!self)
                                       return;
                                   if (action == QLatin1String("folder"))
                                       self->showInFolder(key);
                                   else
                                       self->open(key);
                               }});
}

}  // namespace symbolon
