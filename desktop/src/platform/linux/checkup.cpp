#include "checkup.h"

#include "clipboard.h"
#include "installation.h"
#include "speedtest.h"
#include "systemparts.h"

#include <QCoreApplication>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusVariant>
#include <QFile>
#include <QNetworkInterface>
#include <QPointer>
#include <QProcess>
#include <QRegularExpression>
#include <QStandardPaths>

#include <algorithm>

#include <unistd.h>

namespace symbolon {

namespace {
// Only from addresses of private networks
const QStringList kNear = {QStringLiteral("192.168.0.0/16"), QStringLiteral("10.0.0.0/8"), QStringLiteral("172.16.0.0/12")};

QString vpn()
{
    static const QRegularExpression names(QStringLiteral("^(tun|tap|wg|ppp|zt|tailscale|nordlynx|nordtun|proton|mullvad|ipsec|vpn)"));
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        if (interface.flags() & QNetworkInterface::IsRunning && names.match(interface.name()).hasMatch() && !interface.addressEntries().isEmpty())
            return interface.name();
    }
    return {};
}

bool ufwIsOn()
{
    QFile file(QStringLiteral("/etc/ufw/ufw.conf"));
    static const QRegularExpression on(QStringLiteral("^ENABLED=yes"), QRegularExpression::MultilineOption);
    return file.open(QIODevice::ReadOnly) && on.match(QString::fromUtf8(file.readAll())).hasMatch();
}
}  // namespace

Checkup::Checkup(const Services &services, Phones *phones, Around around, QObject *parent) : QObject(parent), m_services(services), m_phones(phones), m_around(std::move(around))
{
    connect(phones, &Phones::connected, this, [this] { m_reached = true; });
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key != QLatin1String("quickShare") && key != QLatin1String("localSend"))
            return;
        m_opened = false;  // but not yet for this one
        emit changed();
    });
}

void Checkup::put(int place, const QString &id, State state, const QString &title, const QString &text, const QString &action)
{
    const QVariantMap entry{{QStringLiteral("id"), id}, {QStringLiteral("place"), place}, {QStringLiteral("state"), state == State::Good ? QStringLiteral("good") : state == State::Warning ? QStringLiteral("warning") : QStringLiteral("bad")},
                            {QStringLiteral("title"), title}, {QStringLiteral("text"), text}, {QStringLiteral("action"), action}};
    m_list.removeIf([&id](const QVariant &value) { return value.toMap()[QStringLiteral("id")].toString() == id; });
    const auto at = std::ranges::find_if(m_list, [place](const QVariant &value) { return value.toMap()[QStringLiteral("place")].toInt() > place; });
    m_list.insert(at, entry);
    emit changed();
}

void Checkup::look()
{
    ++m_round;
    m_waiting = 0;
    m_list.clear();
    const QStringList addresses = m_around.addresses();
    if (addresses.isEmpty())
        put(0, QStringLiteral("network"), State::Bad, tr("No network"), tr("This PC is not in a Wi-Fi and has no cable"));
    else
        put(0, QStringLiteral("network"), State::Good, tr("Network"), tr("This PC is at %1").arg(addresses.first()));
    if (const QString error = m_around.error(); error.isEmpty())
        put(1, QStringLiteral("port"), State::Good, tr("Ready for phones"), tr("Symbolon listens on port %1").arg(m_around.port));
    else
        put(1, QStringLiteral("port"), State::Bad, tr("Phones cannot connect"), error);

    if (m_services.dryRun) {
        // the real desktop is none of the tests' business
        m_firewall = QStringLiteral("ufw");
        put(2, QStringLiteral("firewall"), State::Warning, tr("A firewall is on"), tr("It may keep phones away. Let Symbolon through for devices in your own network."), QStringLiteral("firewall"));
        put(4, QStringLiteral("mouse"), State::Good, tr("Mouse and keyboard"), tr("The phone can move the mouse and type"));
        return;
    }
    if (ufwIsOn()) {
        foundFirewall(QStringLiteral("ufw"));
    } else {
        ++m_waiting;
        auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::systemBus().asyncCall(
            QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.DBus"), QStringLiteral("/org/freedesktop/DBus"), QStringLiteral("org.freedesktop.DBus"), QStringLiteral("NameHasOwner"))
                << QStringLiteral("org.fedoraproject.FirewallD1"), 2000), this);
        connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, round = m_round] {
            watcher->deleteLater();
            if (round != m_round)
                return;
            --m_waiting;
            const QDBusPendingReply<bool> reply = *watcher;
            foundFirewall(!reply.isError() && reply.value() ? QStringLiteral("firewalld") : QString());
        });
    }
    if (const QString name = vpn(); !name.isEmpty())
        put(3, QStringLiteral("vpn"), State::Warning, tr("A VPN is on"), tr("%1 may lead the connection past the phone. If the two do not find each other, allow local networks in the VPN or switch it off.").arg(name));
    lookAtMouse();
    askDesktop();
}

void Checkup::lookAtMouse(const QString &problem)
{
    if (SystemParts::mouseAllowed())
        return put(4, QStringLiteral("mouse"), State::Good, tr("Mouse and keyboard"), tr("The phone can move the mouse and type"));
    if (!problem.isEmpty())
        return put(4, QStringLiteral("mouse"), State::Bad, tr("Mouse and keyboard do not work"), problem, QStringLiteral("mouse"));
    if (Installation::portable() && SystemParts::canAsk())
        return put(4, QStringLiteral("mouse"), State::Bad, tr("The phone cannot move the mouse yet"), tr("This PC has to allow it once. It asks for your password."), QStringLiteral("mouse"));
    put(4, QStringLiteral("mouse"), State::Bad, tr("Mouse and keyboard do not work"),
        QFile::exists(QStringLiteral("/dev/uinput")) ? tr("This user may not use /dev/uinput yet. After installing Symbolon, log out and in once.")
                                                     : tr("The kernel module “uinput” is missing. “sudo modprobe uinput” loads it"));
}

void Checkup::allowMouse()
{
    if (m_services.dryRun)
        return m_services.note(QStringLiteral("allow mouse"));
    if (SystemParts::mouseAllowed())
        return lookAtMouse();
    SystemParts::run(SystemParts::allowMouse(), [self = QPointer(this)](bool done, const QString &problem) {
        if (self)
            self->lookAtMouse(done && !SystemParts::mouseAllowed() ? tr("It counts after the next start of this PC") : problem);
    });
}

void Checkup::foundFirewall(const QString &name)
{
    m_firewall = name;
    if (name.isEmpty())
        put(2, QStringLiteral("firewall"), State::Good, tr("Firewall"), tr("No firewall is in the way"));
    else if (m_reached)
        put(2, QStringLiteral("firewall"), State::Good, tr("Firewall"), tr("%1 lets phones through").arg(name));
    else
        put(2, QStringLiteral("firewall"), State::Warning, tr("A firewall is on"), tr("%1 may keep phones away. Let Symbolon through for devices in your own network.").arg(name), QStringLiteral("firewall"));
}

// The rest of the list comes with the answers.
void Checkup::askDesktop()
{
    const auto ask = [this](const QDBusMessage &message, const std::function<void(const QDBusMessage &)> &then) {
        ++m_waiting;
        auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(message, 3000), this);
        connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, then, round = m_round] {
            watcher->deleteLater();
            if (round != m_round)
                return;
            --m_waiting;
            then(watcher->reply());
        });
    };
    QDBusMessage portal = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.portal.Desktop"), QStringLiteral("/org/freedesktop/portal/desktop"), QStringLiteral("org.freedesktop.DBus.Properties"), QStringLiteral("Get"));
    portal << QStringLiteral("org.freedesktop.portal.ScreenCast") << QStringLiteral("AvailableSourceTypes");
    ask(portal, [this](const QDBusMessage &reply) {
        const uint sources = reply.type() == QDBusMessage::ReplyMessage ? reply.arguments().value(0).value<QDBusVariant>().variant().toUInt() : 0;
        if (sources & 1)
            put(5, QStringLiteral("screen"), State::Good, tr("Screen on the phone"), tr("The desktop can share the screen of this PC"));
        else
            put(5, QStringLiteral("screen"), State::Warning, tr("The screen cannot be shown on the phone"), tr("The desktop has no portal for sharing the screen. The package is called xdg-desktop-portal, together with the one for your desktop."));
    });
    if (const QString folder = qEnvironmentVariable("XDG_RUNTIME_DIR"); QFile::exists(folder + QStringLiteral("/pipewire-0")))
        put(6, QStringLiteral("sound"), State::Good, tr("Sound and camera"), tr("PipeWire is running"));
    else
        put(6, QStringLiteral("sound"), State::Warning, tr("No sound and no camera"), tr("PipeWire is not running. It is needed for the sound of the phone, its microphone and its camera."));
    QDBusMessage notes = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.Notifications"), QStringLiteral("/org/freedesktop/Notifications"), QStringLiteral("org.freedesktop.Notifications"), QStringLiteral("GetServerInformation"));
    ask(notes, [this](const QDBusMessage &reply) {
        if (reply.type() == QDBusMessage::ReplyMessage)
            put(7, QStringLiteral("notifications"), State::Good, tr("Pop-ups"), tr("%1 shows the notifications").arg(reply.arguments().value(0).toString()));
        else
            put(7, QStringLiteral("notifications"), State::Warning, tr("No pop-ups"), tr("Nothing on this desktop shows notifications. They only appear in the window of Symbolon."));
    });
    if (!qEnvironmentVariableIsEmpty("WAYLAND_DISPLAY") && !Clipboard::waylandOffersIt() && qEnvironmentVariableIsEmpty("DISPLAY"))
        put(8, QStringLiteral("clipboard"), State::Warning, tr("The clipboard is only sent by hand"), tr("This desktop hides it from programs in the background"));
}

void Checkup::openFirewall(bool sharing)
{
    QStringList lines;
    QStringList ports{QString::number(m_around.port)};
    if (sharing)
        ports += QStringLiteral("5353");
    if (m_services.settings->on("quickShare"))
        ports += QString::number(kPort + 1);
    if (m_services.settings->on("localSend"))
        ports += QStringLiteral("53317");
    const bool firewalld = m_firewall == QLatin1String("firewalld");
    for (const QString &port : std::as_const(ports)) {
        for (const QString &network : kNear) {
            if (!firewalld) {
                lines += QStringLiteral("ufw allow from %1 to any port %2 comment Symbolon").arg(network, port);
                continue;
            }
            for (const char *protocol : {"tcp", "udp"})
                lines += QStringLiteral("firewall-cmd --permanent --add-rich-rule='rule family=ipv4 source address=%1 port port=%2 protocol=%3 accept'").arg(network, port, QLatin1String(protocol));
        }
    }
    if (firewalld)
        lines += QStringLiteral("firewall-cmd --reload");
    const QString script = lines.join(QStringLiteral(" && "));
    if (m_services.dryRun) {
        m_opened = true;
        emit changed();
        return m_services.note(QStringLiteral("firewall ") + script);
    }
    if (QStandardPaths::findExecutable(QStringLiteral("pkexec")).isEmpty())
        return put(2, QStringLiteral("firewall"), State::Warning, tr("A firewall is on"), tr("As an administrator, run: %1").arg(script));
    auto *process = new QProcess(this);
    connect(process, &QProcess::finished, this, [this, process](int code) {
        process->deleteLater();
        m_opened = code == 0;
        const QString said = QString::fromUtf8(process->readAllStandardError()).trimmed().left(300);
        if (code == 0)
            put(2, QStringLiteral("firewall"), State::Good, tr("Firewall"), tr("%1 lets phones from your own network through").arg(m_firewall));
        else if (!SystemParts::declined(code, said))
            put(2, QStringLiteral("firewall"), State::Bad, tr("The firewall could not be changed"), said, QStringLiteral("firewall"));
    });
    process->start(QStringLiteral("pkexec"), {QStringLiteral("/bin/sh"), QStringLiteral("-c"), script});
}

void Checkup::measure()
{
    Phone *phone = m_around.phone();
    if (!phone || !phone->connected() || m_speed[QStringLiteral("state")].toString() == QLatin1String("measuring"))
        return;
    const auto tell = [self = QPointer(this)](const QVariantMap &speed) {
        QMetaObject::invokeMethod(qApp, [self, speed] {
            if (!self)
                return;
            self->m_speed = speed;
            emit self->speedChanged();
        });
    };
    m_speed = {{QStringLiteral("state"), QStringLiteral("measuring")}};
    emit speedChanged();
    m_services.channel->openStream(
        phone->id(),
        [tell](SecureSocket &socket) {
            const Speed speed = socket.writeMessage({{{QStringLiteral("kind"), QStringLiteral("speed")}}, {}}) ? measureSpeed(socket) : Speed();
            if (speed.complete)
                tell({{QStringLiteral("state"), QStringLiteral("done")}, {QStringLiteral("delay"), speed.delay}, {QStringLiteral("out"), speed.sending}, {QStringLiteral("in"), speed.receiving}});
            else
                tell({{QStringLiteral("state"), QStringLiteral("failed")}});
        },
        [tell] { tell({{QStringLiteral("state"), QStringLiteral("failed")}}); });
}

}  // namespace symbolon
