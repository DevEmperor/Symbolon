#include "power.h"

#include "notifier.h"

#include <QDateTime>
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
        if (message.type() != QLatin1String("pc-power"))
            return;
        const QString action = message.text("action");
        // neither does locking any harm, nor quiet
        const bool allowed = action == QLatin1String("lock") || abilities().split(u' ').contains(action);
        if (!message.body.contains(QStringLiteral("minutes"))) {
            if (allowed)
                act(action);
        } else if (const int minutes = message.body[QStringLiteral("minutes")].toInt(); minutes <= 0 || allowed || action == QLatin1String("pause")) {
            plan(action, minutes);
        }
    });
    connect(&m_planned, &QTimer::timeout, this, &Power::lookAtPlan);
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

QStringList Power::plannable() const
{
    QStringList list{QStringLiteral("pause"), QStringLiteral("lock")};
    for (const char *action : {"screen-off", "sleep", "shutdown"}) {
        if (can(QLatin1String(action)))
            list += QLatin1String(action);
    }
    return list;
}

void Power::plan(const QString &action, int minutes)
{
    m_services.notifier->close(QStringLiteral("plan"));
    m_warned = false;
    m_planned.stop();
    if (minutes <= 0) {
        m_plan.clear();
    } else if (plannable().contains(action)) {
        // tests do not wait for minutes
        m_plan = {{QStringLiteral("action"), action}, {QStringLiteral("at"), QDateTime::currentMSecsSinceEpoch() + std::min(minutes, 24 * 60) * (m_services.dryRun ? 600 : 60'000)}};
        m_planned.start(m_services.dryRun ? 50 : 1000);
    }
    emit changed();
}

void Power::lookAtPlan()
{
    // the clock on the wall counts, also after standby. What should have happened long ago does not surprise anybody then
    const qint64 left = m_plan[QStringLiteral("at")].toLongLong() - QDateTime::currentMSecsSinceEpoch();
    const QString action = m_plan[QStringLiteral("action")].toString();
    if (left > 0) {
        const bool harsh = action == QLatin1String("sleep") || action == QLatin1String("shutdown");
        if (!m_warned && harsh && left <= (m_services.dryRun ? 300 : 60'000)) {
            m_warned = true;
            m_services.notifier->show({.id = QStringLiteral("plan"),
                                       .title = action == QLatin1String("sleep") ? tr("This PC goes to sleep in a minute") : tr("This PC switches off in a minute"),
                                       .body = tr("The sleep timer is running out"),
                                       .actions = {{QStringLiteral("cancel"), tr("Cancel")}, {QStringLiteral("later"), tr("15 minutes more")}},
                                       .urgent = true,
                                       .stays = true,
                                       .activated = [this, action](const QString &key, const QString &) { plan(action, key == QLatin1String("later") ? 15 : 0); }});
        }
        return;
    }
    plan({}, 0);
    if (left < -120'000)
        return;
    if (action == QLatin1String("pause"))
        emit pauseWanted();
    else
        act(action);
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
