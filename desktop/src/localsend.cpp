#include "localsend.h"

#include "crypto.h"
#include "settings.h"
#include "transfers.h"

#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QMimeDatabase>
#include <QNetworkDatagram>
#include <QUrlQuery>

#include <algorithm>

#include <sys/socket.h>

namespace symbolon {

namespace {
const QHostAddress kGroup(QStringLiteral("224.0.0.167"));
const QByteArray kApi = "/api/localsend/v2/";
constexpr qint64 kBodyLimit = 8 * 1024 * 1024;
constexpr qint64 kPiece = 256 * 1024;
constexpr int kQuiet = 30'000;                     // ms without a file until a transfer counts as given up
constexpr int kForget = 35'000;                    // ms without a sign until a device is gone

bool same(const QByteArray &a, const QByteArray &b)
{
    return equalConstantTime(View(reinterpret_cast<const uint8_t *>(a.constData()), size_t(a.size())), View(reinterpret_cast<const uint8_t *>(b.constData()), size_t(b.size())));
}

QByteArray randomText()
{
    const auto bytes = randomArray<18>();
    return QByteArray(reinterpret_cast<const char *>(bytes.data()), bytes.size()).toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals);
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
}  // namespace

LocalSend::LocalSend(const Services &services, Around around, QObject *parent) : Exchange(services, std::move(around), QStringLiteral("localsend"), parent)
{
    connect(&m_radio, &QUdpSocket::readyRead, this, &LocalSend::listen);
    m_search.setInterval(10'000);
    connect(&m_search, &QTimer::timeout, this, &LocalSend::refresh);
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

void LocalSend::start()
{
    m_problem.clear();
    const QString kept = m_services.secret(QStringLiteral("localsend"));
    if (!m_identity.valid() || m_identity.text() != kept.toLatin1())
        m_identity = TlsIdentity(kept.toLatin1());
    if (m_identity.text() != kept.toLatin1())
        m_services.keepSecret(QStringLiteral("localsend"), QString::fromLatin1(m_identity.text()));

    m_running = true;
    if (!m_identity.valid() || !openDoor()) {
        m_running = false;
        m_problem = tr("LocalSend cannot start, because other programs use its ports");
        return;
    }
    if (!m_radio.bind(QHostAddress::AnyIPv4, m_around.port, QUdpSocket::ShareAddress | QUdpSocket::ReuseAddressHint))
        m_problem = tr("Another program keeps this PC from finding devices");
    m_tidy.start();
    announce(true);
}

void LocalSend::stop()
{
    if (!m_running.exchange(false))
        return;
    m_search.stop();
    m_tidy.stop();
    m_radio.close();
    endLines();
    closeDoor();
    m_threads.waitForDone();
    std::shared_ptr<Session> session;
    {
        const std::scoped_lock lock(m_mutex);
        session = std::exchange(m_session, nullptr);
    }
    if (session && session->visit)
        end(session->visit, tr("LocalSend was switched off"));
    m_peers.clear();
    m_introduced.clear();
    closeQuestion();
    emit devicesChanged();
}

// --- finding each other -------------------------------------------------------------------------------------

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
    for (const QNetworkInterface &network : networksAround(m_around.onlyHere)) {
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
    peer.name = oneLine(body[QStringLiteral("alias")].toString(), 60);
    peer.model = oneLine(body[QStringLiteral("deviceModel")].toString(), 40);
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
                                {QStringLiteral("detail"), !peer.encrypted ? tr("Encryption is switched off there. Switch it on in LocalSend to send something.") : peer.model},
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

void LocalSend::serve(int line, const QString &address)
{
    TlsSocket socket(line, m_identity, true);
    if (m_running)
        talk(socket, address);
    leave(line);
}

void LocalSend::talk(TlsSocket &socket, const QString &address)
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
    QHash<QString, Wanted> all;
    offer->address = address;
    offer->who = oneLine(body[QStringLiteral("info")][QStringLiteral("alias")].toString(), 60);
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
        wanted.token = randomText();
        offer->total += wanted.size;
        offer->names += wanted.name;
        all.insert(file.key(), wanted);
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
            m_session->places.folder = offer->folder;
            m_session->files = all;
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

    if (const QString why = cannotTake(offer->folder, offer->total); !why.isEmpty()) {
        {
            const std::scoped_lock lock(m_mutex);
            m_session.reset();
        }
        QMetaObject::invokeMethod(this, [this, why] { m_services.warn(tr("That did not work"), why); });
        return refuse(socket, 500, why);
    }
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
    QMetaObject::invokeMethod(this, &LocalSend::showProgress);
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
    Place where;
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
            where = place(session->places, wanted.name);
            file.setFileName(where.path + QStringLiteral(".part"));
            if (file.open(QIODevice::WriteOnly | QIODevice::NewOnly)) {
                entry->state = Wanted::Coming;
                ++session->coming;
                session->visit->lines.insert(socket.line());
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
    good = good && intact && file.rename(where.path);
    if (!good) {
        file.remove();
        visit.done -= size;
    }
    bool over = false;
    {
        const std::scoped_lock lock(m_mutex);
        visit.lines.erase(socket.line());
        --session->coming;
        session->quiet.start();
        session->files[id].state = good ? Wanted::Here : Wanted::Open;  // it may be tried once more
        if (good && !visit.paths.contains(where.top))
            visit.paths += where.top;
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
            session = m_session;
            session->visit->cancelled = true;
            dropped(session->visit);
        }
    }
    if (session)
        end(session->visit, tr("%1 has cancelled").arg(session->visit->who));
}

void LocalSend::dropped(const std::shared_ptr<Visit> &visit)
{
    for (const int line : visit->lines)
        ::shutdown(line, SHUT_RDWR);
    if (m_session && m_session->visit == visit)
        m_session.reset();
}

// --- sending ------------------------------------------------------------------------------------------------

QString LocalSend::nameOf(const QString &device) const
{
    const auto peer = std::ranges::find(m_peers, device, &Peer::id);
    return peer == m_peers.end() || !peer->encrypted ? QString() : peer->name;
}

void LocalSend::begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text)
{
    const auto peer = std::ranges::find(m_peers, device, &Peer::id);
    if (peer == m_peers.end() || !peer->encrypted)
        return;
    m_threads.start([this, visit = depart(peer->name, name), peer = *peer, items = std::move(items), text] { deliver(visit, peer, items(), text); });
}

std::unique_ptr<TlsSocket> LocalSend::reach(const std::shared_ptr<Visit> &visit, const Peer &peer)
{
    auto socket = TlsSocket::connect(peer.address, peer.port, m_identity, 5);
    if (!socket || !enter(socket->line(), visit))  // from now on, somebody can end it
        return {};
    if (socket->handshake() && socket->fingerprint() == peer.id)
        return socket;
    leave(socket->line(), visit);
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
    leave(socket->line(), visit);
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
    case 401: return end(visit, tr("%1 asks for a PIN. Switch it off in LocalSend there and try again.").arg(peer.name));
    case 403: return end(visit, tr("%1 has declined").arg(peer.name));
    case 409: return end(visit, tr("%1 is busy with another transfer").arg(peer.name));
    case 429: return end(visit, tr("%1 wants a break. Try again in a few minutes.").arg(peer.name));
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
        leave(socket->line(), visit);
    }
    if (!problem.isEmpty() || visit->cancelled) {
        QByteArray ignored;
        ask({}, peer, kApi + "cancel?sessionId=" + id, {}, ignored);
    }
    end(visit, problem);
}

}  // namespace symbolon
