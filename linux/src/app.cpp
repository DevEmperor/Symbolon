#include "app.h"

#include "desktop.h"
#include "engine.h"

#include <QAction>
#include <QApplication>
#include <QDateTime>
#include <QDir>
#include <QEvent>
#include <QFile>
#include <QMenu>
#include <QNetworkInterface>
#include <QPainter>
#include <QPalette>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickWindow>
#include <QStandardPaths>
#include <QSvgRenderer>
#include <QSysInfo>
#include <QSystemTrayIcon>

#include <algorithm>

namespace symbolon {

namespace {
QString hex(const Id &id)
{
    return QString::fromLatin1(QByteArray(reinterpret_cast<const char *>(id.data()), id.size()).toHex());
}

QString autostartFile()
{
    return QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation) + QStringLiteral("/autostart/net.devemperor.Symbolon.desktop");
}

// The line icon in the colour of the panel's text, with a dot while a phone is connected.
QIcon trayIcon(bool connected, bool paused, const QColor &line, const QColor &accent)
{
    QFile file(QStringLiteral(":/icons/tray.svg"));
    if (!file.open(QIODevice::ReadOnly))
        return {};
    QByteArray svg = file.readAll();
    svg.replace("#000000", line.name().toLatin1());
    QSvgRenderer renderer(svg);
    QIcon icon;
    for (const int size : {22, 32, 44, 64}) {
        QPixmap pixmap(size, size);
        pixmap.fill(Qt::transparent);
        QPainter painter(&pixmap);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setOpacity(paused ? 0.45 : 1);
        renderer.render(&painter);
        painter.setOpacity(1);
        if (connected && !paused) {
            const double r = size * 0.15;
            const QPointF centre(size - r - size * 0.04, size - r - size * 0.04);
            painter.setCompositionMode(QPainter::CompositionMode_Clear);
            painter.setPen(Qt::NoPen);
            painter.setBrush(Qt::black);
            painter.drawEllipse(centre, r * 1.5, r * 1.5);
            painter.setCompositionMode(QPainter::CompositionMode_SourceOver);
            painter.setBrush(accent);
            painter.drawEllipse(centre, r, r);
        }
        icon.addPixmap(pixmap);
    }
    return icon;
}
}  // namespace

App::App(Options options, QObject *parent) : QObject(parent), m_options(std::move(options))
{
    m_store = Store::load(m_options.storePath);

    Engine::Setup setup;
    setup.name = pcName().toStdString();
    setup.pcId = m_store.pcId;
    setup.devices = m_store.devices;
    if (m_options.port)
        setup.port = m_options.port;
    if (m_options.logPath.isEmpty())
        setup.output = std::make_unique<UinputOutput>();
    else
        setup.output = std::make_unique<LogOutput>(m_options.logPath.toStdString());
    m_engine = std::make_unique<Engine>(std::move(setup));
    m_desktop = std::make_unique<Desktop>(m_engine.get(), !m_options.logPath.isEmpty());

    connect(m_engine.get(), &Engine::connected, this, [this](const QString &name) {
        m_connected = true;
        m_phoneName = name;
        updateTray();
        emit changed();
    });
    connect(m_engine.get(), &Engine::disconnected, this, [this] {
        m_connected = false;
        updateTray();
        emit changed();
    });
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
    connect(m_engine.get(), &Engine::pairingEnded, this, [this] {
        m_pairingName.clear();
        m_pairingCode.clear();
        m_pairingAccepted = false;
        emit changed();
    });
    connect(m_engine.get(), &Engine::devicePaired, this, [this](const Device &device) {
        std::erase_if(m_store.devices, [&device](const Device &d) { return d.id == device.id; });
        m_store.devices.push_back(device);
        m_store.save(m_options.storePath);
        m_pairingCode.clear();
        m_pairingName.clear();
        m_pairingAccepted = false;
        closePairing();
    });
    connect(m_engine.get(), &Engine::deviceSeen, this, [this](const Id &id) {
        for (Device &device : m_store.devices) {
            if (device.id == id)
                device.lastSeen = QDateTime::currentSecsSinceEpoch();
        }
        m_store.save(m_options.storePath);
        emit changed();
    });

    m_pairingTimeout.setSingleShot(true);
    m_pairingTimeout.setInterval(10 * 60 * 1000);
    connect(&m_pairingTimeout, &QTimer::timeout, this, &App::closePairing);
    qApp->installEventFilter(this);
}

App::~App()
{
    m_window.reset();
    m_engine->stop();
}

void App::begin()
{
    createTray();
    m_desktop->begin();
    QString reason;
    if (!m_engine->start(reason))
        m_error = tr("Port %1 is taken (%2). Is Symbolon already running for another user?").arg(m_options.port ? m_options.port : kPort).arg(reason);
    if (m_store.devices.empty())
        openPairing();
    if (!m_options.background || !m_error.isEmpty())
        showWindow();
}

bool App::eventFilter(QObject *object, QEvent *event)
{
    if (object == qApp && event->type() == QEvent::ApplicationPaletteChange) {
        updateTray();
        emit paletteChanged();
    }
    return QObject::eventFilter(object, event);
}

// --- state ----------------------------------------------------------------------------------------------

QString App::pcName() const { return QSysInfo::machineHostName(); }

QString App::address() const
{
    // the address of the real network card first, not of a VPN or a container bridge
    QStringList physical;
    QStringList other;
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        const auto flags = interface.flags();
        if (!(flags & QNetworkInterface::IsRunning) || (flags & QNetworkInterface::IsLoopBack))
            continue;
        const bool real = QFile::exists(QStringLiteral("/sys/class/net/%1/device").arg(interface.name()));
        for (const QNetworkAddressEntry &entry : interface.addressEntries()) {
            if (entry.ip().protocol() == QAbstractSocket::IPv4Protocol)
                (real ? physical : other).append(entry.ip().toString());
        }
    }
    return physical.isEmpty() ? other.value(0) : physical.first();
}

QVariantList App::devices() const
{
    QVariantList list;
    for (const Device &device : m_store.devices) {
        QString seen;
        if (device.lastSeen > 0)
            seen = QLocale().toString(QDateTime::fromSecsSinceEpoch(device.lastSeen).date(), QLocale::ShortFormat);
        list.append(QVariantMap{
            {QStringLiteral("id"), hex(device.id)},
            {QStringLiteral("name"), QString::fromStdString(device.name)},
            {QStringLiteral("seen"), seen},
            {QStringLiteral("connected"), m_connected && m_phoneName == QString::fromStdString(device.name)},
        });
    }
    return list;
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
                           .arg(QCoreApplication::applicationFilePath())
                           .toUtf8());
        }
    } else {
        QFile::remove(path);
    }
    emit changed();
}

void App::openPairing()
{
    m_pairingOpen = true;
    m_engine->setPairingOpen(true);
    m_pairingTimeout.start();
    emit changed();
}

void App::closePairing()
{
    m_pairingOpen = false;
    m_engine->setPairingOpen(false);
    m_pairingTimeout.stop();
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
    const auto found = std::ranges::find_if(m_store.devices, [&id](const Device &d) { return hex(d.id) == id; });
    if (found == m_store.devices.end())
        return;
    m_engine->removeDevice(found->id);
    m_store.devices.erase(found);
    m_store.save(m_options.storePath);
    emit changed();
}

// --- tray and window ------------------------------------------------------------------------------------

void App::createTray()
{
    m_menu = std::make_unique<QMenu>();
    m_statusAction = m_menu->addAction(QString());
    m_statusAction->setEnabled(false);
    m_menu->addSeparator();
    connect(m_menu->addAction(tr("Open")), &QAction::triggered, this, &App::showWindow);
    connect(m_menu->addAction(tr("Pair a phone")), &QAction::triggered, this, [this] {
        openPairing();
        showWindow();
    });
    m_pauseAction = m_menu->addAction(tr("Pause input"));
    m_pauseAction->setCheckable(true);
    connect(m_pauseAction, &QAction::toggled, this, &App::setPaused);
    m_menu->addSeparator();
    connect(m_menu->addAction(tr("Quit")), &QAction::triggered, qApp, &QApplication::quit);

    m_tray = new QSystemTrayIcon(this);
    m_tray->setContextMenu(m_menu.get());
    connect(m_tray, &QSystemTrayIcon::activated, this, [this](QSystemTrayIcon::ActivationReason reason) {
        if (reason == QSystemTrayIcon::Trigger)
            showWindow();
        else if (reason == QSystemTrayIcon::MiddleClick)
            setPaused(!m_paused);
    });
    updateTray();
    m_tray->show();
}

void App::updateTray()
{
    if (!m_tray)
        return;
    const QPalette palette = QApplication::palette();
    m_tray->setIcon(trayIcon(m_connected, m_paused, palette.color(QPalette::WindowText), palette.color(QPalette::Highlight)));
    const QString status = m_paused ? tr("Paused") : m_connected ? tr("Connected to %1").arg(m_phoneName) : tr("Waiting for the phone");
    m_tray->setToolTip(QStringLiteral("Symbolon: ") + status);
    m_statusAction->setText(status);
    m_pauseAction->setChecked(m_paused);
}

void App::loadWindow()
{
    m_window = std::make_unique<QQmlApplicationEngine>();
    m_window->rootContext()->setContextProperty(QStringLiteral("app"), this);
    m_window->load(QUrl(QStringLiteral("qrc:/qml/Main.qml")));
}

void App::showWindow()
{
    if (!m_window)
        loadWindow();
    if (m_window->rootObjects().isEmpty())
        return;
    auto *window = qobject_cast<QQuickWindow *>(m_window->rootObjects().constFirst());
    window->show();
    window->raise();
    window->requestActivate();
}

void App::windowClosed()
{
    // the window is rarely needed; without it the program is a good deal smaller
    QTimer::singleShot(0, this, [this] { m_window.reset(); });
    if (m_pairingOpen && !m_store.devices.empty())
        closePairing();
}

void App::grabStates(const QString &directory)
{
    QDir().mkpath(directory);
    m_store.devices.clear();
    loadWindow();
    auto *window = qobject_cast<QQuickWindow *>(m_window->rootObjects().constFirst());
    window->show();
    const auto grab = [&](const QString &name) {
        emit changed();
        QEventLoop loop;
        QTimer::singleShot(700, &loop, &QEventLoop::quit);
        loop.exec();
        window->grabWindow().save(directory + u'/' + name + QStringLiteral(".png"));
    };
    m_pairingOpen = true;
    grab(QStringLiteral("1-pairing"));
    m_pairingName = QStringLiteral("Galaxy A55");
    m_pairingCode = QStringLiteral("482913");
    grab(QStringLiteral("2-code"));
    m_pairingOpen = false;
    m_pairingCode.clear();
    m_store.devices.push_back({Id{1}, "Galaxy A55", {}, QDateTime::currentSecsSinceEpoch()});
    grab(QStringLiteral("3-waiting"));
    m_connected = true;
    m_phoneName = QStringLiteral("Galaxy A55");
    grab(QStringLiteral("4-connected"));
}

}  // namespace symbolon
