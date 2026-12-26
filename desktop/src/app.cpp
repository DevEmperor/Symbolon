#include "app.h"

#include "appcast.h"
#include "appentries.h"
#include "checkup.h"
#include "commands.h"
#include "desktop.h"
#include "dialogs.h"
#include "dolphin.h"
#include "engine.h"
#include "far.h"
#include "foldersync.h"
#include "glide.h"
#include "installation.h"
#include "laser.h"
#include "localsend.h"
#include "look.h"
#include "menuicon.h"
#include "movingstrip.h"
#include "notes.h"
#include "notifier.h"
#include "pcfiles.h"
#include "pcnotifications.h"
#include "pcscreen.h"
#include "pcstatus.h"
#include "phoneapps.h"
#include "phonecast.h"
#include "phonefiles.h"
#include "players.h"
#include "power.h"
#include "programs.h"
#include "qritem.h"
#include "quickshare.h"
#include "quiet.h"
#include "rules.h"
#include "screenshow.h"
#include "settingscopy.h"
#include "share.h"
#include "shortcuts.h"
#include "sound.h"
#include "speedtest.h"
#include "syncedlist.h"
#include "terminals.h"
#include "transfers.h"
#include "updater.h"
#include "videoview.h"
#include "webshare.h"
#include "windowlayer.h"

#include <QAction>
#include <QApplication>
#include <QClipboard>
#include <QCursor>
#include <QDateTime>
#include <QDir>
#include <QEvent>
#include <QEventLoop>
#include <QFile>
#include <QJsonArray>
#include <QLocale>
#include <QMenu>
#include <QNetworkInterface>
#include <QPainter>
#include <QPalette>
#include <QProcess>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickWindow>
#include <QScreen>
#include <QStandardPaths>
#include <QSvgRenderer>
#include <QSysInfo>
#include <QSystemTrayIcon>

#include <algorithm>
#ifdef __GLIBC__
#include <linux/input-event-codes.h>
#include <malloc.h>
#endif

namespace symbolon {

namespace {
QString autostartFile()
{
    return QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation) + QStringLiteral("/autostart/net.devemperor.Symbolon.desktop");
}

QIcon painted(const QByteArray &svg, std::initializer_list<int> sizes, double opacity = 1)
{
    QSvgRenderer renderer(svg);
    QIcon icon;
    for (const int size : sizes) {
        QPixmap pixmap(size, size);
        pixmap.fill(Qt::transparent);
        QPainter painter(&pixmap);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setOpacity(opacity);
        renderer.render(&painter);
        icon.addPixmap(pixmap);
    }
    return icon;
}

// The token in the colour of the panel's text. The half of the phone is only hinted at while none is connected.
QIcon trayIcon(bool connected, bool paused, const QColor &line)
{
    QFile file(QStringLiteral(":/icons/tray.svg"));
    if (!file.open(QIODevice::ReadOnly))
        return {};
    QByteArray svg = file.readAll();
    svg.replace("#000000", line.name().toLatin1());
    if (!connected)
        svg.replace("fill-opacity=\"0.65\"", "fill-opacity=\"0.25\"");
    return painted(svg, {22, 32, 44, 64}, paused ? 0.45 : 1);
}

// One of the line icons for an entry of the tray menu, in the colour of its text
QIcon menuSign(const QString &name, const QColor &line)
{
    QFile file(QStringLiteral(":/icons/%1.svg").arg(name));
    if (!file.open(QIODevice::ReadOnly))
        return {};
    return painted(file.readAll().replace("#000000", line.name().toLatin1()), {16, 22, 32, 44});
}
}  // namespace

App::App(Options options, QObject *parent) : QObject(parent), m_options(std::move(options))
{
    m_store = Store::load(m_options.storePath);
    m_settings = std::make_unique<Settings>(QFileInfo(m_options.storePath).absolutePath() + QStringLiteral("/settings.json"));
    m_look = std::make_unique<Look>(m_settings.get());
    new Glide([this] { return m_look->calm(); }, this);
    m_quiet = new Quiet(m_settings.get(), this);
    m_quiet->setObjectName(QStringLiteral("quiet"));
    m_notifier = std::make_unique<Notifier>();
    m_channel = std::make_unique<ChannelServer>();
    m_channel->setDevices(m_store.devices);

    Engine::Setup setup;
    setup.name = pcName().toStdString();
    setup.pcId = m_store.pcId;
    setup.devices = m_store.devices;
    if (m_options.port)
        setup.port = m_options.port;
    if (m_options.logPath.isEmpty() || qEnvironmentVariableIsSet("SYMBOLON_TEST_INPUT"))
        setup.output = std::make_unique<UinputOutput>();
    else
        setup.output = std::make_unique<LogOutput>(m_options.logPath.toStdString());
    if (!m_options.logPath.isEmpty())
        setup.padStays = 2'000'000;
    m_engine = std::make_unique<Engine>(std::move(setup));
    m_desktop = std::make_unique<Desktop>(m_engine.get(), !m_options.logPath.isEmpty());

    m_services.channel = m_channel.get();
    m_services.settings = m_settings.get();
    m_services.notifier = m_notifier.get();
    m_services.dryRun = !m_options.logPath.isEmpty();
    m_services.note = [this](const QString &text) { m_engine->note(text.toStdString()); };
    if (m_services.dryRun)
        pretendToOpen = m_services.note;
    m_services.copy = [this](const QString &text) { copyText(text); };
    m_services.copyFile = [this](const QString &file, const QByteArray &png) { m_share->copyPicture(file, png); };
    m_services.showPage = [this](Phone *phone, const QString &page) {
        setCurrent(phone);
        showPage(page);
    };
    m_services.openApp = [this](Phone *phone, const QString &id, const QString &name, const QString &icon) { openApp(phone, id, name, icon); };
    m_services.quiet = [this] { return m_quiet->on() || (m_settings->on("quietLocked") && m_pcStatus && m_pcStatus->locked()); };
    m_services.holdMusic = [this](const QString &phone, bool on) { m_players->hold(phone, on); };
    m_shells = std::make_unique<ShellDesks>();
    m_services.shells = m_shells.get();
    m_services.terminalKey = [this](const Id &id) {
        const auto found = std::ranges::find(m_store.devices, id, &Device::id);
        return found == m_store.devices.end() ? QString() : QString::fromStdString(found->terminalKey);
    };
    m_services.keepTerminalKey = [this](const Id &id, const QString &key) {
        for (Device &device : m_store.devices) {
            if (device.id == id)
                device.terminalKey = key.toStdString();
        }
        saveDevices();
    };
    m_services.mayWatch = [this](const Id &id) {
        const auto found = std::ranges::find(m_store.devices, id, &Device::id);
        return found != m_store.devices.end() && found->mayWatch;
    };
    m_services.keepMayWatch = [this](const Id &id, bool may) {
        for (Device &device : m_store.devices) {
            if (device.id == id)
                device.mayWatch = may;
        }
        saveDevices();
    };
    m_services.mayLook = [this](const Id &id) {
        const auto found = std::ranges::find(m_store.devices, id, &Device::id);
        return found != m_store.devices.end() && found->mayLook;
    };
    m_services.keepMayLook = [this](const Id &id, bool may) {
        for (Device &device : m_store.devices) {
            if (device.id == id)
                device.mayLook = may;
        }
        saveDevices();
    };
    m_services.secret = [this](const QString &name) { return m_store.secrets.value(name).toString(); };
    m_services.keepSecret = [this](const QString &name, const QString &secret) {
        m_store.secrets[name] = secret;
        saveDevices();
    };

    m_phones = std::make_unique<Phones>(m_services);
    connect(m_phones.get(), &Phones::added, this, [this](Phone *phone) {
        connect(phone, &Phone::renamed, this, [this, phone](const QString &name) {
            for (Device &device : m_store.devices) {
                if (device.id == phone->id())
                    device.name = name.toStdString();
            }
            saveDevices();
        });
        for (const Device &device : m_store.devices) {
            if (device.id != phone->id())
                continue;
            phone->setCalledHere(QString::fromStdString(device.calledHere));
            phone->setApartHere(device.apart);
        }
        connect(phone, &Phone::changed, this, &App::updateTray);
        if (!m_current)
            setCurrent(phone);
        emit phonesChanged();
    });
    connect(m_phones.get(), &Phones::removed, this, [this](Phone *phone) {
        if (m_current == phone)
            setCurrent(m_phones->all().value(0));
        emit phonesChanged();
    });
    connect(m_phones.get(), &Phones::connected, this, [this](Phone *phone) {
        greet(phone);
        for (Device &device : m_store.devices) {
            if (device.id != phone->id())
                continue;
            device.lastSeen = QDateTime::currentSecsSinceEpoch();
            if (phone->outside())
                continue;  // it is still looked for where it was at home
            device.address = phone->address().toStdString();
            m_engine->setAddress(device.id, device.address);
        }
        saveDevices();
        if (!m_current || !m_current->connected())
            setCurrent(phone);
        updateTray();
    });
    connect(m_phones.get(), &Phones::disconnected, this, &App::updateTray);
    connect(m_phones.get(), &Phones::received, this, [](Phone *phone, const Message &message) {
        if (message.type() != QLatin1String("want-file"))
            return;
        if (const QString path = insideHome(message.text("path")); !path.isEmpty() && phone->services().settings->on("allowBrowsing"))
            phone->transfers()->sendFiles({QUrl::fromLocalFile(path)});
    });
    m_power = std::make_unique<Power>(m_services, m_phones.get(), this);
    m_pcStatus = std::make_unique<PcStatus>(m_services, m_phones.get(), m_power.get());
    // the connections do not survive standby, but both sides would only notice after a while
    const auto hangUp = [this] {
        for (const Device &device : m_store.devices)
            m_channel->disconnectPhone(device.id);
    };
    connect(m_pcStatus.get(), &PcStatus::fallsAsleep, this, hangUp);
    connect(m_pcStatus.get(), &PcStatus::woke, this, [this, hangUp] {
        hangUp();
        // the Wi-Fi needs a moment, sometimes a longer one
        for (const int delay : {1000, 3000, 6000, 10'000}) {
            QTimer::singleShot(delay, this, &App::knock);
            QTimer::singleShot(delay, m_far.get(), &Far::networkChanged);
        }
    });
    m_share = std::make_unique<Share>(m_services, m_phones.get(), m_desktop.get());
    m_notes = std::make_unique<Notes>(m_settings.get(), m_phones.get(), this);
    m_notes->setObjectName(QStringLiteral("notes"));
    m_players = std::make_unique<Players>(m_services, m_phones.get(), this);
    m_players->setObjectName(QStringLiteral("players"));
    m_sound = std::make_unique<Sound>(m_services, m_phones.get());
    m_pcNotifications = std::make_unique<PcNotifications>(m_services, m_phones.get(), m_pcStatus.get());
    m_commands = std::make_unique<Commands>(m_services, m_phones.get(), [this](const QString &kind, const QString &value) { perform(kind, value); });
    connect(m_players.get(), &Players::nowChanged, m_commands.get(), [this] { m_commands->setGoing(QStringLiteral("play-pause"), m_players->now()[QStringLiteral("playing")].toBool()); });
    connect(m_sound.get(), &Sound::mutedChanged, m_commands.get(), [this](bool muted, bool microphoneMuted) {
        m_commands->setGoing(QStringLiteral("mute"), muted);
        m_commands->setGoing(QStringLiteral("microphone"), microphoneMuted);
    });
    m_settingsCopy = new SettingsCopy(m_services, m_commands.get(), this);
    m_settingsCopy->setObjectName(QStringLiteral("settingscopy"));
    m_rules = std::make_unique<Rules>(m_services, m_phones.get(), [this](const QString &act, const QString &value) {
        if (act == QLatin1String("pause"))
            m_players->pause();
        else if (act == QLatin1String("mute"))
            m_sound->mute();
        else if (act == QLatin1String("command"))
            m_commands->start(value, false);
        else if (act == QLatin1String("lock") || act == QLatin1String("screen-off") || act == QLatin1String("sleep"))
            m_power->act(act);
    }, this);
    m_rules->setObjectName(QStringLiteral("rules"));
    m_power->setObjectName(QStringLiteral("power"));
    connect(m_power.get(), &Power::pauseWanted, m_players.get(), &Players::pause);
    connect(m_power.get(), &Power::changed, m_rules.get(), [this] {m_rules->setPossible(m_power->can(QStringLiteral("screen-off")), m_power->can(QStringLiteral("sleep"))); });
    connect(m_pcStatus.get(), &PcStatus::lockedChanged, m_rules.get(), &Rules::pcLocked);
    m_checkup = std::make_unique<Checkup>(m_services, m_phones.get(), Checkup::Around{[this] { return m_error; }, [this] { return addresses(); }, m_options.port ? m_options.port : kPort, [this] { return current(); }}, this);
    m_checkup->setObjectName(QStringLiteral("checkup"));
    m_far = std::make_unique<Far>(m_services, m_phones.get(), Far::Around{&m_store, [this] { saveDevices(); }, m_options.port ? m_options.port : kPort}, this);
    m_far->setObjectName(QStringLiteral("far"));
    m_shortcuts = new Shortcuts(this);
    m_shortcuts->setObjectName(QStringLiteral("shortcuts"));
    connect(m_shortcuts, &Shortcuts::pressed, this, [this](const QString &name) { name == QLatin1String("panel") ? openPanel(false) : name == QLatin1String("clipboard") ? pickClip() : toggleWindow(); });
    m_laser = std::make_unique<Laser>(m_services, m_phones.get(), [this](double dx, double dy) { m_engine->nudge(dx, dy); },
                                      [this](bool next) { m_engine->pressKeys({uint16_t(next ? KEY_PAGEDOWN : KEY_PAGEUP)}); });
    m_dolphin = std::make_unique<Dolphin>(m_services, m_phones.get());
    for (const Device &device : m_store.devices)
        m_phones->add(device.id, QString::fromStdString(device.name), device.key);
    connectEngine();
    connect(m_settings.get(), &Settings::changed, this, &App::settingChanged);
    settingChanged(QStringLiteral("downloadFolder"));
    settingChanged(QStringLiteral("allowBrowsing"));
    m_channel->setPhoneStreamHandler([this](const Id &phone, const Message &request, SecureSocket &socket) { servePhoneStream(phone, request, socket); });
    m_web = std::make_unique<WebShare>(m_services, WebShare::Around{[this] { return addresses(); }, [this] { return pcName(); }, [this] { return m_settings->downloadFolder(); }, m_options.port ? m_options.port : kPort, [this] { return m_look->styleSheet(); }}, this);
    m_web->setObjectName(QStringLiteral("web"));
    m_channel->setWebHandler([this](PlainSocket &socket, const QString &address) { m_web->serve(socket, address); });
    // the tests have ports of their own
    const auto port = [this](int usual, int own) { return static_cast<quint16>(m_options.port ? m_options.port + own : usual); };
    Exchange::Around around{[this] { return pcName(); }, [this] { return m_settings->downloadFolder(); }, port(53317, 2), m_services.dryRun};
    m_localSend = std::make_unique<LocalSend>(m_services, around, this);
    m_localSend->setObjectName(QStringLiteral("localsend"));
    around.port = port(kPort + 1, 3);
    m_quickShare = std::make_unique<QuickShare>(m_services, around, port(5353, 3), this);
    m_quickShare->setObjectName(QStringLiteral("quickshare"));

    m_installation = new Installation(m_services, this);
    m_installation->setObjectName(QStringLiteral("installation"));
    // the autostart names the file
    connect(m_installation, &Installation::moved, this, [this] {
        if (autostart())
            setAutostart(true);
        AppEntries(m_services).moved();
    });
    connect(m_installation, &Installation::changed, this, &App::updateIcon);
    m_updater = new Updater(m_services, {[this] { return occupied(); }, [this] { restart(); }, [this] { showPage(QStringLiteral("settings/program/news")); }}, this);
    m_updater->setObjectName(QStringLiteral("updater"));

    m_pairingTimeout.setSingleShot(true);
    m_pairingTimeout.setInterval(10 * 60 * 1000);
    connect(&m_pairingTimeout, &QTimer::timeout, this, &App::closePairing);
    // the QR code follows when the PC gets into another network
    m_addressTimer.setInterval(3000);
    connect(&m_addressTimer, &QTimer::timeout, this, [this] {
        if (const QStringList now = addresses(); now != m_shownAddresses) {
            m_shownAddresses = now;
            emit changed();
        }
    });
    m_knockTimer.setInterval(20'000);
    connect(&m_knockTimer, &QTimer::timeout, this, &App::knock);
    m_leftovers.setSingleShot(true);
    m_leftovers.setInterval(3000);
    connect(&m_leftovers, &QTimer::timeout, this, [this] {
        if (m_window)
            m_window->collectGarbage();
#ifdef __GLIBC__
        malloc_trim(0);
#endif
    });
    qApp->installEventFilter(this);
}

App::~App()
{
    // from the outside to the inside: what still waits for an answer of a phone has to let go before the connections end
    m_appWindows.clear();
    m_mirrorWindow.reset();
    m_panel.reset();
    m_window.reset();
    delete m_updater;
    delete m_installation;
    m_quickShare.reset();
    m_localSend.reset();
    m_dolphin.reset();
    m_laser.reset();
    m_far.reset();
    m_checkup.reset();
    m_rules.reset();
    m_commands.reset();
    m_pcNotifications.reset();
    m_sound.reset();
    m_players.reset();
    m_share.reset();
    m_pcStatus.reset();
    m_power.reset();
    m_phones.reset();
    m_channel->stop();
    m_web.reset();
    m_engine->stop();
}

void App::servePhoneStream(const Id &id, const Message &request, SecureSocket &socket)
{
    const QString kind = request.text("kind");
    if (kind == QLatin1String("files")) {
        const auto job = std::make_shared<TransferJob>();
        job->incoming = true;
        job->again = request.body[QStringLiteral("again")].toBool();
        job->asked = request.body[QStringLiteral("asked")].toBool();
        for (const QJsonValue file : request.body[QStringLiteral("files")].toArray()) {
            job->total += std::max<qint64>(0, file[QStringLiteral("size")].toInteger());
            job->names += file[QStringLiteral("name")].toString();
        }
        if (job->names.isEmpty())
            return;
        QMetaObject::invokeMethod(this, [this, id, job] {
            if (Phone *phone = m_phones->find(id))
                phone->transfers()->add(job);
            else
                job->cancel();
        });
        QString folder;
        {
            const std::scoped_lock lock(m_folderMutex);
            folder = m_downloadFolder;
        }
        Transfers::receiveFiles(request, socket, job, folder);
    } else if (kind == QLatin1String("browse")) {
        servePcFiles(socket, m_allowBrowsing);
    } else if (kind == QLatin1String("terminal")) {
        if (const auto desk = m_shells->find(id))
            desk->serve(m_store.pcId, id, request, socket);
    } else if (kind == QLatin1String("speed")) {
        answerSpeed(socket);
    } else if (kind == QLatin1String("pc-screen") || kind == QLatin1String("pc-camera") || kind == QLatin1String("pc-sound")) {
        const auto show = std::make_shared<ScreenShow>(request.body);
        QMetaObject::invokeMethod(this, [this, id, show] {
            if (Phone *phone = m_phones->find(id))
                phone->pcScreen()->serve(show);
            else
                show->refuse(QStringLiteral("off"));
        });
        show->run(socket, m_services.dryRun);
        QMetaObject::invokeMethod(this, [this, id, show] {
            if (Phone *phone = m_phones->find(id))
                phone->pcScreen()->ended(show.get());
        });
    }
}

void App::settingChanged(const QString &key)
{
    if (key == QLatin1String("downloadFolder")) {
        const std::scoped_lock lock(m_folderMutex);
        m_downloadFolder = m_settings->downloadFolder();
    } else if (key == QLatin1String("allowBrowsing")) {
        m_allowBrowsing = m_settings->on("allowBrowsing");
    }
}

void App::connectEngine()
{
    const auto steer = [this](bool on) {
        m_steering = on;
        if (m_power)
            m_power->setSteering(on);
        emit changed();
    };
    connect(m_engine.get(), &Engine::connected, this, [steer] { steer(true); });
    connect(m_engine.get(), &Engine::disconnected, this, [steer] { steer(false); });
    connect(m_engine.get(), &Engine::outputFailed, this, [this](const QString &error) {
        m_error = tr("The virtual mouse could not be created (%1). Installing the package gives Symbolon the permission it needs.").arg(error);
        emit changed();
        showWindow();
    });
    connect(m_engine.get(), &Engine::pairingRequested, this, [this](const QString &name, const QString &code) {
        m_pairingName = name;
        m_pairingCode = code;
        m_pairingAccepted = false;
        emit changed();
        if (m_options.acceptAll && !m_options.logPath.isEmpty())
            answerPairing(true);
        else
            showWindow();
    });
    connect(m_engine.get(), &Engine::pairingSecretUsed, this, [this] {
        if (m_pairingOpen)
            renewPairingSecret();
    });
    connect(m_engine.get(), &Engine::pairingExhausted, this, &App::closePairing);
    connect(m_engine.get(), &Engine::pairingEnded, this, [this] {
        m_pairingName.clear();
        m_pairingCode.clear();
        m_pairingAccepted = false;
        emit changed();
    });
    connect(m_engine.get(), &Engine::devicePaired, this, [this](const Device &device) {
        // the very first one is greeted
        if (m_store.devices.empty() && !m_settings->on("introduced")) {
            m_settings->set(QStringLiteral("introduced"), true);
            setPage(QStringLiteral("welcome"));
        }
        Device fresh = device;
        if (const auto old = std::ranges::find(m_store.devices, device.id, &Device::id); old != m_store.devices.end())
            fresh.calledHere = old->calledHere;
        std::erase_if(m_store.devices, [&device](const Device &d) { return d.id == device.id; });
        m_store.devices.push_back(fresh);
        saveDevices();
        m_channel->setDevices(m_store.devices);
        m_far->refresh();
        if (m_settings->on("far"))
            m_far->welcome(device.id);
        // paired anew, everything has to be allowed anew
        if (Phone *known = m_phones->find(device.id)) {
            known->terminal()->allow(false);
            known->setApartHere(false);
        }
        setCurrent(m_phones->add(device.id, QString::fromStdString(device.name), device.key));
        m_pairingCode.clear();
        m_pairingName.clear();
        m_pairingAccepted = false;
        closePairing();
    });
}

void App::begin()
{
    createTray();
    updateIcon();
    connect(m_look.get(), &Look::iconChanged, this, &App::updateIcon);
    m_desktop->begin();
    m_pcStatus->begin();
    m_power->begin();
    m_players->begin();
    // a dry run leaves the keys of the desktop alone, unless the whole desktop belongs to the test
    if (!m_services.dryRun || qEnvironmentVariableIsSet("SYMBOLON_TEST_BUS"))
        m_shortcuts->begin();
    // files of a phone that were only looked at
    if (!m_services.dryRun)
        QDir(QStandardPaths::writableLocation(QStandardPaths::CacheLocation) + QStringLiteral("/opened")).removeRecursively();
    const quint16 port = m_options.port ? m_options.port : kPort;
    QString reason;
    if (!m_engine->start(reason) || !m_channel->start(port, reason))
        m_error = tr("Port %1 is taken (%2). Is Symbolon already running for another user?").arg(port).arg(reason);
    if (m_store.devices.empty())
        openPairing();
    for (const int delay : {300, 1500, 5000})
        QTimer::singleShot(delay, this, &App::knock);
    m_knockTimer.start();
    if (m_error.isEmpty())
        m_far->refresh();
    if (m_installation->settled() && m_settings->value(QStringLiteral("settledAs")).toString() != version()) {
        m_installation->refresh();
        m_settings->set(QStringLiteral("settledAs"), version());
    }
    if (!m_options.background || !m_error.isEmpty())
        showWindow();
}

// Something is going on that a restart would cut off.
bool App::occupied() const
{
    return m_mirrorWindow || !m_appWindows.empty() || std::ranges::any_of(m_phones->all(), [](const Phone *phone) { return phone->transfers()->running(); });
}

void App::restart()
{
    QStringList arguments = QCoreApplication::arguments().mid(1);
    if (const qsizetype at = arguments.indexOf(QStringLiteral("--after")); at >= 0)
        arguments.remove(at, std::min<qsizetype>(2, arguments.size() - at));
    arguments.removeAll(QStringLiteral("--background"));
    // it was started for an app of the phone, which is open by now
    if (const qsizetype at = arguments.indexOf(QStringLiteral("app")); at >= 0)
        arguments = arguments.first(at);
    if (!m_window)
        arguments += QStringLiteral("--background");
    if (Installation::startAfterwards(arguments))
        QApplication::quit();
}

void App::leave()
{
    m_installation->leave([this] {
        setAutostart(false);
        AppEntries(m_services).clear();
        m_shortcuts->leave();
        if (m_look && !m_services.dryRun)
            setMenuIcon({}, QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation));
        QApplication::quit();
    });
}

bool App::eventFilter(QObject *object, QEvent *event)
{
    if (object == qApp && event->type() == QEvent::ApplicationPaletteChange) {
        updateTray();
        emit paletteChanged();
    }
    return QObject::eventFilter(object, event);
}

void App::greet(Phone *phone)
{
    // the phone needs the numbers of the network cards to wake the PC up
    QStringList macs;
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        if (!interface.hardwareAddress().isEmpty() && QFile::exists(QStringLiteral("/sys/class/net/%1/device").arg(interface.name())))
            macs += interface.hardwareAddress().toLower();
    }
    phone->send(QStringLiteral("hello"), {{QStringLiteral("name"), pcName()}, {QStringLiteral("version"), version()}, {QStringLiteral("macs"), macs.join(u' ')}});
}

QVariantList App::programs() const
{
    return installedPrograms();
}

void App::perform(const QString &kind, const QString &value)
{
    if (kind == QLatin1String("text"))
        return m_engine->typeText(value);
    if (kind == QLatin1String("keys")) {
        std::vector<uint16_t> codes;
        for (const QString &code : value.section(QLatin1Char(' '), 0, 0).split(QLatin1Char('+'))) {
            if (const int number = code.toInt(); number > 0 && number < KEY_MICMUTE && codes.size() < 8)
                codes.push_back(static_cast<uint16_t>(number));
        }
        return m_engine->pressKeys(codes);
    }
    if (kind == QLatin1String("open")) {
        if (value.startsWith(QLatin1String("app:"))) {
            QStringList words = programCommand(value.mid(4));
            if (words.isEmpty())
                return m_services.warn(tr("The program is gone"), tr("Choose another one for this button in the deck"));
            if (m_services.dryRun)
                return m_services.note(QStringLiteral("program ") + words.join(QLatin1Char(' ')));
            const QString program = words.takeFirst();
            QProcess::startDetached(program, words, QDir::homePath());
        } else {
            QString path = value;
            if (path.startsWith(QLatin1String("~/")))
                path.replace(0, 1, QDir::homePath());
            openWithDesktop(QUrl::fromUserInput(path, QDir::homePath()));
        }
        return;
    }
    static const QHash<QString, uint16_t> keys{
        {QStringLiteral("louder"), KEY_VOLUMEUP}, {QStringLiteral("quieter"), KEY_VOLUMEDOWN}, {QStringLiteral("mute"), KEY_MUTE}, {QStringLiteral("microphone"), KEY_MICMUTE},
        {QStringLiteral("brighter"), KEY_BRIGHTNESSUP}, {QStringLiteral("darker"), KEY_BRIGHTNESSDOWN}, {QStringLiteral("screenshot"), KEY_SYSRQ},
    };
    static const QHash<QString, int> actions{
        {QStringLiteral("show-desktop"), Engine::ShowDesktop}, {QStringLiteral("overview"), Engine::Overview},
        {QStringLiteral("desktop-left"), Engine::DesktopLeft}, {QStringLiteral("desktop-right"), Engine::DesktopRight},
    };
    // the desktop shows its own sign for a key, so these go the same way
    if (const uint16_t key = keys.value(value))
        m_engine->pressKeys({key});
    else if (const int action = actions.value(value))
        m_desktop->performAction(action);
    else if (value == QLatin1String("lock") || value == QLatin1String("screen-off") || value == QLatin1String("sleep"))
        m_power->act(value);
    else if (value == QLatin1String("play-pause") || value == QLatin1String("next") || value == QLatin1String("previous"))
        m_players->act(value);
}

void App::knock()
{
    for (const Device &device : m_store.devices) {
        const Phone *phone = m_phones->find(device.id);
        if (phone && !phone->connected() && !device.apart && !device.address.empty())
            m_engine->knock(device.address);
    }
}

void App::saveDevices() { m_store.save(m_options.storePath); }

// --- state ----------------------------------------------------------------------------------------------

QObjectList App::phones() const
{
    QList<Phone *> list = m_phones->all();
    std::ranges::sort(list, {}, &Phone::name);
    return {list.begin(), list.end()};
}

void App::setCurrent(Phone *phone)
{
    if (phone == m_current)
        return;
    m_current = phone;
    updateTray();
    emit currentChanged();
}

QString App::pcName() const { return QSysInfo::machineHostName(); }
QString App::version() const { return QCoreApplication::applicationVersion(); }

QString App::address() const { return addresses().value(0); }

// What the QR code says. The phone tries all addresses, since it cannot know in which network the two meet.
QString App::pairingText() const
{
    if (!m_pairingOpen || m_pairingSecret.isEmpty())
        return {};
    const auto short_ = [](QByteArrayView bytes) { return QString::fromLatin1(bytes.toByteArray().toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals)); };
    return QStringLiteral("symbolon:pair?id=%1&key=%2&port=%3&at=%4&name=%5")
        .arg(short_(QByteArrayView(m_store.pcId.data(), m_store.pcId.size())), short_(m_pairingSecret), QString::number(m_options.port ? m_options.port : kPort),
             addresses().mid(0, 6).join(u','), QString::fromLatin1(QUrl::toPercentEncoding(pcName().left(40))));
}

QStringList App::addresses() const
{
    // the address of the real network card first, not of a VPN or a container bridge
    QStringList physical;
    QStringList other;
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        const auto flags = interface.flags();
        if (!(flags & QNetworkInterface::IsRunning) || (flags & QNetworkInterface::IsLoopBack))
            continue;
#ifdef Q_OS_LINUX
        const bool real = QFile::exists(QStringLiteral("/sys/class/net/%1/device").arg(interface.name()));
#else
        const bool real = interface.type() == QNetworkInterface::Ethernet || interface.type() == QNetworkInterface::Wifi;
#endif
        for (const QNetworkAddressEntry &entry : interface.addressEntries()) {
            if (entry.ip().protocol() == QAbstractSocket::IPv4Protocol)
                (real ? physical : other).append(entry.ip().toString());
        }
    }
    return physical + other;
}

bool App::dark() const { return QApplication::palette().color(QPalette::Window).lightness() < 128; }
QColor App::accent() const { return QApplication::palette().color(QPalette::Highlight); }

void App::setPaused(bool paused)
{
    if (paused == m_paused)
        return;
    m_paused = paused;
    m_engine->setPaused(paused);
    updateTray();
    emit changed();
}

bool App::autostart() const { return QFile::exists(autostartFile()); }

void App::setAutostart(bool on)
{
    const QString path = autostartFile();
    if (on) {
        QDir().mkpath(QFileInfo(path).path());
        QFile file(path);
        if (file.open(QIODevice::WriteOnly)) {
            file.write(QStringLiteral("[Desktop Entry]\nType=Application\nName=Symbolon\nIcon=net.devemperor.Symbolon\nExec=\"%1\" --background\n"
                                      "X-KDE-autostart-after=panel\n")
                           .arg(Installation::program())
                           .toUtf8());
        }
    } else {
        QFile::remove(path);
    }
    emit changed();
}

void App::setPage(const QString &page)
{
    if (page == m_page)
        return;
    m_page = page;
    m_leftovers.start();
    emit pageChanged();
}

void App::openPairing()
{
    m_pairingOpen = true;
    m_engine->setPairingOpen(true);
    renewPairingSecret();
    m_pairingTimeout.start();
    m_addressTimer.start();
}

void App::closePairing()
{
    m_pairingOpen = false;
    m_engine->setPairingOpen(false);
    m_engine->setPairingSecret({});
    m_pairingSecret.clear();
    m_pairingTimeout.stop();
    m_addressTimer.stop();
    emit changed();
}

void App::renewPairingSecret()
{
    const Nonce fresh = randomArray<16>();
    m_pairingSecret = QByteArray(reinterpret_cast<const char *>(fresh.data()), fresh.size());
    m_engine->setPairingSecret(Bytes(fresh.begin(), fresh.end()));
    emit changed();
}

void App::answerPairing(bool accept)
{
    m_engine->answerPairing(accept);
    if (accept) {
        m_pairingAccepted = true;
    } else {
        m_pairingCode.clear();
        m_pairingName.clear();
    }
    emit changed();
}

void App::forget(const QString &id)
{
    const auto found = std::ranges::find_if(m_store.devices, [&id](const Device &d) { return toHex(d.id) == id; });
    if (found == m_store.devices.end())
        return;
    const Id gone = found->id;
    m_store.devices.erase(found);
    saveDevices();
    if (const Phone *phone = m_phones->find(gone)) {
        m_dolphin->forget(phone);
        AppEntries(m_services).clear(phone);
        phone->transfers()->forget();
        phone->sync()->forget();
    }
    m_channel->setDevices(m_store.devices);
    m_engine->removeDevice(gone);
    m_far->refresh();
    closeAppsOf(m_phones->find(gone));
    m_phones->remove(gone);
    if (m_store.devices.empty())
        openPairing();
}

void App::setApart(const QString &id, bool apart)
{
    const auto found = std::ranges::find_if(m_store.devices, [&id](const Device &d) { return toHex(d.id) == id; });
    if (found == m_store.devices.end() || found->apart == apart)
        return;
    found->apart = apart;
    saveDevices();
    m_channel->setDevices(m_store.devices);
    m_engine->setApart(found->id, apart);
    Phone *phone = m_phones->find(found->id);
    phone->setApartHere(apart);
    if (apart) {
        closeAppsOf(phone);
        // it comes back once more on its own, and is told then that this is meant so
        m_channel->disconnectPhone(found->id);
    } else {
        knock();
    }
}

void App::callPhone(const QString &id, const QString &name)
{
    for (Device &device : m_store.devices) {
        if (toHex(device.id) != id)
            continue;
        const QString given = name.simplified().left(60);
        Phone *phone = m_phones->find(device.id);
        device.calledHere = given == phone->ownName() ? std::string() : given.toStdString();
        phone->setCalledHere(QString::fromStdString(device.calledHere));
        saveDevices();
        emit phonesChanged();
    }
}

void App::copyText(const QString &text)
{
    if (m_services.dryRun)
        m_services.note(QStringLiteral("copy text/plain ") + text);
    else
        m_desktop->copyText(text);
}

void App::pasteTo(Phone *phone)
{
    // the window has the focus right now, so the usual way to the clipboard works everywhere
    if (const QString text = QGuiApplication::clipboard()->text(); phone && !text.isEmpty())
        phone->input(QStringLiteral("text"), {{QStringLiteral("text"), text}});
}

QString App::usualFolder() const { return QStandardPaths::writableLocation(QStandardPaths::DownloadLocation); }

bool App::dolphin() const { return Dolphin::possible(); }

void App::chooseDownloadFolder()
{
    auto *dialog = new QFileDialog(nullptr, tr("Save received files in"), m_settings->downloadFolder());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::Directory);
    connect(dialog, &QFileDialog::fileSelected, this, [this](const QString &folder) { m_settings->set(QStringLiteral("downloadFolder"), folder); });
    openDialog(dialog);
}

QString App::lastSeen(const QString &id) const
{
    const auto found = std::ranges::find_if(m_store.devices, [&id](const Device &d) { return toHex(d.id) == id; });
    if (found == m_store.devices.end() || !found->lastSeen)
        return tr("Never connected yet");
    const QDateTime when = QDateTime::fromSecsSinceEpoch(found->lastSeen);
    const QDate today = QDate::currentDate();
    if (when.date() == today)
        return tr("Last connected at %1").arg(when.toString(QStringLiteral("HH:mm")));
    return tr("Last connected on %1").arg(QLocale(QLocale::English).toString(when, when.date().year() == today.year() ? QStringLiteral("d MMMM") : QStringLiteral("d MMMM yyyy")));
}

// --- tray and window ------------------------------------------------------------------------------------

void App::createTray()
{
    m_menu = std::make_unique<QMenu>();
    // the icons are painted in updateTray(), because their colour follows the desktop
    const auto entry = [this](const char *icon, const QString &text) {
        QAction *action = m_menu->addAction(text);
        action->setProperty("sign", QString::fromLatin1(icon));
        return action;
    };
    m_statusAction = entry("phone", QString());
    m_statusAction->setEnabled(false);
    m_menu->addSeparator();
    connect(entry("monitor", tr("Open Symbolon")), &QAction::triggered, this, &App::showWindow);
    const auto forPhone = [this, entry](const char *icon, const QString &text, auto what) {
        QAction *action = entry(icon, text);
        connect(action, &QAction::triggered, this, [this, what] {
            if (m_current)
                what(m_current);
        });
        m_phoneActions.append(action);
    };
    forPhone("cast", tr("Show the screen of the phone"), [this](Phone *) { openMirror(); });
    forPhone("send", tr("Send files…"), [](Phone *phone) { phone->transfers()->chooseFiles(); });
    forPhone("folder", tr("Send a folder…"), [](Phone *phone) { phone->transfers()->chooseFolder(); });
    forPhone("clipboard", tr("Send the clipboard"), [this](Phone *phone) { m_share->sendClipboard(phone); });
    forPhone("bell", tr("Ring the phone"), [](Phone *phone) { phone->ring(!phone->ringing()); });
    m_menu->addSeparator();
    connect(entry("qr", tr("Share with any device…")), &QAction::triggered, this, [this] { showPage(QStringLiteral("share")); });
    m_quietAction = entry("bell-off", tr("No pop-ups for an hour"));
    m_quietAction->setCheckable(true);
    connect(m_quietAction, &QAction::triggered, this, [this](bool on) { on ? m_quiet->pause(60) : m_quiet->resume(); });
    connect(m_quiet, &Quiet::changed, this, &App::updateTray);
    m_pauseAction = entry("pointer", tr("Pause mouse and keyboard"));
    m_pauseAction->setCheckable(true);
    connect(m_pauseAction, &QAction::toggled, this, &App::setPaused);
    connect(entry("power", tr("Quit")), &QAction::triggered, qApp, &QApplication::quit);

    m_tray = new QSystemTrayIcon(this);
    m_tray->setContextMenu(m_menu.get());
    connect(m_tray, &QSystemTrayIcon::activated, this, [this](QSystemTrayIcon::ActivationReason reason) {
        if (reason == QSystemTrayIcon::Trigger && m_settings->on("trayPanel") && m_current)
            openPanel();
        else if (reason == QSystemTrayIcon::Trigger)
            showWindow();
        else if (reason == QSystemTrayIcon::MiddleClick)
            setPaused(!m_paused);
    });
    updateTray();
    m_tray->show();
}

void App::updateIcon()
{
    QApplication::setWindowIcon(painted(m_look->icon(), {32, 48, 64, 128, 256}));
    if (m_services.dryRun)
        return;
    const QString data = QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation);
    // without a package, there is no other icon below it
    if (setMenuIcon(m_look->iconIsUsual() && !m_installation->settled() ? QByteArray() : m_look->icon(), data))
        tellIconsChanged();
}

void App::updateTray()
{
    if (!m_tray)
        return;
    const QColor line = QApplication::palette().color(QPalette::WindowText);
    m_tray->setIcon(trayIcon(m_phones->anyConnected(), m_paused, line));
    if (line != m_menuLine) {
        m_menuLine = line;
        for (QAction *action : m_menu->actions()) {
            if (const QString sign = action->property("sign").toString(); !sign.isEmpty())
                action->setIcon(menuSign(sign, line));
        }
    }
    QStringList lines;
    for (const Phone *phone : m_phones->all()) {
        if (phone->connected())
            lines += phone->battery() >= 0 ? tr("%1, %2%").arg(phone->name()).arg(phone->battery()) : phone->name();
    }
    const QString status = lines.isEmpty() ? tr("No phone connected") : lines.join(u'\n');
    m_tray->setToolTip(QStringLiteral("Symbolon\n") + status);
    m_statusAction->setText(lines.isEmpty() ? status : lines.first());
    m_pauseAction->setChecked(m_paused);
    m_quietAction->setChecked(m_quiet->on());
    m_quietAction->setText(m_quiet->on() ? tr("No pop-ups %1").arg(m_quiet->text()) : tr("No pop-ups for an hour"));
    for (QAction *action : std::as_const(m_phoneActions))
        action->setEnabled(m_current && m_current->connected());
}

std::unique_ptr<QQmlApplicationEngine> App::load(const QString &name, QObject *cast)
{
    qmlRegisterType<MovingStrip>("Symbolon", 1, 0, "MovingStrip");
    qmlRegisterType<SyncedList>("Symbolon", 1, 0, "SyncedList");
    qmlRegisterType<QrItem>("Symbolon", 1, 0, "QrCode");
    qmlRegisterType<VideoView>("Symbolon", 1, 0, "VideoView");
    auto window = std::make_unique<QQmlApplicationEngine>();
    window->rootContext()->setContextProperty(QStringLiteral("app"), this);
    window->rootContext()->setContextProperty(QStringLiteral("settings"), m_settings.get());
    window->rootContext()->setContextProperty(QStringLiteral("share"), m_share.get());
    window->rootContext()->setContextProperty(QStringLiteral("commands"), m_commands.get());
    window->rootContext()->setContextProperty(QStringLiteral("look"), m_look.get());
    window->rootContext()->setContextProperty(QStringLiteral("quiet"), m_quiet);
    window->rootContext()->setContextProperty(QStringLiteral("notes"), m_notes.get());
    window->rootContext()->setContextProperty(QStringLiteral("rules"), m_rules.get());
    window->rootContext()->setContextProperty(QStringLiteral("web"), m_web.get());
    window->rootContext()->setContextProperty(QStringLiteral("localSend"), m_localSend.get());
    window->rootContext()->setContextProperty(QStringLiteral("quickShare"), m_quickShare.get());
    window->rootContext()->setContextProperty(QStringLiteral("checkup"), m_checkup.get());
    window->rootContext()->setContextProperty(QStringLiteral("far"), m_far.get());
    window->rootContext()->setContextProperty(QStringLiteral("shortcuts"), m_shortcuts);
    window->rootContext()->setContextProperty(QStringLiteral("updater"), m_updater);
    window->rootContext()->setContextProperty(QStringLiteral("installation"), m_installation);
    window->rootContext()->setContextProperty(QStringLiteral("settingsCopy"), m_settingsCopy);
    window->rootContext()->setContextProperty(QStringLiteral("clips"), m_share->clips());
    window->rootContext()->setContextProperty(QStringLiteral("players"), m_players.get());
    window->rootContext()->setContextProperty(QStringLiteral("power"), m_power.get());
    if (cast)
        window->rootContext()->setContextProperty(QStringLiteral("cast"), cast);
    window->addImageProvider(QStringLiteral("phone"), new ThumbProvider);
    window->load(QUrl(QStringLiteral("qrc:/qml/%1.qml").arg(name)));
    return window;
}

void App::openMirror()
{
    if (!m_current || m_mirrorWindow)
        return;
    m_mirrored = m_current;
    PhoneCast *cast = m_mirrored->mirror();
    if (cast->state() == QLatin1String("off"))
        cast->start();
    cast->setPaused(false);
    m_mirrorWindow = load(QStringLiteral("MirrorWindow"));
    connect(cast, &PhoneCast::changed, m_mirrorWindow.get(), [this, cast] {
        if (cast->state() != QLatin1String("off") || cast->waiting())
            return;
        // the window goes, so something else has to say why
        if (!cast->problem().isEmpty())
            m_services.warn(tr("The screen of %1 is no longer shown").arg(m_mirrored->name()), cast->problem());
        closeMirror(false);
    });
    connect(m_mirrored, &QObject::destroyed, m_mirrorWindow.get(), [this] { closeMirror(false); });
    emit mirrorChanged();
}

void App::closeMirror(bool back)
{
    if (!m_mirrorWindow)
        return;
    const QPointer<Phone> phone = std::exchange(m_mirrored, nullptr);
    // it is asked for from inside of this window
    m_mirrorWindow.release()->deleteLater();
    m_leftovers.start();
    emit mirrorChanged();
    if (back && phone) {
        setCurrent(phone);
        showPage(QStringLiteral("control"));
    } else if (phone) {
        phone->mirror()->stop();
    }
}

void App::openApp(Phone *phone, const QString &id, const QString &name, const QString &icon)
{
    const auto open = std::ranges::find_if(m_appWindows, [&](const AppWindow &window) { return window.phone == phone && window.cast->app() == id; });
    if (open != m_appWindows.end()) {
        if (auto *window = qobject_cast<QQuickWindow *>(open->engine->rootObjects().value(0))) {
            window->setWindowStates(window->windowStates() & ~Qt::WindowMinimized);
            window->raise();
            window->requestActivate();
        }
        return;
    }
    auto *cast = new AppCast(phone, id, name, icon);
    QQmlEngine::setObjectOwnership(cast, QQmlEngine::CppOwnership);
    m_appWindows.push_back({phone, cast, load(QStringLiteral("AppWindow"), cast)});
    auto *window = qobject_cast<QQuickWindow *>(m_appWindows.back().engine->rootObjects().value(0));
    // in the bar of the desktop, it is this app
    QPixmap picture;
    if (window && picture.loadFromData(QByteArray::fromBase64(icon.section(u',', 1).toLatin1())))
        window->setIcon(QIcon(picture));
}

// The window of an app, by its name
void App::openAppSoon(Phone *phone, const QString &what)
{
    // right after the start, the phone is still on its way, and says a moment later whether its helper is there
    const auto ready = [phone] { return phone->connected() && phone->can().contains(QStringLiteral("helper")); };
    if (ready())
        return phone->apps()->openNamed(what);
    knock();
    auto *wait = new QTimer(phone);
    wait->start(300);
    connect(wait, &QTimer::timeout, this, [this, phone, what, wait, ready, tries = 0]() mutable {
        if (ready())
            phone->apps()->openNamed(what);
        else if (++tries < 80)
            return;
        else
            m_services.warn(tr("%1 cannot be opened").arg(what), tr("%1 is not connected").arg(phone->name()));
        wait->stop();
        wait->deleteLater();
    });
}

bool App::inMenu(Phone *phone, const QString &app) const { return phone && AppEntries(m_services).has(phone, app); }

void App::putInMenu(Phone *phone, const QString &app, const QString &name, bool on)
{
    if (!phone)
        return;
    if (!on)
        AppEntries(m_services).remove(phone, app);
    else if (const QString problem = AppEntries(m_services).put(phone, app, name, phone->apps()->icons().value(app).toString()); !problem.isEmpty())
        m_services.warn(tr("%1 is not in the menu").arg(name), problem);
}

void App::closeApp(QObject *cast)
{
    // it is asked for from inside of this window, or while the phone tells everybody that it is gone
    QTimer::singleShot(0, this, [this, cast] {
        const auto found = std::ranges::find_if(m_appWindows, [cast](const AppWindow &window) { return window.cast == cast; });
        if (found == m_appWindows.end())
            return;
        const AppWindow window = std::move(*found);
        m_appWindows.erase(found);
        window.cast->stop();
        window.phone->drop(window.cast);
        window.cast->deleteLater();
        m_leftovers.start();
    });
}

void App::closeAppsOf(const Phone *phone)
{
    std::erase_if(m_appWindows, [phone](const AppWindow &window) { return window.phone == phone; });
}

void App::askForHelper(Phone *phone)
{
    if (phone)
        setCurrent(phone);
    showWindow();
    emit helperWanted();
}

// The bar with the tray is at the bottom in Plasma, and at the top nearly everywhere else.
bool App::trayAtTop() const { return !qgetenv("XDG_CURRENT_DESKTOP").contains("KDE"); }

void App::openPanel(bool atMouse)
{
    // the click on the tray has already taken the focus away from it, and with that closed it
    if (m_panel || (m_panelClosed.isValid() && m_panelClosed.elapsed() < 300))
        return closePanel();
    const bool wayland = QGuiApplication::platformName().startsWith(QLatin1String("wayland"));
    if (wayland && !qgetenv("XDG_CURRENT_DESKTOP").contains("GNOME")) {
        const QStringList paths = QQmlEngine().importPathList();
        if (std::ranges::any_of(paths, [](const QString &path) { return QFile::exists(path + QStringLiteral("/org/kde/layershell/qmldir")); }))
            m_panel = load(QStringLiteral("PanelLayer"));
    }
    if (!m_panel || m_panel->rootObjects().isEmpty())
        m_panel = load(QStringLiteral("PanelWindow"));
    auto *window = m_panel->rootObjects().isEmpty() ? nullptr : qobject_cast<QQuickWindow *>(m_panel->rootObjects().constFirst());
    if (!window)
        return m_panel.reset();
    if (!wayland) {
        // next to the symbol that was clicked, as far as the screen allows
        const QPoint mouse = QCursor::pos();
        const QScreen *screen = QGuiApplication::screenAt(mouse);
        const QRect area = (screen ? screen : QGuiApplication::primaryScreen())->availableGeometry().adjusted(10, 10, -10, -10);
        // or in the corner where the tray usually is
        if (!atMouse)
            window->setPosition(std::max(area.left(), area.right() - window->width()), trayAtTop() ? area.top() : std::max(area.top(), area.bottom() - window->height()));
        else
            window->setPosition(std::clamp(mouse.x() - window->width() / 2, area.left(), std::max(area.left(), area.right() - window->width())),
                                std::clamp(mouse.y() - window->height() / 2, area.top(), std::max(area.top(), area.bottom() - window->height())));
    }
    window->show();
    window->requestActivate();
}

void App::closePanel()
{
    if (!m_panel)
        return;
    m_panelClosed.start();
    // it is asked for from inside of this window
    m_panel.release()->deleteLater();
    m_leftovers.start();
}

QString App::shoot(const QString &page, const QString &file, int width, int height)
{
    if (page == QLatin1String("tray")) {
        m_menu->adjustSize();
        return m_menu->grab().save(file) ? QString() : QStringLiteral("not saved");
    }
    const bool panel = page == QLatin1String("panel");
    if (panel && !m_panel) {
        m_panelClosed.invalidate();
        openPanel();
        width = height = 0;
    } else if (!panel && page != QLatin1String("mirror") && page != QLatin1String("app")) {
        showPage(page);
    }
    if (page == QLatin1String("app") && m_appWindows.empty())
        return QStringLiteral("no window");
    const auto &engine = panel ? m_panel : page == QLatin1String("mirror") ? m_mirrorWindow : page == QLatin1String("app") ? m_appWindows.back().engine : m_window;
    auto *window = engine ? qobject_cast<QQuickWindow *>(engine->rootObjects().value(0)) : nullptr;
    if (!window)
        return QStringLiteral("no window");
    if (width > 0)
        window->resize(width, height);
    QEventLoop loop;
    QTimer::singleShot(700, &loop, &QEventLoop::quit);
    loop.exec();
    return window->grabWindow().save(file) ? QString() : QStringLiteral("not saved");
}

QObject *App::mainWindow() const { return m_window ? m_window->rootObjects().value(0) : nullptr; }

QObject *App::shownPage() const
{
    const QObject *window = mainWindow();
    return window ? window->property("shownPage").value<QObject *>() : nullptr;
}

bool App::mouse(const QString &what, const QPointF &at)
{
    const auto send = [](QObject *window, QEvent::Type type, const QPointF &at, Qt::MouseButton button) {
        QMouseEvent event(type, at, at, at, type == QEvent::MouseMove ? Qt::NoButton : button, type == QEvent::MouseButtonRelease ? Qt::NoButton : button, Qt::NoModifier);
        return QCoreApplication::sendEvent(window, &event);
    };
    QObject *window = mainWindow();
    if (window && what == QLatin1String("right"))
        return send(window, QEvent::MouseButtonPress, at, Qt::RightButton) && send(window, QEvent::MouseButtonRelease, at, Qt::RightButton);
    const bool move = what == QLatin1String("move");
    if (!window || (!move && what != QLatin1String("press") && what != QLatin1String("release")))
        return false;
    return send(window, move ? QEvent::MouseMove : what == QLatin1String("press") ? QEvent::MouseButtonPress : QEvent::MouseButtonRelease, at, Qt::LeftButton);
}

void App::showWindow()
{
    if (!m_window)
        m_window = load(QStringLiteral("Main"));
    if (m_window->rootObjects().isEmpty())
        return;
    // without a phone, there is nothing else to do here
    if (m_store.devices.empty() && !m_pairingOpen)
        openPairing();
    auto *window = qobject_cast<QQuickWindow *>(m_window->rootObjects().constFirst());
    // show() would make a window small again that fills the screen
    if (!window->isVisible())
        window->show();
    else if (window->windowStates() & Qt::WindowMinimized)
        window->setWindowStates(window->windowStates() & ~Qt::WindowMinimized);
    window->raise();
    window->requestActivate();
}

void App::toggleWindow()
{
    auto *window = m_window ? qobject_cast<QQuickWindow *>(m_window->rootObjects().value(0)) : nullptr;
    if (window && window->isVisible() && window->isActive())
        window->close();
    else
        fetchWindow();
}

void App::fetchWindow()
{
    showWindow();
    if (auto *window = m_window ? qobject_cast<QQuickWindow *>(m_window->rootObjects().value(0)) : nullptr)
        Shortcuts::bringForward(window);
}

void App::pickClip()
{
    auto *window = qobject_cast<QQuickWindow *>(mainWindow());
    if (window && window->isVisible() && window->isActive() && m_page == QLatin1String("clipboard/pick"))
        return void(window->close());
    // the page notices it, also if it is the one that is open
    if (m_page == QLatin1String("clipboard/pick"))
        setPage(QStringLiteral("clipboard"));
    setPage(QStringLiteral("clipboard/pick"));
    fetchWindow();
}

void App::keepAbove(QObject *window, bool on) { WindowLayer::keepAbove(qobject_cast<QWindow *>(window), on); }
bool App::canKeepAbove() const { return WindowLayer::possible(); }

void App::showPage(const QString &page)
{
    setPage(page);
    showWindow();
}

void App::windowClosed()
{
    // nobody sees it any more, so the phone need not send it
    for (Phone *phone : m_phones->all()) {
        if (phone != m_mirrored)
            phone->mirror()->stop();
    }
    // the window is rarely needed; without it the program is a good deal smaller
    QTimer::singleShot(0, this, [this] { m_window.reset(); });
    m_leftovers.start();
    if (m_pairingOpen && !m_store.devices.empty())
        closePairing();
    // the next time it is a page like any other
    if (m_page == QLatin1String("clipboard/pick"))
        setPage(QStringLiteral("clipboard"));
}

}  // namespace symbolon
