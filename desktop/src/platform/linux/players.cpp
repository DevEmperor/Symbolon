#include "players.h"

#include "texts.h"
#include "windowlayer.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDBusArgument>
#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QFile>
#include <QFileInfo>
#include <QHostAddress>
#include <QImage>
#include <QJsonArray>
#include <QNetworkAccessManager>
#include <QNetworkReply>

#include <algorithm>

namespace symbolon {

namespace {
const auto kPrefix = QStringLiteral("org.mpris.MediaPlayer2.");
const auto kPath = QStringLiteral("/org/mpris/MediaPlayer2");
const auto kRoot = QStringLiteral("org.mpris.MediaPlayer2");
const auto kPlayer = QStringLiteral("org.mpris.MediaPlayer2.Player");
const auto kProperties = QStringLiteral("org.freedesktop.DBus.Properties");
constexpr int kCoverSize = 640;

QDBusMessage properties(const QString &service, const QString &method) { return QDBusMessage::createMethodCall(service, kPath, kProperties, method); }

// Players write one name, a list of names, or nothing.
QString names(const QVariant &value) { return value.typeId() == QMetaType::QString ? value.toString() : value.toStringList().join(QStringLiteral(", ")); }

// A video of the phone that plays here, for example. Nobody else can open that address.
bool isHere(const QUrl &url) { return url.isLocalFile() || url.host() == QLatin1String("localhost") || QHostAddress(url.host()).isLoopback(); }

// A file without a title still has a name.
QString titleOf(const QVariantMap &metadata)
{
    if (const QString title = metadata.value(QStringLiteral("xesam:title")).toString(); !title.isEmpty())
        return title;
    const QUrl url(metadata.value(QStringLiteral("xesam:url")).toString());
    return isHere(url) ? QFileInfo(url.fileName()).completeBaseName() : QString();
}

QByteArray smallCover(const QByteArray &data)
{
    QImage image = QImage::fromData(data);
    if (image.isNull())
        return {};
    if (image.width() > kCoverSize || image.height() > kCoverSize)
        image = image.scaled(kCoverSize, kCoverSize, Qt::KeepAspectRatio, Qt::SmoothTransformation);
    QByteArray result;
    QBuffer buffer(&result);
    buffer.open(QIODevice::WriteOnly);
    image.convertToFormat(QImage::Format_RGB888).save(&buffer, "JPEG", 86);
    return result;
}
}  // namespace

Players::Players(const Services &services, Phones *phones, QObject *parent) : QObject(parent), m_services(services), m_phones(phones)
{
    m_soon.setSingleShot(true);
    m_soon.setInterval(60);
    connect(&m_soon, &QTimer::timeout, this, [this] { tell(); });
    connect(phones, &Phones::connected, this, [this](Phone *phone) { tell(phone); });
    connect(phones, &Phones::received, this, [this](Phone *, const Message &message) {
        if (message.type() == QLatin1String("player"))
            act(message);
    });
}

void Players::begin()
{
    QDBusConnection bus = QDBusConnection::sessionBus();
    if (!bus.isConnected())
        return;
    connect(bus.interface(), &QDBusConnectionInterface::serviceOwnerChanged, this, &Players::ownerChanged);
    bus.connect(QString(), kPath, kProperties, QStringLiteral("PropertiesChanged"), this, SLOT(propertiesChanged(QString, QVariantMap, QStringList, QDBusMessage)));
    bus.connect(QString(), kPath, kPlayer, QStringLiteral("Seeked"), this, SLOT(seeked(qlonglong, QDBusMessage)));
    for (const QString &name : bus.interface()->registeredServiceNames().value()) {
        if (name.startsWith(kPrefix))
            appeared(name);
    }
}

void Players::ownerChanged(const QString &name, const QString &, const QString &now)
{
    if (!name.startsWith(kPrefix))
        return;
    if (now.isEmpty()) {
        if (m_players.remove(name))
            m_soon.start();
    } else {
        appeared(name);
    }
}

void Players::appeared(const QString &service)
{
    // the music of a phone is nothing to control from a phone
    if (service.startsWith(kPrefix + QStringLiteral("symbolon")))
        return;
    QDBusConnection bus = QDBusConnection::sessionBus();
    QDBusMessage root = properties(service, QStringLiteral("GetAll"));
    root << kRoot;
    auto *watcher = new QDBusPendingCallWatcher(bus.asyncCall(root, 3000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, service] {
        watcher->deleteLater();
        const QDBusPendingReply<QVariantMap> reply = *watcher;
        if (reply.isError())
            return;
        const QString name = reply.value().value(QStringLiteral("Identity")).toString();
        const bool canRaise = reply.value().value(QStringLiteral("CanRaise")).toBool();
        const QString program = reply.value().value(QStringLiteral("DesktopEntry")).toString();
        QDBusMessage all = properties(service, QStringLiteral("GetAll"));
        all << kPlayer;
        auto *second = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(all, 3000), this);
        connect(second, &QDBusPendingCallWatcher::finished, this, [this, second, service, name, canRaise, program] {
            second->deleteLater();
            const QDBusPendingReply<QVariantMap> values = *second;
            if (values.isError())
                return;
            Player &player = m_players[service];
            player.service = service;
            // its signals carry this name, the answers do not
            player.owner = QDBusConnection::sessionBus().interface()->serviceOwner(service).value();
            player.process = QDBusConnection::sessionBus().interface()->servicePid(service).value();
            player.name = name.isEmpty() ? service.mid(kPrefix.size()) : name;
            player.canRaise = canRaise;
            player.program = program;
            player.changed = QDateTime::currentMSecsSinceEpoch();
            take(player, values.value());
        });
    });
}

Players::Player *Players::byOwner(const QString &owner)
{
    for (Player &player : m_players) {
        if (player.owner == owner)
            return &player;
    }
    return nullptr;
}

void Players::propertiesChanged(const QString &interface, const QVariantMap &values, const QStringList &, const QDBusMessage &message)
{
    Player *player = interface == kPlayer ? byOwner(message.service()) : nullptr;
    if (!player)
        return;
    player->changed = QDateTime::currentMSecsSinceEpoch();
    take(*player, values);
    // players do not say where they are when they start, stop or go to the next piece
    if (values.contains(QStringLiteral("PlaybackStatus")) || values.contains(QStringLiteral("Metadata")))
        askPosition(player->service);
}

void Players::seeked(qlonglong position, const QDBusMessage &message)
{
    if (Player *player = byOwner(message.service())) {
        player->position = position / 1000;
        player->since.start();
        m_soon.start();
    }
}

void Players::askPosition(const QString &service)
{
    QDBusMessage get = properties(service, QStringLiteral("Get"));
    get << kPlayer << QStringLiteral("Position");
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(get, 2000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, service] {
        watcher->deleteLater();
        const QDBusPendingReply<QVariant> reply = *watcher;
        const auto found = m_players.find(service);
        if (reply.isError() || found == m_players.end())
            return;
        found->position = reply.value().toLongLong() / 1000;
        found->since.start();
        m_soon.start();
    });
}

void Players::take(Player &player, const QVariantMap &values)
{
    if (player.values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing") && player.since.isValid())
        player.position += player.since.elapsed();
    player.since.start();
    for (auto it = values.begin(); it != values.end(); ++it)
        player.values[it.key()] = it.value();
    if (const QVariant metadata = values.value(QStringLiteral("Metadata")); metadata.isValid()) {
        const QString before = artOf(player);
        player.metadata = qdbus_cast<QVariantMap>(metadata);
        if (artOf(player) != before)
            sendCover(artOf(player), nullptr);
    }
    if (const QVariant position = values.value(QStringLiteral("Position")); position.isValid())
        player.position = position.toLongLong() / 1000;
    m_soon.start();
}

QString Players::artOf(const Player &player) const { return player.metadata.value(QStringLiteral("mpris:artUrl")).toString(); }

QList<const Players::Player *> Players::worthShowing() const
{
    // With the browser integration of KDE, a browser appears twice. The integration knows more and says whom it speaks for.
    QList<uint> doubled;
    for (const Player &player : std::as_const(m_players)) {
        if (const uint browser = player.metadata.value(QStringLiteral("kde:pid")).toUInt())
            doubled += browser;
    }
    QList<const Player *> list;
    for (const Player &player : std::as_const(m_players)) {
        if (doubled.contains(player.process) && !player.metadata.contains(QStringLiteral("kde:pid")))
            continue;
        // nothing opened yet
        if (player.values.value(QStringLiteral("PlaybackStatus")).toString() != QLatin1String("Stopped") || !player.metadata.value(QStringLiteral("xesam:title")).toString().isEmpty())
            list.append(&player);
    }
    std::ranges::sort(list, [](const Player *a, const Player *b) {
        const bool playingA = a->values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing");
        const bool playingB = b->values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing");
        return playingA != playingB ? playingA : a->changed > b->changed;
    });
    return list;
}

void Players::updateNow()
{
    QVariantMap now;
    if (const QList<const Player *> list = worthShowing(); !list.isEmpty()) {
        const Player &player = *list.first();
        const QString art = artOf(player);
        // what lies on the internet comes with the cover for the phone
        const QUrl url(art);
        QString cover = url.isLocalFile() || art.startsWith(QLatin1String("data:")) ? art : QString();
        if (cover.isEmpty() && m_covers.contains(art))
            cover = dataUrl(m_covers[art]);
        now = {
            {QStringLiteral("name"), player.name}, {QStringLiteral("title"), titleOf(player.metadata)},
            {QStringLiteral("artist"), names(player.metadata.value(QStringLiteral("xesam:artist")))},
            {QStringLiteral("playing"), player.values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing")},
            {QStringLiteral("next"), player.values.value(QStringLiteral("CanGoNext")).toBool()}, {QStringLiteral("previous"), player.values.value(QStringLiteral("CanGoPrevious")).toBool()},
            {QStringLiteral("cover"), cover}, {QStringLiteral("id"), player.service.mid(kPrefix.size())},
            // what has a .desktop file most likely has a window
            {QStringLiteral("raise"), player.canRaise || (!player.program.isEmpty() && WindowLayer::canBringForward())},
        };
    }
    if (now == m_now)
        return;
    m_now = now;
    emit nowChanged();
}

void Players::act(const QString &action)
{
    if (!m_now.isEmpty())
        act(Message{{{QStringLiteral("id"), m_now[QStringLiteral("id")].toString()}, {QStringLiteral("action"), action}}, {}});
}

void Players::raise()
{
    const auto player = m_players.constFind(kPrefix + m_now[QStringLiteral("id")].toString());
    if (player == m_players.constEnd())
        return;
    if (player->canRaise)
        QDBusConnection::sessionBus().asyncCall(QDBusMessage::createMethodCall(player->service, kPath, kRoot, QStringLiteral("Raise")), 3000);
    // some cannot do that, and under Wayland, none comes to the front by itself
    if (!WindowLayer::canBringForward())
        return;
    const uint browser = player->metadata.value(QStringLiteral("kde:pid")).toUInt();
    WindowLayer::bringForward(browser ? browser : player->process, player->program, this);
}

void Players::tell(Phone *phone)
{
    updateNow();
    if (!phone && !m_phones->anyConnected())
        return;
    QJsonArray players;
    QStringList used;
    for (const Player *player : worthShowing()) {
        const auto flag = [player](const char *key) { return player->values.value(QLatin1StringView(key)).toBool(); };
        const bool playing = player->values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing");
        const QString art = artOf(*player);
        used += art;
        QJsonObject entry{
            {QStringLiteral("id"), player->service.mid(kPrefix.size())}, {QStringLiteral("name"), player->name},
            {QStringLiteral("title"), titleOf(player->metadata)},
            {QStringLiteral("artist"), names(player->metadata.value(QStringLiteral("xesam:artist")))},
            {QStringLiteral("album"), player->metadata.value(QStringLiteral("xesam:album")).toString()}, {QStringLiteral("playing"), playing},
            {QStringLiteral("length"), player->metadata.value(QStringLiteral("mpris:length")).toLongLong() / 1000},
            {QStringLiteral("position"), player->position + (playing && player->since.isValid() ? player->since.elapsed() : 0)},
            {QStringLiteral("next"), flag("CanGoNext")}, {QStringLiteral("previous"), flag("CanGoPrevious")}, {QStringLiteral("seek"), flag("CanSeek")},
            {QStringLiteral("skip"), flag("CanSeek")},  // older versions know only "position"
        };
        if (!art.isEmpty())
            entry[QStringLiteral("art")] = QString::fromLatin1(QCryptographicHash::hash(art.toUtf8(), QCryptographicHash::Sha1).toHex());
        if (const QUrl page(player->metadata.value(QStringLiteral("xesam:url")).toString()); page.scheme().startsWith(QLatin1String("http")) && !isHere(page))
            entry[QStringLiteral("url")] = page.toString();
        players.append(entry);
    }
    for (auto it = m_covers.begin(); it != m_covers.end();)
        it = used.contains(it.key()) ? std::next(it) : m_covers.erase(it);
    const QJsonObject body{{QStringLiteral("players"), players}};
    if (!phone)
        return m_phones->broadcast(QStringLiteral("players"), body);
    phone->send(QStringLiteral("players"), body);
    used.removeDuplicates();
    for (const QString &art : std::as_const(used))
        sendCover(art, phone);
}

void Players::sendCover(const QString &art, Phone *phone)
{
    if (art.isEmpty() || (!phone && !m_phones->anyConnected()))
        return;
    const auto send = [this, art, phone = QPointer(phone), all = phone == nullptr](const QByteArray &data) {
        const QByteArray cover = m_covers.contains(art) ? m_covers[art] : smallCover(data);
        if (cover.isEmpty())
            return;
        m_covers[art] = cover;
        updateNow();
        const QJsonObject body{{QStringLiteral("art"), QString::fromLatin1(QCryptographicHash::hash(art.toUtf8(), QCryptographicHash::Sha1).toHex())}};
        if (all)
            m_phones->broadcast(QStringLiteral("cover"), body, cover);
        else if (phone)
            phone->send(QStringLiteral("cover"), body, cover);
    };
    if (m_covers.contains(art))
        return send({});
    const QUrl url(art);
    if (url.isLocalFile()) {
        QFile file(url.toLocalFile());
        if (file.open(QIODevice::ReadOnly))
            send(file.read(20'000'000));
    } else if (url.scheme() == QLatin1String("data")) {
        send(QByteArray::fromBase64(art.section(u',', 1).toLatin1()));
    } else if (url.scheme() == QLatin1String("https")) {  // nothing leaves this PC in the open
        if (!m_network)
            m_network = new QNetworkAccessManager(this);
        QNetworkRequest request(url);
        request.setTransferTimeout(8000);
        QNetworkReply *reply = m_network->get(request);
        connect(reply, &QNetworkReply::downloadProgress, reply, [reply](qint64 now) {
            if (now > 20'000'000)
                reply->abort();
        });
        connect(reply, &QNetworkReply::finished, this, [reply, send] {
            reply->deleteLater();
            if (reply->error() == QNetworkReply::NoError)
                send(reply->readAll());
        });
    }
}

void Players::call(const QString &service, const QString &method, const QVariantList &arguments)
{
    QDBusMessage message = QDBusMessage::createMethodCall(service, kPath, kPlayer, method);
    message.setArguments(arguments);
    QDBusConnection::sessionBus().asyncCall(message, 3000);
}

void Players::act(const Message &message)
{
    const auto found = m_players.find(kPrefix + message.text("id"));
    if (found == m_players.end())
        return;
    const QString action = message.text("action");
    if (action == QLatin1String("play-pause")) {
        call(found->service, QStringLiteral("PlayPause"));
    } else if (action == QLatin1String("next")) {
        call(found->service, QStringLiteral("Next"));
    } else if (action == QLatin1String("previous")) {
        call(found->service, QStringLiteral("Previous"));
    } else if (action == QLatin1String("stop")) {
        call(found->service, QStringLiteral("Stop"));
    } else if (action == QLatin1String("position")) {
        const qint64 wanted = message.body[QStringLiteral("value")].toInteger();
        const QVariant track = found->metadata.value(QStringLiteral("mpris:trackid"));
        // some players write the name of the piece as a plain text
        const QDBusObjectPath path = track.canConvert<QDBusObjectPath>() ? track.value<QDBusObjectPath>() : QDBusObjectPath(track.toString());
        if (!path.path().isEmpty()) {
            call(found->service, QStringLiteral("SetPosition"), {QVariant::fromValue(path), QVariant::fromValue<qlonglong>(wanted * 1000)});
        } else {
            const bool playing = found->values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing");
            const qint64 now = found->position + (playing ? found->since.elapsed() : 0);
            call(found->service, QStringLiteral("Seek"), {QVariant::fromValue<qlonglong>((wanted - now) * 1000)});
        }
        askSoon(found->service);
    } else if (action == QLatin1String("skip")) {
        // counted from where the player really is, so that several in a row add up
        call(found->service, QStringLiteral("Seek"), {QVariant::fromValue<qlonglong>(message.body[QStringLiteral("value")].toInteger() * 1000)});
        askSoon(found->service);
    }
}

void Players::askSoon(const QString &service)
{
    QTimer::singleShot(150, this, [this, service] { askPosition(service); });
}

void Players::pause()
{
    for (const Player &player : std::as_const(m_players)) {
        if (player.values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing"))
            call(player.service, QStringLiteral("Pause"));
    }
}

void Players::hold(const QString &phone, bool on)
{
    if (on)
        m_calling.insert(phone);
    else if (!m_calling.remove(phone) || !m_calling.isEmpty())
        return;
    if (on) {
        for (const Player &player : std::as_const(m_players)) {
            if (player.values.value(QStringLiteral("PlaybackStatus")) != QLatin1String("Playing") || m_held.contains(player.service))
                continue;
            m_held += player.service;
            call(player.service, QStringLiteral("Pause"));
        }
        return;
    }
    for (const QString &service : std::exchange(m_held, {})) {
        if (m_players.contains(service))
            call(service, QStringLiteral("Play"));
    }
}

}  // namespace symbolon
