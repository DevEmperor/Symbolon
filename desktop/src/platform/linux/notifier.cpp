#include "notifier.h"

#include <QDBusArgument>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusMetaType>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusServiceWatcher>

#include <utility>

namespace symbolon {

namespace {
const auto kService = QStringLiteral("org.freedesktop.Notifications");
const auto kPath = QStringLiteral("/org/freedesktop/Notifications");
constexpr int kVisible = 4000;  // milliseconds a notification is on the screen at least

struct ImageData {
    QImage image;
};

QDBusArgument &operator<<(QDBusArgument &argument, const ImageData &data)
{
    const QImage &image = data.image;
    argument.beginStructure();
    argument << image.width() << image.height() << static_cast<int>(image.bytesPerLine()) << true << 8 << 4
             << QByteArray::fromRawData(reinterpret_cast<const char *>(image.constBits()), image.sizeInBytes());
    argument.endStructure();
    return argument;
}

const QDBusArgument &operator>>(const QDBusArgument &argument, ImageData &) { return argument; }

QDBusMessage call(const QString &method) { return QDBusMessage::createMethodCall(kService, kPath, kService, method); }
}  // namespace
}  // namespace symbolon

Q_DECLARE_METATYPE(symbolon::ImageData)

namespace symbolon {

Notifier::Notifier(QObject *parent) : QObject(parent)
{
    qDBusRegisterMetaType<ImageData>();
    QDBusConnection bus = QDBusConnection::sessionBus();
    bus.connect(kService, kPath, kService, QStringLiteral("ActionInvoked"), this, SLOT(actionInvoked(uint, QString)));
    bus.connect(kService, kPath, kService, QStringLiteral("NotificationReplied"), this, SLOT(replied(uint, QString)));
    bus.connect(kService, kPath, kService, QStringLiteral("NotificationClosed"), this, SLOT(closed(uint, uint)));
    bus.connect(kService, kPath, kService, QStringLiteral("ActivationToken"), this, SLOT(activationToken(uint, QString)));
    askWhatItCan();
    // the desktop may start later than this program, or start again
    auto *service = new QDBusServiceWatcher(kService, bus, QDBusServiceWatcher::WatchForRegistration, this);
    connect(service, &QDBusServiceWatcher::serviceRegistered, this, [this] {
        askWhatItCan();
        // its numbers begin anew, and what was on the screen is gone
        const auto before = std::exchange(m_shown, {});
        for (auto it = before.begin(); it != before.end(); ++it) {
            if (it->note.stays)
                show(it->note);
        }
    });
}

void Notifier::askWhatItCan()
{
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call(QStringLiteral("GetCapabilities")), 5000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher] {
        const QDBusPendingReply<QStringList> reply = *watcher;
        if (reply.isValid())
            m_capabilities = reply.value();
        watcher->deleteLater();
    });
}

void Notifier::show(const Note &note)
{
    Shown &shown = m_shown[note.id];
    shown.note = note;
    shown.closeWhenShown = false;
    if (shown.faded || (!note.stays && shown.since.isValid() && shown.since.hasExpired(kVisible))) {
        // Plasma keeps it in its list without a word, and would only change it there
        withdraw(std::exchange(shown.number, 0));
        shown.faded = false;
    }
    shown.since.start();
    send(note.id);
}

void Notifier::update(const Note &note)
{
    const auto found = m_shown.find(note.id);
    if (found == m_shown.end() || found->closeWhenShown || (found->faded && !m_capabilities.contains(QStringLiteral("persistence"))))
        return;
    found->note = note;
    send(note.id);
}

void Notifier::send(const QString &id)
{
    Shown &shown = m_shown[id];
    if (shown.waiting) {
        shown.changed = true;
        return;
    }
    shown.waiting = true;
    const Note &note = shown.note;

    QStringList actions;
    if (!note.replyHint.isEmpty() && canReply())
        actions << QStringLiteral("inline-reply") << (note.replyLabel.isEmpty() ? tr("Reply") : note.replyLabel);
    for (const auto &[key, label] : note.actions)
        actions << key << label;

    QVariantMap hints{
        {QStringLiteral("desktop-entry"), QStringLiteral("net.devemperor.Symbolon")},
        {QStringLiteral("urgency"), QVariant::fromValue(static_cast<uchar>(note.urgent ? 2 : 1))},
        // so that Symbolon does not send it back to the phone
        {QStringLiteral("x-symbolon"), true},
    };
    if (note.transient)
        hints[QStringLiteral("transient")] = true;
    if (!note.replyHint.isEmpty() && canReply())
        hints[QStringLiteral("x-kde-reply-placeholder-text")] = note.replyHint;
    if (!note.origin.isEmpty()) {
        hints[QStringLiteral("x-kde-display-appname")] = note.app;
        hints[QStringLiteral("x-kde-origin-name")] = note.origin;
    }
    if (!note.image.isNull()) {
        const QImage small = note.image.width() > 256 || note.image.height() > 256
            ? note.image.scaled(256, 256, Qt::KeepAspectRatio, Qt::SmoothTransformation) : note.image;
        hints[QStringLiteral("image-data")] = QVariant::fromValue(ImageData{small.convertToFormat(QImage::Format_RGBA8888)});
    }
    const QString body = m_capabilities.contains(QStringLiteral("body-markup")) ? note.body.toHtmlEscaped() : note.body;

    QDBusMessage message = call(QStringLiteral("Notify"));
    message << note.app << shown.number << note.icon << note.title << body << actions << hints << (note.stays ? 0 : -1);
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(message, 5000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, id] {
        const QDBusPendingReply<uint> reply = *watcher;
        watcher->deleteLater();
        const auto found = m_shown.find(id);
        if (found == m_shown.end())
            return;
        found->waiting = false;
        if (reply.isValid())
            found->number = reply.value();
        if (found->closeWhenShown)
            close(id);
        else if (std::exchange(found->changed, false))
            send(id);
        else if (!reply.isValid())
            m_shown.erase(found);
    });
}

void Notifier::close(const QString &id)
{
    const auto found = m_shown.find(id);
    if (found == m_shown.end())
        return;
    if (found->waiting) {
        found->closeWhenShown = true;
        return;
    }
    withdraw(found->number);
    m_shown.erase(found);
}

void Notifier::withdraw(uint number)
{
    if (number == 0)
        return;
    QDBusMessage message = call(QStringLiteral("CloseNotification"));
    message << number;
    QDBusConnection::sessionBus().asyncCall(message);
}

QString Notifier::idOf(uint number) const
{
    for (auto it = m_shown.begin(); it != m_shown.end(); ++it) {
        if (it->number == number)
            return it.key();
    }
    return {};
}

void Notifier::actionInvoked(uint number, const QString &action)
{
    const QString id = idOf(number);
    if (id.isEmpty() || action == QLatin1String("inline-reply"))
        return;
    if (const auto activated = m_shown[id].note.activated)
        activated(action, {});
}

void Notifier::replied(uint number, const QString &text)
{
    const QString id = idOf(number);
    if (id.isEmpty())
        return;
    if (const auto activated = m_shown[id].note.activated)
        activated(QStringLiteral("reply"), text);
}

void Notifier::closed(uint number, uint reason)
{
    const QString id = idOf(number);
    if (id.isEmpty())
        return;
    if (reason == 1) {
        // Gone from the screen, but some desktops keep it in a list where it can still be answered.
        m_shown[id].note.image = {};
        m_shown[id].faded = true;
        return;
    }
    if (m_shown[id].waiting) {
        // a new one is on its way already
        m_shown[id].number = 0;
        return;
    }
    const Shown shown = m_shown.take(id);
    if (reason == 2 && shown.note.dismissed)
        shown.note.dismissed();
}

// Without it, Wayland does not let the window come to the front after a click on the notification.
void Notifier::activationToken(uint number, const QString &token)
{
    if (!idOf(number).isEmpty())
        qputenv("XDG_ACTIVATION_TOKEN", token.toUtf8());
}

}  // namespace symbolon
