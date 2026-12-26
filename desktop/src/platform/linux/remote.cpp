#include "remote.h"

#include "app.h"
#include "appcast.h"
#include "calls.h"
#include "commands.h"
#include "dolphin.h"
#include "localsend.h"
#include "quickshare.h"
#include "notes.h"
#include "phonefiles.h"
#include "phonenotifications.h"
#include "share.h"
#include "transfers.h"
#include "webshare.h"

#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QDateTime>
#include <QDir>
#include <QElapsedTimer>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QMetaMethod>
#include <QUrl>

#include <algorithm>
#include <cerrno>
#include <csignal>
#include <cstdio>
#include <cstring>

#include <sys/wait.h>
#include <unistd.h>

namespace symbolon {

const QString Remote::kService = QStringLiteral("net.devemperor.Symbolon");

Remote::Remote(App *app) : QObject(app), m_app(app) {}

void Remote::show() { m_app->fetchWindow(); }

QString Remote::help()
{
    return QStringLiteral(
        "Commands for the running program:\n"
        "  status [json]      Shows the paired phones, for a script as JSON\n"
        "  connect            Connects the phone again\n"
        "  disconnect         Disconnects it until it is connected again by hand\n"
        "  send FILE...       Sends files and folders to the phone\n"
        "  open LINK          Opens a link on the phone; tel:NUMBER goes to its dialer\n"
        "  text TEXT          Puts a text on the clipboard of the phone\n"
        "  clipboard          Sends the clipboard of this PC\n"
        "  ring [stop]        Lets the phone ring\n"
        "  ping [TEXT]        Shows a message on the phone\n"
        "  notify TITLE [TEXT]\n"
        "                     Shows a notification on the phone that stays there\n"
        "  run COMMAND...     Runs a command here and tells the phone when it has ended\n"
        "  note TEXT          Writes a note that is on this PC and on the phones\n"
        "  call NUMBER        Calls somebody with the phone\n"
        "  sms NUMBER TEXT    Sends an SMS\n"
        "  screen             Shows the screen of the phone in a window\n"
        "  app NAME           Opens an app of the phone in a window\n"
        "  panel              Opens the small panel of the tray, or closes it. Useful for a shortcut\n"
        "  window             Opens the window, or closes it. Useful for a shortcut\n"
        "  clips              Opens the clipboard history, where Enter copies. Useful for a shortcut\n"
        "  share [FILE...]    Shares files with any device, by a QR code\n"
        "  quickshare [DEVICE FILE...]\n"
        "                     Sends files to a phone with Quick Share, or lists the ones nearby\n"
        "  localsend [DEVICE FILE...]\n"
        "                     The same with LocalSend\n");
}

int Remote::run(const QStringList &command)
{
    if (command.isEmpty()) {
        std::fputs("Which command? For example: symbolon run make\n", stderr);
        return 2;
    }
    QElapsedTimer time;
    time.start();
    std::vector<QByteArray> words;
    for (const QString &word : command)
        words.push_back(word.toLocal8Bit());
    std::vector<char *> arguments;
    for (QByteArray &word : words)
        arguments.push_back(word.data());
    arguments.push_back(nullptr);
    const pid_t child = ::fork();
    if (child < 0)
        return 1;
    if (child == 0) {
        ::execvp(arguments[0], arguments.data());
        std::fprintf(stderr, "%s: %s\n", arguments[0], std::strerror(errno));
        ::_exit(127);
    }
    // Ctrl+C is for the command. Whoever stops it wants to hear nothing on the phone.
    std::signal(SIGINT, SIG_IGN);
    std::signal(SIGQUIT, SIG_IGN);
    int state = 0;
    while (::waitpid(child, &state, 0) < 0 && errno == EINTR) {}
    const int code = WIFEXITED(state) ? WEXITSTATUS(state) : 128 + WTERMSIG(state);
    if (code == 128 + SIGINT || code == 127)
        return code;
    const qint64 seconds = time.elapsed() / 1000;
    const QString length = seconds < 60 ? QStringLiteral("%1 s").arg(seconds) : seconds < 3600 ? QStringLiteral("%1 min %2 s").arg(seconds / 60).arg(seconds % 60)
                                                                                              : QStringLiteral("%1 h %2 min").arg(seconds / 3600).arg(seconds / 60 % 60);
    QString answer;
    const QString what = command.join(u' ').left(200);
    if (ask({QStringLiteral("notify"), code == 0 ? QStringLiteral("Finished: ") + what : QStringLiteral("Failed: ") + what,
             code == 0 ? QStringLiteral("After %1").arg(length) : QStringLiteral("After %1, with code %2").arg(length).arg(code)}, {}, answer) != 0)
        std::fprintf(stderr, "symbolon: The phone was not told. %s", answer.isEmpty() ? "Symbolon is not running.\n" : qPrintable(answer));
    return code;
}

int Remote::ask(const QStringList &arguments, const QString &phone, QString &answer)
{
    QDBusMessage call = QDBusMessage::createMethodCall(kService, QStringLiteral("/"), kService, QStringLiteral("command"));
    call << arguments << phone << QDir::currentPath();
    const QDBusMessage reply = QDBusConnection::sessionBus().call(call, QDBus::Block, 5000);
    if (reply.type() != QDBusMessage::ReplyMessage || reply.arguments().size() < 2)
        return -1;
    answer = reply.arguments().at(1).toString();
    return reply.arguments().at(0).toInt();
}

Phone *Remote::find(const QString &nameOrHost) const
{
    for (QObject *object : m_app->phones()) {
        auto *phone = static_cast<Phone *>(object);
        if (Dolphin::host(phone) == nameOrHost || phone->name().compare(nameOrHost, Qt::CaseInsensitive) == 0)
            return phone;
    }
    return nullptr;
}

QVariantMap Remote::connectedPhones()
{
    QVariantMap phones;
    for (QObject *object : m_app->phones()) {
        if (const auto *phone = static_cast<Phone *>(object); phone->connected())
            phones[Dolphin::host(phone)] = phone->name();
    }
    return phones;
}

void Remote::storage(const QString &nameOrHost, QString &address, QString &name, QString &problem)
{
    Phone *phone = find(nameOrHost);
    if (!phone) {
        problem = QStringLiteral("This phone is not paired any more");
        return;
    }
    name = phone->name();
    const QString can = phone->can().value(QStringLiteral("files"), QStringLiteral("yes")).toString();
    if (!phone->connected())
        problem = QStringLiteral("%1 is not connected").arg(name);
    else if (can != QLatin1String("yes"))
        problem = QStringLiteral("%1 does not allow access to its files. You can change that in the settings of Symbolon on the phone.").arg(name);
    else if (const QUrl url = phone->files()->serve({}); url.isValid())
        address = url.toString(QUrl::FullyEncoded);
    else
        problem = QStringLiteral("The files of %1 could not be reached").arg(name);
}

// Tests press the buttons of the window this way: test-call messages open 4, test-read files entries
bool Remote::poke(const QStringList &words, bool call, QString &answer)
{
    QObject *object = nullptr;
    if (words[0] == QLatin1String("app"))
        object = m_app;
    else if (words[0] == QLatin1String("phone"))
        object = m_app->current();
    else if (words[0] == QLatin1String("commands"))
        object = m_app->commands();
    else if (words[0] == QLatin1String("settings"))
        object = m_app->services().settings;
    else if (words[0] == QLatin1String("page"))
        object = m_app->shownPage();
    else if (words[0] == QLatin1String("main"))
        object = m_app->mainWindow();
    else if (words[0] == QLatin1String("window"))
        object = m_app->lastApp();
    else if (words[0] == QLatin1String("clips"))
        object = m_app->share()->clips();
    else if (QObject *part = m_app->findChild<QObject *>(words[0], Qt::FindDirectChildrenOnly))
        object = part;
    else if (m_app->current())
        object = m_app->current()->property(words[0].toLatin1().constData()).value<QObject *>();
    if (!object)
        return false;
    if (!call) {
        QVariant value = object->property(words[1].toLatin1().constData());
        if (value.metaType() == QMetaType::fromType<QObjectList>()) {
            QVariantList rows;
            for (const QObject *row : value.value<QObjectList>()) {
                QVariantMap map;
                for (int i = 0; i < row->metaObject()->propertyCount(); ++i)
                    map[QString::fromLatin1(row->metaObject()->property(i).name())] = row->metaObject()->property(i).read(row);
                rows.append(map);
            }
            value = rows;
        }
        answer = QString::fromUtf8(QJsonDocument(QJsonArray{QJsonValue::fromVariant(value)}).toJson(QJsonDocument::Compact));
        return value.isValid();
    }
    QVariantList values = QJsonDocument::fromJson(QStringLiteral("[%1]").arg(words.mid(2).join(u',')).toUtf8()).array().toVariantList();
    const QMetaObject *meta = object->metaObject();
    for (int i = 0; i < meta->methodCount(); ++i) {
        const QMetaMethod method = meta->method(i);
        if (method.name() != words[1].toLatin1() || method.parameterCount() != values.size() || values.size() > 4)
            continue;
        QGenericArgument given[4];
        QList<QUrl> urls;
        for (int k = 0; k < values.size(); ++k) {
            if (method.parameterMetaType(k) == QMetaType::fromType<QList<QUrl>>()) {
                for (const QString &path : values[k].toStringList())
                    urls += QUrl::fromLocalFile(path);
                values[k] = QVariant::fromValue(urls);
            }
            // instead of a phone, there can only be a null
            if (method.parameterMetaType(k) == QMetaType::fromType<Phone *>())
                values[k] = QVariant::fromValue(m_app->current());
            // a method that takes any kind of value gets the variant itself
            const bool any = method.parameterMetaType(k) == QMetaType::fromType<QVariant>();
            if (!any)
                values[k].convert(method.parameterMetaType(k));
            given[k] = QGenericArgument(method.parameterMetaType(k).name(), any ? static_cast<const void *>(&values[k]) : values[k].constData());
        }
        return method.invoke(object, Qt::DirectConnection, given[0], given[1], given[2], given[3]);
    }
    return false;
}

int Remote::command(const QStringList &arguments, const QString &phoneName, const QString &folder, QString &answer)
{
    const QString name = arguments.value(0);
    const QStringList rest = arguments.mid(1);

    if (name == QLatin1String("status") && rest.value(0) == QLatin1String("json")) {
        QJsonArray phones;
        for (const QObject *object : m_app->phones()) {
            const auto *phone = static_cast<const Phone *>(object);
            QJsonObject one{{QStringLiteral("name"), phone->name()}, {QStringLiteral("model"), phone->model()}, {QStringLiteral("connected"), phone->connected()},
                            {QStringLiteral("current"), phone == m_app->current()}, {QStringLiteral("notifications"), phone->notifications()->list().size()}};
            if (phone->battery() >= 0) {
                one[QStringLiteral("battery")] = phone->battery();
                one[QStringLiteral("charging")] = phone->charging();
            }
            if (phone->connected()) {
                one[QStringLiteral("network")] = phone->network();
                one[QStringLiteral("way")] = phone->way().isEmpty() ? QStringLiteral("local") : phone->way();
            }
            phones.append(one);
        }
        answer = QString::fromUtf8(QJsonDocument(phones).toJson());
        return 0;
    }
    if (name == QLatin1String("status")) {
        for (const QObject *object : m_app->phones()) {
            const auto *phone = static_cast<const Phone *>(object);
            answer += phone->name() + (phone->connected() ? QStringLiteral(": ") + phone->absence().toLower() : QStringLiteral(": not connected"));
            if (phone->connected() && phone->battery() >= 0)
                answer += QStringLiteral(", battery %1%").arg(phone->battery()) + (phone->charging() ? QStringLiteral(", charging") : QString());
            answer += u'\n';
        }
        if (answer.isEmpty())
            answer = QStringLiteral("No phone is paired.\n");
        return 0;
    }

    if (name == QLatin1String("note") && !rest.isEmpty()) {
        // also without a phone
        m_app->notes()->add(rest.join(u' '), QString());
        return 0;
    }

    if (name == QLatin1String("panel")) {
        m_app->openPanel(false);
        return 0;
    }
    if (name == QLatin1String("window")) {
        m_app->toggleWindow();
        return 0;
    }
    if (name == QLatin1String("clips")) {
        m_app->pickClip();
        return 0;
    }

    const auto filesOf = [&](const QStringList &arguments) -> std::optional<QList<QUrl>> {
        QList<QUrl> files;
        for (const QString &argument : arguments) {
            const QUrl url = QUrl::fromUserInput(argument, folder, QUrl::AssumeLocalFile);
            if (!url.isLocalFile() || !QFileInfo::exists(url.toLocalFile())) {
                answer = QStringLiteral("%1 does not exist.\n").arg(argument);
                return {};
            }
            files += url;
        }
        return files;
    };
    if (name == QLatin1String("quickshare") || name == QLatin1String("localsend")) {
        const bool quick = name == QLatin1String("quickshare");
        Exchange *const way = quick ? static_cast<Exchange *>(m_app->quickShare()) : m_app->localSend();
        if (!quick && !way->on()) {
            answer = QStringLiteral("LocalSend is switched off. The switch is in the window, under “Share with any device”.\n");
            return 1;
        }
        way->refresh();
        const QVariantList devices = way->devices();
        if (rest.isEmpty()) {
            for (const QVariant &device : devices)
                answer += device.toMap()[QStringLiteral("name")].toString() + u'\n';
            if (devices.isEmpty())
                answer = quick ? QStringLiteral("No device has answered yet. Open Quick Share on the phone and try again in a moment.\n")
                               : QStringLiteral("No device has answered yet. Try again in a moment.\n");
            return devices.isEmpty() ? 1 : 0;
        }
        const auto found = std::ranges::find_if(devices, [&rest](const QVariant &device) { return device.toMap()[QStringLiteral("name")].toString().compare(rest.first(), Qt::CaseInsensitive) == 0; });
        if (found == devices.end() || rest.size() < 2) {
            answer = found == devices.end() ? QStringLiteral("There is no device called %1.\n").arg(rest.first()) : QStringLiteral("Which files?\n");
            return 1;
        }
        const auto files = filesOf(rest.mid(1));
        if (files)
            way->send(found->toMap()[QStringLiteral("key")].toString(), *files);
        return files ? 0 : 1;
    }

    if (name == QLatin1String("share")) {
        const auto files = filesOf(rest);
        if (!files)
            return 1;
        m_app->web()->add(*files);
        if (!files->isEmpty())
            m_app->web()->start();
        m_app->showPage(QStringLiteral("share"));
        return 0;
    }

    if (m_app->services().dryRun && name == QLatin1String("test-shot") && rest.size() == 4) {
        answer = m_app->shoot(rest[0], rest[1], rest[2].toInt(), rest[3].toInt());
        return answer.isEmpty() ? 0 : 1;
    }
    if (m_app->services().dryRun && name == QLatin1String("test-mouse") && rest.size() == 3)
        return m_app->mouse(rest[0], {rest[1].toDouble(), rest[2].toDouble()}) ? 0 : 1;
    if (m_app->services().dryRun && name == QLatin1String("test-set") && rest.size() == 2) {
        m_app->settings()->set(rest[0], rest[1] == QLatin1String("true") ? QVariant(true) : rest[1] == QLatin1String("false") ? QVariant(false) : QVariant(rest[1]));
        return 0;
    }

    if (m_app->services().dryRun && name == QLatin1String("test-save") && rest.size() == 1 && m_app->current()) {
        // what the dialog would have answered for the last file that has arrived
        Transfers *transfers = m_app->current()->transfers();
        if (transfers->list().isEmpty())
            return 1;
        transfers->store(static_cast<Transfer *>(transfers->list().first()), rest[0]);
        return 0;
    }
    if (m_app->services().dryRun && (name == QLatin1String("test-call") || name == QLatin1String("test-read")) && rest.size() >= 2)
        return poke(rest, name == QLatin1String("test-call"), answer) ? 0 : 1;

    Phone *phone = nullptr;
    if (phoneName.isEmpty()) {
        phone = m_app->current();
    } else {
        phone = find(phoneName);
        if (!phone) {
            answer = QStringLiteral("There is no phone called “%1”.\n").arg(phoneName);
            return 1;
        }
    }
    if (phone && (name == QLatin1String("connect") || name == QLatin1String("disconnect"))) {
        m_app->setApart(phone->hexId(), name == QLatin1String("disconnect"));
        if (name == QLatin1String("connect") && phone->apart() == QLatin1String("there")) {
            answer = QStringLiteral("%1 was disconnected on the phone. Connect it there again.\n").arg(phone->name());
            return 1;
        }
        return 0;
    }
    if (phone && name == QLatin1String("app") && !rest.isEmpty()) {
        m_app->openAppSoon(phone, rest.join(u' '));
        return 0;
    }
    // some things can wait until the phone is back
    static const QStringList patient = {QStringLiteral("send"), QStringLiteral("open"), QStringLiteral("text"), QStringLiteral("clipboard")};
    const bool waits = phone && !phone->connected() && patient.contains(name) && m_app->settings()->value(QStringLiteral("waitFor")).toInt() != 0;
    if (!phone || (!phone->connected() && !waits)) {
        answer = phone ? QStringLiteral("%1 is not connected.\n").arg(phone->name()) : QStringLiteral("No phone is connected.\n");
        return 1;
    }

    if (name == QLatin1String("send") && !rest.isEmpty()) {
        QList<QUrl> files;
        for (const QString &argument : rest) {
            const QUrl url = QUrl::fromUserInput(argument, folder, QUrl::AssumeLocalFile);
            if (!url.isLocalFile() || !QFileInfo::exists(url.toLocalFile())) {
                answer = QStringLiteral("%1 does not exist.\n").arg(argument);
                return 1;
            }
            files += url;
        }
        phone->transfers()->sendFiles(files);
    } else if (name == QLatin1String("open") && rest.size() == 1) {
        m_app->share()->sendText(phone, rest.first());
    } else if (name == QLatin1String("text") && !rest.isEmpty()) {
        phone->transfers()->sendMessage(rest.join(u' '), QStringLiteral("text"), {{QStringLiteral("text"), rest.join(u' ')}});
    } else if (name == QLatin1String("clipboard")) {
        m_app->share()->sendClipboard(phone);
    } else if (name == QLatin1String("ring")) {
        phone->ring(rest.value(0) != QLatin1String("stop"));
    } else if (name == QLatin1String("ping")) {
        phone->ping(rest.join(u' '));
    } else if (name == QLatin1String("screen")) {
        m_app->openMirror();
    } else if (name == QLatin1String("call") && !rest.isEmpty()) {
        phone->calls()->dial(rest.join(u' '));
    } else if (name == QLatin1String("sms") && rest.size() > 1) {
        // the usual SIM card, and nothing that somebody is writing in the window is touched
        phone->send(QStringLiteral("sms-send"), {{QStringLiteral("to"), QJsonArray{rest.first()}}, {QStringLiteral("text"), rest.mid(1).join(u' ')}, {QStringLiteral("sim"), -1},
                                                 {QStringLiteral("parts"), QJsonArray()}, {QStringLiteral("group"), false}});
    } else if (name == QLatin1String("notify") && !rest.isEmpty()) {
        // each one is a new one and makes a sound
        phone->send(QStringLiteral("pc-notification"), {{QStringLiteral("id"), QStringLiteral("own-%1").arg(QDateTime::currentMSecsSinceEpoch() % 100'000)},
                                                        {QStringLiteral("title"), rest.first().left(200)}, {QStringLiteral("text"), rest.mid(1).join(u' ').left(2000)}});
    } else {
        answer = help();
        return 2;
    }
    return 0;
}

}  // namespace symbolon
