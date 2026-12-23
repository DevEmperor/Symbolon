#include "app.h"
#include "engine.h"

#include <QApplication>
#include <QCommandLineParser>
#include <QDBusConnection>
#include <QDBusInterface>
#include <QLibraryInfo>
#include <QLocale>
#include <QTranslator>

#include <csignal>

#include <sys/socket.h>
#include <unistd.h>

#include <QSocketNotifier>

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
}
}  // namespace

// Lets a second start bring up the window of the running program.
class Remote : public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "net.devemperor.Symbolon")
public:
    explicit Remote(symbolon::App *app) : QObject(app), m_app(app) {}
public slots:
    void show() { m_app->showWindow(); }

private:
    symbolon::App *m_app;
};

int main(int argc, char *argv[])
{
    QApplication application(argc, argv);
    QApplication::setApplicationName(QStringLiteral("symbolon"));
    QApplication::setApplicationDisplayName(QStringLiteral("Symbolon"));
    QApplication::setApplicationVersion(QStringLiteral(SYMBOLON_VERSION));
    QApplication::setDesktopFileName(QStringLiteral("net.devemperor.Symbolon"));
    QApplication::setQuitOnLastWindowClosed(false);
    qRegisterMetaType<symbolon::Device>();
    qRegisterMetaType<symbolon::Id>();

    QTranslator translator;
    if (translator.load(QLocale(), QStringLiteral("symbolon"), QStringLiteral("_"), QStringLiteral(":/i18n")))
        QApplication::installTranslator(&translator);

    QCommandLineParser parser;
    parser.addHelpOption();
    parser.addVersionOption();
    const QCommandLineOption background(QStringLiteral("background"), QStringLiteral("Start in the tray without a window."));
    const QCommandLineOption log(QStringLiteral("log"), QStringLiteral("For tests: write events to <file> instead of moving the pointer."), QStringLiteral("file"));
    const QCommandLineOption port(QStringLiteral("port"), QStringLiteral("UDP port (default 47820)."), QStringLiteral("port"));
    const QCommandLineOption store(QStringLiteral("store"), QStringLiteral("File with the paired phones."), QStringLiteral("file"), symbolon::Store::defaultPath());
    const QCommandLineOption accept(QStringLiteral("accept-all"), QStringLiteral("For tests, only with --log: confirm pairings without asking."));
    const QCommandLineOption shots(QStringLiteral("shots"), QStringLiteral("For tests: save pictures of the window to <directory>."), QStringLiteral("directory"));
    parser.addOptions({background, log, port, store, accept, shots});
    parser.process(application);

    symbolon::Options options;
    options.storePath = parser.value(store);
    options.logPath = parser.value(log);
    options.port = static_cast<quint16>(parser.value(port).toUInt());
    options.background = parser.isSet(background);
    options.acceptAll = parser.isSet(accept);

    const bool test = !options.logPath.isEmpty() || parser.isSet(shots);
    QDBusConnection bus = QDBusConnection::sessionBus();
    const QString service = QStringLiteral("net.devemperor.Symbolon");
    if (!test && bus.isConnected() && !bus.registerService(service)) {
        QDBusInterface(service, QStringLiteral("/"), service).call(QStringLiteral("show"));
        return 0;
    }

    symbolon::App app(options);
    if (parser.isSet(shots)) {
        app.grabStates(parser.value(shots));
        return 0;
    }
    if (!test)
        bus.registerObject(QStringLiteral("/"), new Remote(&app), QDBusConnection::ExportAllSlots);
    quitOnSignals(application);
    app.begin();
    return QApplication::exec();
}

#include "main.moc"
