#include "power.h"

#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>

namespace symbolon {

namespace {
const auto kLogin = QStringLiteral("org.freedesktop.login1");
const auto kLoginPath = QStringLiteral("/org/freedesktop/login1");
const auto kManager = QStringLiteral("org.freedesktop.login1.Manager");
const auto kScreenSaver = QStringLiteral("org.freedesktop.ScreenSaver");
const auto kScreenSaverPath = QStringLiteral("/ScreenSaver");
const auto kPowerDevil = QStringLiteral("/component/org_kde_powerdevil");

QDBusMessage saver(const QString &method) { return QDBusMessage::createMethodCall(kScreenSaver, kScreenSaverPath, kScreenSaver, method); }
}  // namespace

Power::Power(const Services &services, Phones *phones, QObject *parent) : QObject(parent), m_services(services)
{
    connect(phones, &Phones::received, this, [this](Phone *, const Message &message) {
        // locking never does any harm
        if (const QString action = message.text("action"); message.type() == QLatin1String("pc-power") && (action == QLatin1String("lock") || abilities().split(u' ').contains(action)))
            act(action);
    });
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("allowPower") || key == QLatin1String("allowUnlock"))
            emit changed();
        else if (key == QLatin1String("keepAwake"))
            adjustAwake();
    });
}

void Power::begin()
{
    if (m_services.dryRun) {
        m_can = {QStringLiteral("sleep"), QStringLiteral("restart"), QStringLiteral("shutdown"), QStringLiteral("screen-off")};
        return;
    }
    ask(QStringLiteral("CanSuspend"), QStringLiteral("sleep"));
    ask(QStringLiteral("CanReboot"), QStringLiteral("restart"));
    ask(QStringLiteral("CanPowerOff"), QStringLiteral("shutdown"));
    // only KDE offers a way to switch off the screens that works everywhere
    QDBusMessage names = QDBusMessage::createMethodCall(QStringLiteral("org.kde.kglobalaccel"), kPowerDevil, QStringLiteral("org.kde.kglobalaccel.Component"), QStringLiteral("shortcutNames"));
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(names, 3000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher] {
        watcher->deleteLater();
        const QDBusPendingReply<QStringList> reply = *watcher;
        if (!reply.isError() && reply.value().contains(QStringLiteral("Turn Off Screen"))) {
            m_can += QStringLiteral("screen-off");
            emit changed();
        }
    });
}

void Power::ask(const QString &method, const QString &ability)
{
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::systemBus().asyncCall(QDBusMessage::createMethodCall(kLogin, kLoginPath, kManager, method), 3000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, ability] {
        watcher->deleteLater();
        const QDBusPendingReply<QString> reply = *watcher;
        if (!reply.isError() && reply.value() == QLatin1String("yes")) {
            m_can += ability;
            emit changed();
        }
    });
}

QString Power::abilities() const
{
    QStringList list = m_services.settings->on("allowPower") ? m_can : QStringList();
    if (m_services.settings->on("allowUnlock"))
        list += QStringLiteral("unlock");
    return list.join(u' ');
}

void Power::logind(const QString &method, const QVariantList &arguments)
{
    QDBusMessage call = QDBusMessage::createMethodCall(kLogin, kLoginPath, kManager, method);
    call.setArguments(arguments);
    QDBusConnection::systemBus().asyncCall(call);
}

void Power::act(const QString &action)
{
    if (m_services.dryRun)
        return m_services.note(QStringLiteral("power ") + action);
    if (action == QLatin1String("lock")) {
        QDBusConnection::sessionBus().asyncCall(saver(QStringLiteral("Lock")));
    } else if (action == QLatin1String("unlock")) {
        // the session this program belongs to
        QDBusMessage call = QDBusMessage::createMethodCall(kLogin, kLoginPath + QStringLiteral("/session/auto"), QStringLiteral("org.freedesktop.login1.Session"), QStringLiteral("Unlock"));
        QDBusConnection::systemBus().asyncCall(call);
    } else if (action == QLatin1String("screen-off")) {
        QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.kde.kglobalaccel"), kPowerDevil, QStringLiteral("org.kde.kglobalaccel.Component"), QStringLiteral("invokeShortcut"));
        call << QStringLiteral("Turn Off Screen");
        QDBusConnection::sessionBus().asyncCall(call);
    } else if (action == QLatin1String("sleep")) {
        logind(QStringLiteral("Suspend"), {false});
    } else if (const bool restart = action == QLatin1String("restart"); restart || action == QLatin1String("shutdown")) {
        // KDE ends the programs one by one, so that they can save what is open
        QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.kde.Shutdown"), QStringLiteral("/Shutdown"), QStringLiteral("org.kde.Shutdown"),
                                                           restart ? QStringLiteral("logoutAndReboot") : QStringLiteral("logoutAndShutdown"));
        auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call, 5000), this);
        connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, restart] {
            watcher->deleteLater();
            const auto kind = watcher->error().type();
            if (watcher->isError() && (kind == QDBusError::ServiceUnknown || kind == QDBusError::UnknownObject || kind == QDBusError::UnknownMethod))
                logind(restart ? QStringLiteral("Reboot") : QStringLiteral("PowerOff"), {false});
        });
    }
}

void Power::setSteering(bool steering)
{
    m_steering = steering;
    adjustAwake();
}

void Power::adjustAwake()
{
    const bool wanted = m_steering && m_services.settings->on("keepAwake");
    if (wanted == m_inhibiting)
        return;
    m_inhibiting = wanted;
    if (!wanted) {
        if (m_inhibition) {
            QDBusMessage call = saver(QStringLiteral("UnInhibit"));
            call << std::exchange(m_inhibition, 0);
            QDBusConnection::sessionBus().asyncCall(call);
            emit changed();
        }
        return;
    }
    QDBusMessage call = saver(QStringLiteral("Inhibit"));
    call << QStringLiteral("Symbolon") << tr("A phone is steering this PC");
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call, 3000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher] {
        watcher->deleteLater();
        const QDBusPendingReply<uint> reply = *watcher;
        if (reply.isError())
            return;
        m_inhibition = reply.value();
        if (!m_inhibiting) {
            // it was over before the answer came
            m_inhibiting = true;
            adjustAwake();
        }
        emit changed();
    });
}

}  // namespace symbolon
