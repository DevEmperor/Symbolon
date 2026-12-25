#include "windowlayer.h"

#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QGuiApplication>
#include <QJsonArray>
#include <QJsonDocument>
#include <QStandardPaths>
#include <QTemporaryFile>
#include <QWindow>

namespace symbolon::WindowLayer {

namespace {
const auto kService = QStringLiteral("org.kde.KWin");
const auto kPath = QStringLiteral("/Scripting");
const auto kInterface = QStringLiteral("org.kde.kwin.Scripting");

bool onWayland() { return QGuiApplication::platformName().startsWith(QLatin1String("wayland")); }

bool hasKWin()
{
    const QDBusConnection bus = QDBusConnection::sessionBus();
    return bus.isConnected() && bus.interface()->isServiceRegistered(kService);
}

QByteArray quoted(const QStringList &words) { return QJsonDocument(QJsonArray::fromStringList(words)).toJson(QJsonDocument::Compact); }

// KWin reads the script from a file, runs it once and forgets it again. `parent` has to live that long.
void run(const QByteArray &script, const QString &name, QObject *parent)
{
    auto *file = new QTemporaryFile(QStandardPaths::writableLocation(QStandardPaths::RuntimeLocation) + QStringLiteral("/symbolon-XXXXXX.js"), parent);
    if (!file->open())
        return delete file;
    file->write("const windows = workspace.windowList ? workspace.windowList() : workspace.clientList()\n" + script);
    file->close();
    QDBusConnection bus = QDBusConnection::sessionBus();
    const auto call = [](const QString &method) { return QDBusMessage::createMethodCall(kService, kPath, kInterface, method); };
    QDBusMessage unload = call(QStringLiteral("unloadScript"));
    unload << name;
    bus.asyncCall(unload);
    QDBusMessage load = call(QStringLiteral("loadScript"));
    load << file->fileName() << name;
    auto *watcher = new QDBusPendingCallWatcher(bus.asyncCall(load, 3000), parent);
    QObject::connect(watcher, &QDBusPendingCallWatcher::finished, parent, [watcher, file, unload] {
        watcher->deleteLater();
        const QDBusPendingReply<int> number = *watcher;
        if (number.isError() || number.value() < 0)
            return file->deleteLater();
        QDBusMessage run = QDBusMessage::createMethodCall(kService, QStringLiteral("/Scripting/Script%1").arg(number.value()), QStringLiteral("org.kde.kwin.Script"), QStringLiteral("run"));
        auto *ran = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(run, 3000), file);
        QObject::connect(ran, &QDBusPendingCallWatcher::finished, file, [file, unload] {
            QDBusConnection::sessionBus().asyncCall(unload);
            file->deleteLater();
        });
    });
}
}  // namespace

bool possible() { return onWayland() ? hasKWin() : QGuiApplication::platformName() == QLatin1String("xcb"); }

void keepAbove(QWindow *window, bool on)
{
    if (!window || !possible())
        return;
    if (!onWayland())
        return window->setFlag(Qt::WindowStaysOnTopHint, on);
    // it finds the window by this process and its title, to which Qt adds the name of the program, and KWin a number if there are two
    run("const [title, program] = " + quoted({window->title(), QGuiApplication::applicationDisplayName()}) + "\n"
        "const own = caption => { const name = caption.replace(/ <\\d+>$/, ''); return name === title || name.startsWith(title + ' ') && name.endsWith(' ' + program) }\n"
        "for (const window of windows)\n"
        "    if (window.pid === " + QByteArray::number(QCoreApplication::applicationPid()) + " && own(window.caption))\n"
        "        window.keepAbove = " + (on ? "true" : "false") + "\n",
        QStringLiteral("symbolon-keep-above"), window);
}

bool canBringForward() { return hasKWin(); }

void bringForward(uint process, const QString &program, QObject *parent)
{
    // from a Flatpak, somebody else speaks on the bus, and only its name helps
    run("const [program] = " + quoted({program}) + "\n"
        "const its = windows.filter(w => w.normalWindow && (w.pid === " + QByteArray::number(process) + " || program.length > 0 && w.desktopFileName === program))\n"
        "const window = its[its.length - 1]\n"
        "if (window) {\n"
        "    window.minimized = false\n"
        "    if (workspace.windowList) workspace.activeWindow = window\n"
        "    else workspace.activeClient = window\n"
        "}\n",
        QStringLiteral("symbolon-bring-forward"), parent);
}

}  // namespace symbolon::WindowLayer
