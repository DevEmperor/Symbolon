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
// Milliseconds. After a press on a button, what was asked for is shown for this long, whatever the player says until it has settled.
constexpr int kSettling = 1000;
// A pause that is shorter than this is none, and a browser may wait for the network as long as that.
constexpr int kBlink = 300;
constexpr int kLoading = 8000;

QDBusMessage properties(const QString &service, const QString &method) { return QDBusMessage::createMethodCall(service, kPath, kProperties, method); }

// Players write one name, a list of names, or nothing.
QString names(const QVariant &value) { return value.typeId() == QMetaType::QString ? value.toString() : value.toStringList().join(QStringLiteral(", ")); }

// A video of the phone that plays here, for example. Nobody else can open that address.
bool isHere(const QUrl &url) { return url.isLocalFile() || url.host() == QLatin1String("localhost") || QHostAddress(url.host()).isLoopback(); }

bool saysPlaying(const QVariantMap &values) { return values.value(QStringLiteral("PlaybackStatus")) == QLatin1String("Playing"); }

// The browser that the integration of KDE speaks for
uint browserOf(const QVariantMap &metadata) { return metadata.value(QStringLiteral("kde:pid")).toUInt(); }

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
    connect(phones, &Phones::connected, this, [this](Phone *phone) {
        m_sent.remove(phone->hexId());
        m_fetching.clear();
        for (const Player &player : std::as_const(m_players))
            fetchCover(artOf(player));
        tell(phone);
    });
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
    const bool much = values.contains(QStringLiteral("PlaybackStatus")) || values.contains(QStringLiteral("Metadata"));
    if (much)
        player->changed = QDateTime::currentMSecsSinceEpoch();
    take(*player, values);
    // players do not say where they are when they start, stop or go to the next piece
    if (much)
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
    const bool before = saysPlaying(player.values);
    if (before && player.since.isValid())
        player.position += player.since.elapsed();
    player.since.start();
    for (auto it = values.begin(); it != values.end(); ++it)
        player.values[it.key()] = it.value();
    if (saysPlaying(player.values)) {
        player.interrupted.invalidate();
    } else if (before && (player.wanted || !player.asked.isValid() || player.asked.hasExpired(kSettling))) {
        player.interrupted.start();
        tellAgain(kBlink);
        tellAgain(kLoading);
    }
    if (const QVariant metadata = values.value(QStringLiteral("Metadata")); metadata.isValid()) {
        player.metadata = qdbus_cast<QVariantMap>(metadata);
        fetchCover(artOf(player));
    }
    if (const QVariant position = values.value(QStringLiteral("Position")); position.isValid())
        player.position = position.toLongLong() / 1000;
    m_soon.start();
}

QString Players::artOf(const Player &player) const { return player.metadata.value(QStringLiteral("mpris:artUrl")).toString(); }

// The integration of KDE calls it a pause when a film waits for the network, which happens after each jump and often at the start. Shown like
// that, the button would change back and forth. The browser itself knows better, and anything else has to be paused for a moment to count.
bool Players::plays(const Player &player) const
{
    if (player.asked.isValid() && !player.asked.hasExpired(kSettling))
        return player.wanted;
    if (saysPlaying(player.values))
        return true;
    if (!player.interrupted.isValid())
        return false;
    qint64 patience = kBlink;
    if (const uint browser = browserOf(player.metadata)) {
        const QVariant page = player.metadata.value(QStringLiteral("xesam:url"));
        for (const Player &other : std::as_const(m_players)) {
            // it may be another page that plays there
            const QVariant there = other.metadata.value(QStringLiteral("xesam:url"));
            if (&other != &player && other.process == browser && saysPlaying(other.values) && (!there.isValid() || !page.isValid() || there == page))
                patience = kLoading;
        }
    }
    return player.interrupted.elapsed() < patience;
}

QList<const Players::Player *> Players::worthShowing() const
{
    // With the browser integration of KDE, a browser appears twice. The integration knows more and says whom it speaks for.
    QList<uint> doubled;
    for (const Player &player : std::as_const(m_players)) {
        if (const uint browser = browserOf(player.metadata))
            doubled += browser;
    }
    struct Entry { const Player *player; bool plays; };
    QList<Entry> entries;
    for (const Player &player : std::as_const(m_players)) {
        if (doubled.contains(player.process) && !browserOf(player.metadata))
            continue;
        // nothing opened yet
        if (player.values.value(QStringLiteral("PlaybackStatus")).toString() != QLatin1String("Stopped") || !player.metadata.value(QStringLiteral("xesam:title")).toString().isEmpty())
            entries.append({&player, plays(player)});
    }
    std::ranges::sort(entries, [](const Entry &a, const Entry &b) { return a.plays != b.plays ? a.plays : a.player->changed > b.player->changed; });
    QList<const Player *> list;
    for (const Entry &entry : std::as_const(entries))
        list += entry.player;
    return list;
}

void Players::updateNow()
{
    QSet<QString> used;
    for (Player &player : m_players) {
        used += artOf(player);
        chooseCover(player);
    }
    m_covers.removeIf([&used](const auto &it) { return !used.contains(it.key()); });
    m_fetching.intersect(used);

    QVariantMap now;
    if (const QList<const Player *> list = worthShowing(); !list.isEmpty()) {
        const Player &player = *list.first();
        now = {
            {QStringLiteral("name"), player.name}, {QStringLiteral("title"), titleOf(player.metadata)},
            {QStringLiteral("artist"), names(player.metadata.value(QStringLiteral("xesam:artist")))}, {QStringLiteral("playing"), plays(player)},
            {QStringLiteral("next"), player.values.value(QStringLiteral("CanGoNext")).toBool()}, {QStringLiteral("previous"), player.values.value(QStringLiteral("CanGoPrevious")).toBool()},
            {QStringLiteral("cover"), player.cover.id.isEmpty() ? QString() : dataUrl(player.cover.picture)}, {QStringLiteral("id"), player.service.mid(kPrefix.size())},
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
    const uint browser = browserOf(player->metadata);
    WindowLayer::bringForward(browser ? browser : player->process, player->program, this);
}

void Players::tell(Phone *phone)
{
    updateNow();
    if (!phone && !m_phones->anyConnected())
        return;
    QJsonArray players;
    QHash<QString, QByteArray> covers;
    for (const Player *player : worthShowing()) {
        const auto flag = [player](const char *key) { return player->values.value(QLatin1StringView(key)).toBool(); };
        const bool moves = saysPlaying(player->values), playing = plays(*player);
        QJsonObject entry{
            {QStringLiteral("id"), player->service.mid(kPrefix.size())}, {QStringLiteral("name"), player->name},
            {QStringLiteral("title"), titleOf(player->metadata)},
            {QStringLiteral("artist"), names(player->metadata.value(QStringLiteral("xesam:artist")))},
            {QStringLiteral("album"), player->metadata.value(QStringLiteral("xesam:album")).toString()}, {QStringLiteral("playing"), playing},
            {QStringLiteral("length"), player->metadata.value(QStringLiteral("mpris:length")).toLongLong() / 1000},
            {QStringLiteral("position"), player->position + (moves && player->since.isValid() ? player->since.elapsed() : 0)},
            {QStringLiteral("next"), flag("CanGoNext")}, {QStringLiteral("previous"), flag("CanGoPrevious")}, {QStringLiteral("seek"), flag("CanSeek")},
            {QStringLiteral("skip"), flag("CanSeek")},  // older versions know only "position"
        };
        if (playing && !moves)
            entry[QStringLiteral("waiting")] = true;
        if (!player->cover.id.isEmpty()) {
            entry[QStringLiteral("art")] = player->cover.id;
            covers[player->cover.id] = player->cover.picture;
        }
        if (const QUrl page(player->metadata.value(QStringLiteral("xesam:url")).toString()); page.scheme().startsWith(QLatin1String("http")) && !isHere(page))
            entry[QStringLiteral("url")] = page.toString();
        players.append(entry);
    }
    for (Phone *each : phone ? QList<Phone *>{phone} : m_phones->all()) {
        if (!each->connected())
            continue;
        // the cover goes first, so that the phone never has to show the piece without it
        QSet<QString> &sent = m_sent[each->hexId()];
        for (auto it = covers.cbegin(); it != covers.cend(); ++it) {
            if (!sent.contains(it.key()))
                each->send(QStringLiteral("cover"), {{QStringLiteral("art"), it.key()}}, it.value());
        }
        sent = QSet<QString>(covers.keyBegin(), covers.keyEnd());
        each->send(QStringLiteral("players"), {{QStringLiteral("players"), players}});
    }
}

// Browsers leave the cover out for a moment or give the same one another name. The one before stays until the next one is there.
void Players::chooseCover(Player &player)
{
    const QString art = artOf(player), title = titleOf(player.metadata);
    if (const auto found = m_covers.constFind(art); !art.isEmpty() && found != m_covers.constEnd()) {
        player.cover = *found;
        player.covered = title;
        player.bare.invalidate();
        return;
    }
    if (player.cover.id.isEmpty())
        return;
    const int longest = title == player.covered ? 3000 : art.isEmpty() ? 0 : 1500;
    if (!player.bare.isValid()) {
        player.bare.start();
        tellAgain(longest);
    }
    if (player.bare.elapsed() >= longest)
        player.cover = {};
}

void Players::keepCover(const QString &art, const QByteArray &data)
{
    const QByteArray source = QCryptographicHash::hash(data, QCryptographicHash::Sha1);
    if (const auto known = m_covers.constFind(art); known != m_covers.constEnd() && known->source == source)
        return;
    const QByteArray picture = smallCover(data);
    if (picture.isEmpty())
        return;
    m_covers[art] = {source, picture, QString::fromLatin1(QCryptographicHash::hash(picture, QCryptographicHash::Sha1).toHex())};
    m_soon.start();
}

void Players::fetchCover(const QString &art)
{
    const QUrl url(art);
    if (url.isLocalFile()) {
        // read each time: some browsers write the next cover into the same file
        QFile file(url.toLocalFile());
        if (file.open(QIODevice::ReadOnly))
            keepCover(art, file.read(20'000'000));
    } else if (url.scheme() == QLatin1String("data")) {
        keepCover(art, QByteArray::fromBase64(art.section(u',', 1).toLatin1()));
    } else if (url.scheme() == QLatin1String("https") && !m_covers.contains(art) && !m_fetching.contains(art) && m_phones->anyConnected()) {
        // over https, so that nothing leaves this PC in the open
        m_fetching += art;
        if (!m_network)
            m_network = new QNetworkAccessManager(this);
        QNetworkRequest request(url);
        request.setTransferTimeout(8000);
        QNetworkReply *reply = m_network->get(request);
        connect(reply, &QNetworkReply::downloadProgress, reply, [reply](qint64 now) {
            if (now > 20'000'000)
                reply->abort();
        });
        connect(reply, &QNetworkReply::finished, this, [this, reply, art] {
            reply->deleteLater();
            if (reply->error() == QNetworkReply::NoError)
                keepCover(art, reply->readAll());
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
        want(*found, !plays(*found));
        call(found->service, QStringLiteral("PlayPause"));
    } else if (action == QLatin1String("next")) {
        call(found->service, QStringLiteral("Next"));
    } else if (action == QLatin1String("previous")) {
        call(found->service, QStringLiteral("Previous"));
    } else if (action == QLatin1String("stop")) {
        want(*found, false);
        call(found->service, QStringLiteral("Stop"));
    } else if (action == QLatin1String("position")) {
        const qint64 wanted = message.body[QStringLiteral("value")].toInteger();
        const QVariant track = found->metadata.value(QStringLiteral("mpris:trackid"));
        // some players write the name of the piece as a plain text
        const QDBusObjectPath path = track.canConvert<QDBusObjectPath>() ? track.value<QDBusObjectPath>() : QDBusObjectPath(track.toString());
        if (!path.path().isEmpty()) {
            call(found->service, QStringLiteral("SetPosition"), {QVariant::fromValue(path), QVariant::fromValue<qlonglong>(wanted * 1000)});
        } else {
            const qint64 now = found->position + (saysPlaying(found->values) ? found->since.elapsed() : 0);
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

void Players::want(Player &player, bool playing)
{
    player.wanted = playing;
    player.asked.start();
    // while it waits for the network, the player calls itself paused already and may not say anything any more
    if (!playing)
        player.interrupted.invalidate();
    m_soon.start();
    tellAgain(kSettling);
}

void Players::tellAgain(int later)
{
    QTimer::singleShot(later + 20, &m_soon, qOverload<>(&QTimer::start));
}

void Players::pauseOne(Player &player)
{
    want(player, false);
    call(player.service, QStringLiteral("Pause"));
}

void Players::pause()
{
    for (Player &player : m_players) {
        if (plays(player))
            pauseOne(player);
    }
}

void Players::hold(const QString &phone, bool on)
{
    if (on)
        m_calling.insert(phone);
    else if (!m_calling.remove(phone) || !m_calling.isEmpty())
        return;
    if (on) {
        for (Player &player : m_players) {
            if (!plays(player) || m_held.contains(player.service))
                continue;
            m_held += player.service;
            pauseOne(player);
        }
        return;
    }
    for (const QString &service : std::exchange(m_held, {})) {
        if (m_players.contains(service))
            call(service, QStringLiteral("Play"));
    }
}

}  // namespace symbolon
