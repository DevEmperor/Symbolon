#include "desktop.h"

#include "engine.h"

#include <KSystemClipboard>

#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusReply>
#include <QDBusVariant>
#include <QDebug>
#include <QGuiApplication>
#include <QMimeData>
#include <QScreen>
#include <QSettings>
#include <QStandardPaths>

#include <cstring>

#include <linux/input-event-codes.h>
#include <sys/mman.h>
#include <unistd.h>
#include <wayland-client.h>

namespace symbolon {

namespace {
// The pointer moves in quarters of a pixel: smoother when aiming slowly. KWin multiplies the movement of
// this one device by 1/4 again (flat profile, factor = 1 + pointerAcceleration).
constexpr double kUnitsPerPixel = 4;

const auto kKWin = QStringLiteral("org.kde.KWin");
const auto kInputDevice = QStringLiteral("org.kde.KWin.InputDevice");
const auto kKeyboard = QStringLiteral("org.kde.keyboard");
const auto kLayoutsPath = QStringLiteral("/Layouts");
const auto kLayouts = QStringLiteral("org.kde.KeyboardLayouts");

QDBusMessage setInputProperty(const QString &path, const QString &name, const QVariant &value)
{
    QDBusMessage message = QDBusMessage::createMethodCall(kKWin, path, QStringLiteral("org.freedesktop.DBus.Properties"), QStringLiteral("Set"));
    message << kInputDevice << name << QVariant::fromValue(QDBusVariant(value));
    return QDBusConnection::sessionBus().call(message, QDBus::Block, 500);
}
}  // namespace

Desktop::Desktop(Engine *engine, bool dryRun, QObject *parent) : QObject(parent), m_engine(engine), m_dryRun(dryRun)
{
    connect(engine, &Engine::outputOpened, this, [this](const QString &node) {
        if (!node.isEmpty())
            configureMouse(node);
    });
    connect(engine, &Engine::actionRequested, this, &Desktop::performAction);
    connect(engine, &Engine::deskTask, this, &Desktop::performTask);
    connect(engine, &Engine::clipboardReceived, this, [this](const QString &text) {
        if (m_dryRun) {
            m_engine->note("clipboard " + text.toStdString());
            return;
        }
        m_restoreTimer.stop();
        m_clipboardBorrowed = false;
        m_savedClipboard.reset();
        auto *data = new QMimeData;
        data->setText(text);
        KSystemClipboard::instance()->setMimeData(data, QClipboard::Clipboard);
    });
    connect(engine, &Engine::clipboardWanted, this, [this] {
        m_engine->sendClipboard(m_dryRun ? QStringLiteral("Zwischenablage des PCs") : KSystemClipboard::instance()->text(QClipboard::Clipboard));
    });
    m_restoreTimer.setSingleShot(true);
    m_restoreTimer.setInterval(700);
    connect(&m_restoreTimer, &QTimer::timeout, this, &Desktop::restoreClipboard);
}

Desktop::~Desktop() = default;

void Desktop::begin()
{
    KSystemClipboard::instance();  // needs a moment to learn what is on the clipboard
    loadKeymap();
    QDBusConnection bus = QDBusConnection::sessionBus();
    bus.connect(kKeyboard, kLayoutsPath, kLayouts, QStringLiteral("layoutChanged"), this, SLOT(layoutChanged(uint)));
    bus.connect(kKeyboard, kLayoutsPath, kLayouts, QStringLiteral("layoutListChanged"), this, SLOT(layoutListChanged()));
    QDBusInterface layouts(kKeyboard, kLayoutsPath, kLayouts);
    layouts.setTimeout(500);
    if (const QDBusReply<uint> reply = layouts.call(QStringLiteral("getLayout")); reply.isValid())
        layoutChanged(reply.value());

    connect(qGuiApp, &QGuiApplication::primaryScreenChanged, this, &Desktop::sendScreen);
    sendScreen();
}

void Desktop::layoutChanged(uint index) { m_engine->setActiveLayout(static_cast<int>(index)); }

void Desktop::layoutListChanged()
{
    // the compositor loads its new keymap a moment later
    QTimer::singleShot(500, this, &Desktop::loadKeymap);
}

void Desktop::loadKeymap()
{
    if (const std::string keymap = compositorKeymap(); !keymap.empty()) {
        m_engine->setKeymap(keymap);
        return;
    }
    // no Wayland: the names from the KDE settings, or the plain default
    const QSettings settings(QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation) + QStringLiteral("/kxkbrc"), QSettings::IniFormat);
    const auto value = [&settings](const char *key) {
        return settings.value(QStringLiteral("Layout/") + QLatin1StringView(key)).toStringList().join(u',').toStdString();
    };
    const std::string layouts = value("LayoutList");
    m_engine->setKeymapNames("pc105", layouts.empty() ? "us" : layouts, value("VariantList"), value("Options"));
}

void Desktop::sendScreen()
{
    const QScreen *screen = QGuiApplication::primaryScreen();
    if (!screen)
        return;
    m_engine->setScreen(screen->size().width(), screen->size().height());
    connect(screen, &QScreen::geometryChanged, this, &Desktop::sendScreen, Qt::UniqueConnection);
}

void Desktop::configureMouse(const QString &node, int attempt)
{
    const QString path = QStringLiteral("/org/kde/KWin/InputDevice/") + node;
    const QDBusMessage first = setInputProperty(path, QStringLiteral("pointerAccelerationProfileFlat"), true);
    if (first.type() == QDBusMessage::ErrorMessage) {
        // KWin needs a moment to notice a new device; other desktops never answer and keep whole pixels
        if (attempt < 20)
            QTimer::singleShot(100, this, [this, node, attempt] { configureMouse(node, attempt + 1); });
        else
            qInfo("No KWin device for the mouse (%s); using whole pixels", qPrintable(first.errorMessage()));
        return;
    }
    setInputProperty(path, QStringLiteral("naturalScroll"), false);  // the phone decides about the direction
    setInputProperty(path, QStringLiteral("leftHanded"), false);
    setInputProperty(path, QStringLiteral("middleEmulation"), false);
    setInputProperty(path, QStringLiteral("scrollFactor"), 1.0);
    const QDBusMessage speed = setInputProperty(path, QStringLiteral("pointerAcceleration"), 1.0 / kUnitsPerPixel - 1.0);
    if (speed.type() != QDBusMessage::ErrorMessage)
        m_engine->setUnitsPerPixel(kUnitsPerPixel);
}

void Desktop::performAction(int action)
{
    if (m_dryRun) {
        m_engine->note("action " + std::to_string(action));
        return;
    }
    if (action == Engine::LockScreen) {
        QDBusConnection::sessionBus().asyncCall(QDBusMessage::createMethodCall(
            QStringLiteral("org.freedesktop.ScreenSaver"), QStringLiteral("/ScreenSaver"), QStringLiteral("org.freedesktop.ScreenSaver"), QStringLiteral("Lock")));
        return;
    }
    QString shortcut;
    std::vector<uint16_t> keys;  // the usual keys on other desktops
    switch (action) {
    case Engine::DesktopLeft:
        shortcut = QStringLiteral("Switch One Desktop to the Left");
        keys = {KEY_LEFTCTRL, KEY_LEFTALT, KEY_LEFT};
        break;
    case Engine::DesktopRight:
        shortcut = QStringLiteral("Switch One Desktop to the Right");
        keys = {KEY_LEFTCTRL, KEY_LEFTALT, KEY_RIGHT};
        break;
    case Engine::Overview:
        shortcut = QStringLiteral("Overview");
        keys = {KEY_LEFTMETA};
        break;
    case Engine::ShowDesktop:
        shortcut = QStringLiteral("Show Desktop");
        keys = {KEY_LEFTMETA, KEY_D};
        break;
    default:
        return;
    }
    QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.kde.kglobalaccel"), QStringLiteral("/component/kwin"),
                                                       QStringLiteral("org.kde.kglobalaccel.Component"), QStringLiteral("invokeShortcut"));
    call << shortcut;
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call, 1000), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher, keys] {
        if (watcher->isError())
            m_engine->pressKeys(keys);
        watcher->deleteLater();
    });
}

void Desktop::performTask(int token, int task, int number, const QString &text)
{
    switch (task) {
    case Engine::SwitchLayout: {
        if (m_dryRun) {
            m_engine->note("layout " + std::to_string(number));
            layoutChanged(static_cast<uint>(number));
            break;
        }
        QDBusInterface layouts(kKeyboard, kLayoutsPath, kLayouts);
        layouts.setTimeout(400);
        layouts.call(QStringLiteral("setLayout"), static_cast<uint>(number));
        break;
    }
    case Engine::PasteText: {
        if (m_dryRun) {
            m_engine->note("paste " + text.toStdString());
            break;
        }
        auto *clipboard = KSystemClipboard::instance();
        m_restoreTimer.stop();
        if (!m_clipboardBorrowed) {
            m_savedClipboard = std::make_unique<QMimeData>();
            if (const QMimeData *current = clipboard->mimeData(QClipboard::Clipboard)) {
                qsizetype size = 0;
                for (const QString &format : current->formats()) {
                    const QByteArray bytes = current->data(format);
                    size += bytes.size();
                    if (size > 20'000'000)
                        break;
                    m_savedClipboard->setData(format, bytes);
                }
            }
            m_clipboardBorrowed = true;
        }
        auto *data = new QMimeData;
        data->setText(text);
        data->setData(QStringLiteral("x-kde-passwordManagerHint"), "secret");  // stays out of the clipboard history
        clipboard->setMimeData(data, QClipboard::Clipboard);
        break;
    }
    case Engine::RestoreClipboard:
        m_restoreTimer.start();
        break;
    default:
        break;
    }
    m_engine->deskTaskDone(token);
}

void Desktop::restoreClipboard()
{
    if (!m_clipboardBorrowed)
        return;
    m_clipboardBorrowed = false;
    if (m_savedClipboard && !m_savedClipboard->formats().isEmpty())
        KSystemClipboard::instance()->setMimeData(m_savedClipboard.release(), QClipboard::Clipboard);
    else
        KSystemClipboard::instance()->clear(QClipboard::Clipboard);
    m_savedClipboard.reset();
}

// --- the compositor's keymap ----------------------------------------------------------------------------

namespace {
struct KeymapRequest {
    wl_seat *seat = nullptr;
    std::string text;
};

void keymapArrived(void *data, wl_keyboard *, uint32_t format, int32_t fd, uint32_t size)
{
    if (format == WL_KEYBOARD_KEYMAP_FORMAT_XKB_V1 && size > 1) {
        void *memory = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0);
        if (memory != MAP_FAILED) {
            static_cast<KeymapRequest *>(data)->text.assign(static_cast<const char *>(memory), strnlen(static_cast<const char *>(memory), size));
            munmap(memory, size);
        }
    }
    close(fd);
}

const wl_keyboard_listener kKeyboardListener = {
    .keymap = keymapArrived,
    .enter = [](void *, wl_keyboard *, uint32_t, wl_surface *, wl_array *) {},
    .leave = [](void *, wl_keyboard *, uint32_t, wl_surface *) {},
    .key = [](void *, wl_keyboard *, uint32_t, uint32_t, uint32_t, uint32_t) {},
    .modifiers = [](void *, wl_keyboard *, uint32_t, uint32_t, uint32_t, uint32_t, uint32_t) {},
    .repeat_info = [](void *, wl_keyboard *, int32_t, int32_t) {},
};

const wl_registry_listener kRegistryListener = {
    .global =
        [](void *data, wl_registry *registry, uint32_t name, const char *interface, uint32_t) {
            auto *request = static_cast<KeymapRequest *>(data);
            if (!request->seat && std::strcmp(interface, wl_seat_interface.name) == 0)
                request->seat = static_cast<wl_seat *>(wl_registry_bind(registry, name, &wl_seat_interface, 1));
        },
    .global_remove = [](void *, wl_registry *, uint32_t) {},
};
}  // namespace

std::string compositorKeymap()
{
    // A short connection of its own; Qt has the keymap as well but does not hand it out.
    wl_display *display = wl_display_connect(nullptr);
    if (!display)
        return {};
    KeymapRequest request;
    wl_registry *registry = wl_display_get_registry(display);
    wl_registry_add_listener(registry, &kRegistryListener, &request);
    wl_display_roundtrip(display);
    if (request.seat) {
        wl_keyboard *keyboard = wl_seat_get_keyboard(request.seat);
        wl_keyboard_add_listener(keyboard, &kKeyboardListener, &request);
        wl_display_roundtrip(display);
        wl_keyboard_destroy(keyboard);
        wl_seat_destroy(request.seat);
    }
    wl_registry_destroy(registry);
    wl_display_disconnect(display);
    return request.text;
}

}  // namespace symbolon
