#include "pcstatus.h"

#include "notifier.h"
#include "power.h"
#include "screensource.h"

#include <QDateTime>
#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusReply>
#include <QGuiApplication>
#include <QScreen>
#include <QTimer>

#include <cmath>
#include <numbers>
#include <thread>
#include <vector>

#include <pulse/simple.h>

namespace symbolon {

namespace {
const auto kProperties = QStringLiteral("org.freedesktop.DBus.Properties");
const auto kLogin = QStringLiteral("org.freedesktop.login1");
const auto kPower = QStringLiteral("org.freedesktop.UPower");
const auto kBattery = QStringLiteral("/org/freedesktop/UPower/devices/DisplayDevice");
const auto kBatteryInterface = QStringLiteral("org.freedesktop.UPower.Device");

// Two bright notes, a pause, again; until `on` becomes false.
void playSignal(std::shared_ptr<std::atomic<bool>> on)
{
    constexpr int kRate = 44100;
    const pa_sample_spec format{PA_SAMPLE_S16LE, kRate, 1};
    pa_simple *out = pa_simple_new(nullptr, "Symbolon", PA_STREAM_PLAYBACK, nullptr, "Find this PC", &format, nullptr, nullptr, nullptr);
    if (!out)
        return;
    std::vector<int16_t> sound(kRate);
    for (int i = 0; i < kRate; ++i) {
        const double t = double(i) / kRate;
        const double part = std::fmod(t, 0.18);
        const bool silent = t > 0.72;
        const double envelope = silent ? 0 : std::min(1.0, part / 0.004) * std::exp(-part * 9);
        const double tone = int(t / 0.18) % 2 ? 1318.5 : 987.8;
        const double wave = std::sin(2 * std::numbers::pi * tone * t) + 0.35 * std::sin(4 * std::numbers::pi * tone * t);
        sound[static_cast<size_t>(i)] = static_cast<int16_t>(22000 * envelope * wave / 1.35);
    }
    while (*on) {
        for (size_t at = 0; at < sound.size() && *on; at += kRate / 10)
            pa_simple_write(out, sound.data() + at, std::min<size_t>(kRate / 10, sound.size() - at) * 2, nullptr);
    }
    pa_simple_flush(out, nullptr);
    pa_simple_free(out);
}
}  // namespace

PcStatus::PcStatus(const Services &services, Phones *phones, Power *power, QObject *parent)
    : QObject(parent), m_services(services), m_phones(phones), m_power(power)
{
    connect(phones, &Phones::connected, this, &PcStatus::send);
    connect(power, &Power::changed, this, &PcStatus::sendAll);
    connect(qGuiApp, &QGuiApplication::primaryScreenChanged, this, &PcStatus::sendAll);
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("allowBrowsing") || key == QLatin1String("allowScreen") || key == QLatin1String("allowCamera"))
            sendAll();
    });
    connect(phones, &Phones::received, this, [this](Phone *phone, const Message &message) {
        if (message.type() == QLatin1String("ring-pc"))
            ring(message.body[QStringLiteral("on")].toBool(), phone->name());
    });
    m_ringLimit.setSingleShot(true);
    m_ringLimit.setInterval(60'000);
    connect(&m_ringLimit, &QTimer::timeout, this, [this] { ring(false, {}); });
}

PcStatus::~PcStatus()
{
    if (m_ringing)
        *m_ringing = false;
}

void PcStatus::begin()
{
    QDBusConnection system = QDBusConnection::systemBus();
    if (system.isConnected() && !m_services.dryRun) {
        system.connect(kPower, kBattery, kProperties, QStringLiteral("PropertiesChanged"), this, SLOT(batteryChanged(QString, QVariantMap, QStringList)));
        QDBusMessage all = QDBusMessage::createMethodCall(kPower, kBattery, kProperties, QStringLiteral("GetAll"));
        all << kBatteryInterface;
        const QDBusReply<QVariantMap> battery = system.call(all, QDBus::Block, 1000);
        if (battery.isValid())
            batteryChanged(kBatteryInterface, battery.value(), {});

        QDBusInterface manager(kLogin, QStringLiteral("/org/freedesktop/login1"), kLogin + QStringLiteral(".Manager"), system);
        const QDBusReply<QDBusObjectPath> session = manager.call(QStringLiteral("GetSession"), qEnvironmentVariable("XDG_SESSION_ID", QStringLiteral("auto")));
        const QString path = session.isValid() ? session.value().path() : QStringLiteral("/org/freedesktop/login1/session/auto");
        system.connect(kLogin, path, kProperties, QStringLiteral("PropertiesChanged"), this, SLOT(sessionChanged(QString, QVariantMap, QStringList)));
        system.connect(kLogin, QStringLiteral("/org/freedesktop/login1"), kLogin + QStringLiteral(".Manager"), QStringLiteral("PrepareForSleep"),
                       this, SLOT(prepareForSleep(bool)));
    }
    // KDE, GNOME and others announce the lock screen here
    QDBusConnection session = QDBusConnection::sessionBus();
    session.connect(QString(), QStringLiteral("/ScreenSaver"), QStringLiteral("org.freedesktop.ScreenSaver"), QStringLiteral("ActiveChanged"), this, SLOT(screenLocked(bool)));
    session.connect(QString(), QStringLiteral("/org/freedesktop/ScreenSaver"), QStringLiteral("org.freedesktop.ScreenSaver"), QStringLiteral("ActiveChanged"), this, SLOT(screenLocked(bool)));
    session.connect(QString(), QStringLiteral("/org/gnome/ScreenSaver"), QStringLiteral("org.gnome.ScreenSaver"), QStringLiteral("ActiveChanged"), this, SLOT(screenLocked(bool)));
}

void PcStatus::batteryChanged(const QString &interface, const QVariantMap &values, const QStringList &)
{
    if (interface != kBatteryInterface)
        return;
    const auto before = std::tuple(m_hasBattery, m_level, m_charging);
    if (const QVariant present = values.value(QStringLiteral("IsPresent")); present.isValid())
        m_hasBattery = present.toBool();
    if (const QVariant level = values.value(QStringLiteral("Percentage")); level.isValid())
        m_level = qRound(level.toDouble());
    if (const QVariant state = values.value(QStringLiteral("State")); state.isValid())
        m_charging = state.toUInt() == 1 || state.toUInt() == 4 || state.toUInt() == 5;
    if (before != std::tuple(m_hasBattery, m_level, m_charging))
        sendAll();
}

void PcStatus::sessionChanged(const QString &interface, const QVariantMap &values, const QStringList &)
{
    if (const QVariant locked = values.value(QStringLiteral("LockedHint")); interface.endsWith(QLatin1String("login1.Session")) && locked.isValid())
        screenLocked(locked.toBool());
}

void PcStatus::screenLocked(bool locked)
{
    if (locked == m_locked)
        return;
    m_locked = locked;
    emit lockedChanged(locked);
    sendAll();
}

void PcStatus::prepareForSleep(bool sleeping)
{
    if (sleeping)
        emit fallsAsleep();
    else
        emit woke();
}

void PcStatus::sendAll()
{
    for (Phone *phone : m_phones->all())
        send(phone);
}

void PcStatus::send(Phone *phone)
{
    QJsonObject body{{QStringLiteral("locked"), m_locked}, {QStringLiteral("files"), m_services.settings->on("allowBrowsing")},
                     {QStringLiteral("camera"), m_services.settings->on("allowCamera") && ScreenSource::hasCamera(m_services.dryRun)},
                     {QStringLiteral("screen"), m_services.settings->on("allowScreen")},
                     {QStringLiteral("power"), m_power->abilities()}, {QStringLiteral("awake"), m_power->awake()}};
    if (m_hasBattery) {
        body[QStringLiteral("battery")] = m_level;
        body[QStringLiteral("charging")] = m_charging;
    }
    // the drawing tablet takes on its shape
    if (const QScreen *screen = QGuiApplication::primaryScreen()) {
        body[QStringLiteral("width")] = screen->size().width();
        body[QStringLiteral("height")] = screen->size().height();
    }
    // the clocks of the two need not agree, so it says how long it still takes
    if (const QVariantMap plan = m_power->planned(); !plan.isEmpty()) {
        body[QStringLiteral("plan")] = plan[QStringLiteral("action")].toString();
        body[QStringLiteral("planIn")] = std::max<qint64>(0, plan[QStringLiteral("at")].toLongLong() - QDateTime::currentMSecsSinceEpoch());
    }
    body[QStringLiteral("plans")] = m_power->plannable().join(u' ');
    phone->send(QStringLiteral("pc-status"), body);
}

void PcStatus::ring(bool on, const QString &phoneName)
{
    if (m_ringing)
        *m_ringing = false;
    m_ringing.reset();
    m_ringLimit.stop();
    if (on) {
        m_ringing = std::make_shared<std::atomic<bool>>(true);
        if (m_services.dryRun)
            m_services.note(QStringLiteral("ring"));
        else
            std::thread(playSignal, m_ringing).detach();
        m_ringLimit.start();
        m_services.notifier->show({.id = QStringLiteral("ring"),
                                   .title = tr("Here I am"),
                                   .body = tr("%1 is looking for this PC").arg(phoneName),
                                   .actions = {{QStringLiteral("stop"), tr("Stop the sound")}, {QStringLiteral("default"), tr("Stop the sound")}},
                                   .urgent = true,
                                   .stays = true,
                                   .activated = [this](const QString &, const QString &) { ring(false, {}); },
                                   .dismissed = [this] { ring(false, {}); }});
    } else {
        m_services.notifier->close(QStringLiteral("ring"));
    }
    m_phones->broadcast(QStringLiteral("pc-ringing"), {{QStringLiteral("on"), on}});
}

}  // namespace symbolon
