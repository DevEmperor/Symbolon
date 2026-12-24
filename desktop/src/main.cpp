#include "app.h"
#include "clipboard.h"
#include "engine.h"
#include "installation.h"
#include "remote.h"

#include <QApplication>
#include <QCommandLineParser>
#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QLocale>
#include <QSocketNotifier>

#include <csignal>
#include <cstdio>

#include <sys/socket.h>
#include <unistd.h>

namespace {
int signalPipe[2];

void onSignal(int)
{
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

    void addTo(QCommandLineParser &parser)
    {
        after.setFlags(QCommandLineOption::HiddenFromHelp);
        parser.setApplicationDescription(QStringLiteral("Connects this PC with an Android phone.\n\n") + symbolon::Remote::help());
        parser.addHelpOption();
        parser.addVersionOption();
        parser.addOptions({phone, background, log, port, store, accept, after});
        parser.addPositionalArgument(QStringLiteral("command"), QStringLiteral("One of the commands above"), QStringLiteral("[command]"));
    }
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
            if (code < 0)
                answer = QStringLiteral("Symbolon is not running.\n");
            std::fputs(qPrintable(answer), code == 0 ? stdout : stderr);
            // the menu of a file manager shows no output
            const QString command = parser.positionalArguments().first();
            if (code != 0 && !isatty(STDERR_FILENO) && (command == QLatin1String("send") || command == QLatin1String("open") || command == QLatin1String("share")))
                notify(answer.trimmed());
            return code < 0 ? 1 : code;
        }
        if (parser.isSet(options.after))
            symbolon::Installation::waitFor(parser.value(options.after).toLongLong());
        // a test is about the file that was started, except for the one about this
        if (!parser.isSet(options.log) || qEnvironmentVariableIsSet("SYMBOLON_TEST_RELEASES"))
            symbolon::Installation::handOver(QCoreApplication::arguments().mid(1));
    }

    // GNOME hides the clipboard from programs in the background. Its X11 side does not.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM") && !qEnvironmentVariableIsEmpty("WAYLAND_DISPLAY") && !qEnvironmentVariableIsEmpty("DISPLAY")
        && !symbolon::Clipboard::waylandOffersIt())
        qputenv("QT_QPA_PLATFORM", "xcb");

    QApplication application(argc, argv);
    QApplication::setApplicationDisplayName(QStringLiteral("Symbolon"));
    QApplication::setDesktopFileName(QStringLiteral("net.devemperor.Symbolon"));
    QApplication::setQuitOnLastWindowClosed(false);
    qRegisterMetaType<symbolon::Device>();
    qRegisterMetaType<symbolon::Id>();

    symbolon::Options setup;
    setup.storePath = parser.value(options.store);
    setup.logPath = parser.value(options.log);
    setup.port = static_cast<quint16>(parser.value(options.port).toUInt());
    setup.background = parser.isSet(options.background);
    setup.acceptAll = parser.isSet(options.accept);

    QDBusConnection bus = QDBusConnection::sessionBus();
    if (bus.isConnected() && !bus.registerService(symbolon::Remote::kService) && setup.logPath.isEmpty()) {
        QDBusInterface(symbolon::Remote::kService, QStringLiteral("/"), symbolon::Remote::kService).call(QStringLiteral("show"));
        return 0;
    }

    symbolon::App app(setup);
    bus.registerObject(QStringLiteral("/"), new symbolon::Remote(&app), QDBusConnection::ExportAllSlots);
    quitOnSignals(application);
    app.begin();
    return QApplication::exec();
}
