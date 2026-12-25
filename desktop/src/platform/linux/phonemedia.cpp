#include "phonemedia.h"

#include <QCryptographicHash>
#include <QDBusMessage>
#include <QDir>
#include <QFile>
#include <QStandardPaths>
#include <QUrl>

namespace symbolon {

namespace {
const auto kObject = QStringLiteral("/org/mpris/MediaPlayer2");
const auto kPlayer = QStringLiteral("org.mpris.MediaPlayer2.Player");
}  // namespace

QVariantMap MprisPlayer::metadata() const
{
    QVariantMap data{
        {QStringLiteral("mpris:trackid"), QVariant::fromValue(QDBusObjectPath(QStringLiteral("/net/devemperor/Symbolon/phone")))},
        {QStringLiteral("xesam:title"), m_media->title().isEmpty() ? m_media->app() : m_media->title()},
        {QStringLiteral("xesam:artist"), QStringList(m_media->artist())},
        {QStringLiteral("xesam:album"), m_media->album()},
    };
    if (m_media->length() > 0)
        data[QStringLiteral("mpris:length")] = m_media->length() * 1000;
    if (!m_media->cover().isEmpty())
        data[QStringLiteral("mpris:artUrl")] = m_media->cover();
    return data;
}

QVariantMap MprisPlayer::all() const
{
    return {
        {QStringLiteral("PlaybackStatus"), status()}, {QStringLiteral("Metadata"), metadata()}, {QStringLiteral("Volume"), volume()},
        {QStringLiteral("CanGoNext"), canGoNext()}, {QStringLiteral("CanGoPrevious"), canGoPrevious()}, {QStringLiteral("CanSeek"), canSeek()},
    };
}

PhoneMedia::PhoneMedia(Phone *phone) : Feature(phone)
{
    connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("phoneMedia"))
            publish();
    });
}

PhoneMedia::~PhoneMedia()
{
    m_body = {};
    publish();
    if (!m_cover.isEmpty())
        QFile::remove(m_cover);
}

QString PhoneMedia::cover() const { return m_cover.isEmpty() ? QString() : QUrl::fromLocalFile(m_cover).toString(); }

qint64 PhoneMedia::position() const
{
    const qint64 start = m_body[QStringLiteral("position")].toInteger();
    const qint64 now = playing() && m_since.isValid() ? start + m_since.elapsed() : start;
    return length() > 0 ? std::min(now, length()) : now;
}

void PhoneMedia::act(const QString &action, qint64 value)
{
    send(QStringLiteral("phone-media-action"), {{QStringLiteral("action"), action}, {QStringLiteral("value"), value}});
    // the phone answers a little later, and the next jump may begin before that
    if (action == QLatin1String("position") && active()) {
        m_body[QStringLiteral("position")] = value;
        m_since.start();
        if (m_player)
            emit m_player->findChild<MprisPlayer *>()->Seeked(value * 1000);
    }
}

void PhoneMedia::disconnected()
{
    m_body = {};
    publish();
    emit changed();
}

bool PhoneMedia::received(const Message &message)
{
    if (message.type() != QLatin1String("phone-media"))
        return false;
    m_expected = position();
    m_body = message.body;
    m_body.remove(QStringLiteral("type"));
    m_since.start();
    keepCover(message.blob);
    publish();
    emit changed();
    return true;
}

void PhoneMedia::keepCover(const QByteArray &picture)
{
    QString path;
    if (!picture.isEmpty()) {
        const QString folder = QStandardPaths::writableLocation(QStandardPaths::RuntimeLocation) + QStringLiteral("/symbolon");
        // a name of its own for each picture, otherwise the desktop shows the old one
        const QByteArray hash = QCryptographicHash::hash(picture + m_phone->hexId().toLatin1(), QCryptographicHash::Sha256).toHex().left(24);
        path = folder + QStringLiteral("/cover-") + QString::fromLatin1(hash) + QStringLiteral(".jpg");
        if (path != m_cover) {
            QDir().mkpath(folder);
            QFile file(path);
            if (!file.open(QIODevice::WriteOnly) || file.write(picture) != picture.size())
                path.clear();
        }
    }
    if (path != m_cover && !m_cover.isEmpty())
        QFile::remove(m_cover);
    m_cover = path;
}

void PhoneMedia::publish()
{
    // every phone is a player of its own, and the place of the object is fixed, so each needs its own line to the bus
    const QString line = QStringLiteral("symbolon-") + m_phone->hexId();
    const QString name = QStringLiteral("org.mpris.MediaPlayer2.symbolon.p") + m_phone->hexId().left(8);
    if (!active() || !m_services.settings->on("phoneMedia")) {
        if (m_player) {
            m_player.reset();
            m_published.clear();
            QDBusConnection::disconnectFromBus(line);
        }
        return;
    }
    if (!m_player) {
        QDBusConnection bus = QDBusConnection::connectToBus(QDBusConnection::SessionBus, line);
        m_player = std::make_unique<QObject>();
        new MprisRoot(m_player.get(), this);
        new MprisPlayer(m_player.get(), this);
        bus.registerObject(kObject, m_player.get());
        bus.registerService(name);
    }
    auto *player = m_player->findChild<MprisPlayer *>();
    const QVariantMap now = player->all();
    QVariantMap changes;
    for (auto it = now.begin(); it != now.end(); ++it) {
        if (m_published.value(it.key()) != it.value())
            changes[it.key()] = it.value();
    }
    m_published = now;
    if (!changes.isEmpty()) {
        QDBusMessage signal = QDBusMessage::createSignal(kObject, QStringLiteral("org.freedesktop.DBus.Properties"), QStringLiteral("PropertiesChanged"));
        signal << kPlayer << changes << QStringList();
        QDBusConnection(line).send(signal);
    }
    if (std::abs(position() - m_expected) > 1500)
        emit player->Seeked(position() * 1000);
}

}  // namespace symbolon
