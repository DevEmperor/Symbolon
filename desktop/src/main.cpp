#include "app.h"
#include "clipboard.h"
#include "comeback.h"
#include "engine.h"
#include "installation.h"
#include "remote.h"
#include "videoencoder.h"

#include <QApplication>
#include <QCommandLineParser>
#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QLocale>
#include <QSocketNotifier>

#include <csignal>
#include <cstdio>

#ifdef __GLIBC__
#include <malloc.h>
#endif
#include <sys/prctl.h>
#include <sys/socket.h>
#include <unistd.h>

namespace {
int signalPipe[2];

void onSignal(int)
{
    symbolon::Comeback::over();
    // Without systemd the files of an AppImage may be gone before the end is reached, see Installation::outlast(). That is no crash to report
    if (symbolon::Installation::portable())
        prctl(PR_SET_DUMPABLE, 0);
    const char one = 1;
    [[maybe_unused]] const ssize_t n = write(signalPipe[1], &one, 1);
}

// Ctrl+C and logging out end the program properly: held buttons are released, the phone is told.
void quitOnSignals(QApplication &app)
{
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, signalPipe) != 0)
        return;
    auto *notifier = new QSocketNotifier(signalPipe[0], QSocketNotifier::Read, &app);
    QObject::connect(notifier, &QSocketNotifier::activated, &app, &QApplication::quit);
    std::signal(SIGINT, onSignal);
    std::signal(SIGTERM, onSignal);
    std::signal(SIGPIPE, SIG_IGN);
}

void notify(const QString &text)
{
    QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.Notifications"), QStringLiteral("/org/freedesktop/Notifications"),
                                                       QStringLiteral("org.freedesktop.Notifications"), QStringLiteral("Notify"));
    call << QStringLiteral("Symbolon") << 0u << QStringLiteral("net.devemperor.Symbolon") << text << QString() << QStringList() << QVariantMap() << -1;
    QDBusConnection::sessionBus().call(call, QDBus::Block, 1000);
}

struct Options {
    QCommandLineOption phone{QStringLiteral("phone"), QStringLiteral("The phone a command is meant for, if there are several"), QStringLiteral("name")};
    QCommandLineOption background{QStringLiteral("background"), QStringLiteral("Start in the tray without a window")};
    QCommandLineOption log{QStringLiteral("log"), QStringLiteral("For tests: write events to <file> instead of moving the pointer"), QStringLiteral("file")};
    QCommandLineOption port{QStringLiteral("port"), QStringLiteral("Port for UDP and TCP (default 47820)"), QStringLiteral("port")};
    QCommandLineOption store{QStringLiteral("store"), QStringLiteral("File with the paired phones"), QStringLiteral("file"), symbolon::Store::defaultPath()};
    QCommandLineOption accept{QStringLiteral("accept-all"), QStringLiteral("For tests, only with --log: confirm pairings without asking")};
    QCommandLineOption after{QStringLiteral("after"), QString(), QStringLiteral("process")};  // an update: waits for the old version to end
    QCommandLineOption again{QStringLiteral("again")};  // the program before this one has crashed

    void addTo(QCommandLineParser &parser)
    {
        after.setFlags(QCommandLineOption::HiddenFromHelp);
        again.setFlags(QCommandLineOption::HiddenFromHelp);
        parser.setApplicationDescription(QStringLiteral("Connects this PC with an Android phone.\n\n") + symbolon::Remote::help());
        parser.addHelpOption();
        parser.addVersionOption();
        parser.addOptions({phone, background, log, port, store, accept, after, again});
        parser.addPositionalArgument(QStringLiteral("command"), QStringLiteral("One of the commands above"), QStringLiteral("[command]"));
    }
};

// A variable that is only meant for the start of this program, not for the ones that it starts later.
struct Lent {
    const char *const name;
    const bool there = qEnvironmentVariableIsSet(name);
    const QByteArray before = qgetenv(name);

    explicit Lent(const char *variable) : name(variable) {}
    void giveBack() const { there ? (void)qputenv(name, before) : (void)qunsetenv(name); }
};
}  // namespace

int main(int argc, char *argv[])
{
    symbolon::Installation::begin();
    QCoreApplication::setApplicationName(QStringLiteral("symbolon"));
    QCoreApplication::setApplicationVersion(QStringLiteral(SYMBOLON_VERSION));
    // the program speaks English everywhere, numbers and times stay as the user is used to them
    Options options;
    QCommandLineParser parser;
    options.addTo(parser);
    QString appWanted;

    {
        // Commands for the running program need no window system and answer at once.
        QCoreApplication small(argc, argv);
        // everything after "run" belongs to the other command, also what looks like an option
        if (QStringList rest = QCoreApplication::arguments().mid(1); rest.value(0) == QLatin1String("run")) {
            rest.removeFirst();
            if (rest.value(0) == QLatin1String("--"))
                rest.removeFirst();
            return symbolon::Remote::run(rest);
        }
        parser.process(small);
        if (!parser.positionalArguments().isEmpty()) {
            QString answer;
            const int code = symbolon::Remote::ask(parser.positionalArguments(), parser.value(options.phone), answer);
            const QString command = parser.positionalArguments().first();
            // an app of the phone in the menu of the desktop starts this program as well
            appWanted = command == QLatin1String("app") ? parser.positionalArguments().mid(1).join(u' ') : QString();
            if (code >= 0 || appWanted.isEmpty()) {
                if (code < 0)
                    answer = QStringLiteral("Symbolon is not running.\n");
                std::fputs(qPrintable(answer), code == 0 ? stdout : stderr);
                // the menu of a file manager shows no output
                static const QStringList fromMenus{QStringLiteral("send"), QStringLiteral("open"), QStringLiteral("share"), QStringLiteral("app")};
                if (code != 0 && !isatty(STDERR_FILENO) && fromMenus.contains(command))
                    notify(answer.trimmed());
                return code < 0 ? 1 : code;
            }
        }
        if (parser.isSet(options.after))
            symbolon::Installation::waitFor(parser.value(options.after).toLongLong());
        // a test is about the file that was started, except for the one about this
        if (!parser.isSet(options.log) || qEnvironmentVariableIsSet("SYMBOLON_TEST_RELEASES"))
            symbolon::Installation::handOver(QCoreApplication::arguments().mid(1));
    }

#ifdef __GLIBC__
    // Otherwise every thread gets a heap of its own, and what is freed there stays with this program. Pictures do not go into a heap at all
    mallopt(M_ARENA_MAX, 2);
    mallopt(M_MMAP_THRESHOLD, 1 << 20);
    mallopt(M_TRIM_THRESHOLD, 1 << 20);
#endif

    const Lent platform("QT_QPA_PLATFORM"), theme("QT_QPA_PLATFORMTHEME");
    // GNOME hides the clipboard from programs in the background. Its X11 side does not.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM") && !qEnvironmentVariableIsEmpty("WAYLAND_DISPLAY") && !qEnvironmentVariableIsEmpty("DISPLAY")
        && !symbolon::Clipboard::waylandOffersIt())
        qputenv("QT_QPA_PLATFORM", "xcb");
    // The AppImage cannot load the dialogs of the desktop itself, so it asks the desktop to show them.
    if (symbolon::Installation::portable())
        qputenv("QT_QPA_PLATFORMTHEME", "xdgdesktopportal");

    QApplication application(argc, argv);
    platform.giveBack();
    theme.giveBack();
    QApplication::setApplicationDisplayName(QStringLiteral("Symbolon"));
    QApplication::setDesktopFileName(QStringLiteral("net.devemperor.Symbolon"));
    QApplication::setQuitOnLastWindowClosed(false);
    qRegisterMetaType<symbolon::Device>();
    qRegisterMetaType<symbolon::Id>();

    symbolon::Options setup;
    setup.storePath = parser.value(options.store);
    setup.logPath = parser.value(options.log);
    setup.port = static_cast<quint16>(parser.value(options.port).toUInt());
    setup.background = parser.isSet(options.background) || !appWanted.isEmpty();
    setup.again = parser.isSet(options.again);
    setup.acceptAll = parser.isSet(options.accept);

    QDBusConnection bus = QDBusConnection::sessionBus();
    if (bus.isConnected() && !bus.registerService(symbolon::Remote::kService) && setup.logPath.isEmpty()) {
        QDBusInterface(symbolon::Remote::kService, QStringLiteral("/"), symbolon::Remote::kService).call(QStringLiteral("show"));
        return 0;
    }

    // a driver of a graphics card is the most likely reason for a crash
    if (setup.again)
        symbolon::VideoEncoder::avoidCards();
    symbolon::App app(setup);
    auto *remote = new symbolon::Remote(&app);
    bus.registerObject(QStringLiteral("/"), remote, QDBusConnection::ExportAllSlots);
    quitOnSignals(application);
    symbolon::Installation::outlast();
    app.begin();
    if (QString answer; !appWanted.isEmpty())
        remote->command({QStringLiteral("app"), appWanted}, parser.value(options.phone), {}, answer);
    // a crash in a test has to be noticed, except in the one about this
    if (setup.logPath.isEmpty() || qEnvironmentVariableIsSet("SYMBOLON_TEST_COMEBACK"))
        symbolon::Comeback::begin();
    const int code = QApplication::exec();
    symbolon::Comeback::over();
    return code;
}
