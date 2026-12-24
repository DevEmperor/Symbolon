#include "remote.h"

#include "app.h"
#include "commands.h"
#include "dolphin.h"
#include "phonefiles.h"
#include "quiet.h"
#include "share.h"
#include "transfers.h"

#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QDir>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QMetaMethod>
#include <QUrl>

namespace symbolon {

const QString Remote::kService = QStringLiteral("net.devemperor.Symbolon");

Remote::Remote(App *app) : QObject(app), m_app(app) {}

void Remote::show() { m_app->showWindow(); }

QString Remote::help()
{
    return QStringLiteral(
        "Commands for the running program:\n"
        "  status             Shows the paired phones\n"
        "  send FILE...       Sends files and folders to the phone\n"
        "  open LINK          Opens a link on the phone; tel:NUMBER goes to its dialer\n"
        "  text TEXT          Puts a text on the clipboard of the phone\n"
        "  clipboard          Sends the clipboard of this PC\n"
        "  ring [stop]        Lets the phone ring\n"
        "  ping [TEXT]        Shows a message on the phone\n");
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
        problem = QStringLiteral("%1 does not allow access to its files. You can change that in the settings of Symbolon on the phone").arg(name);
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
    else if (QObject *part = m_app->findChild<QObject *>(words[0], Qt::FindDirectChildrenOnly))
        object = part;
    else if (m_app->current())
        object = m_app->current()->property(words[0].toLatin1().constData()).value<QObject *>();
    if (!object)
        return false;
    if (!call) {
        const QVariant value = object->property(words[1].toLatin1().constData());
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

    if (name == QLatin1String("status")) {
        for (const QObject *object : m_app->phones()) {
            const auto *phone = static_cast<const Phone *>(object);
            answer += phone->name() + (phone->connected() ? QStringLiteral(": connected") : QStringLiteral(": not connected"));
            if (phone->connected() && phone->battery() >= 0)
                answer += QStringLiteral(", battery %1%").arg(phone->battery()) + (phone->charging() ? QStringLiteral(", charging") : QString());
            answer += u'\n';
        }
        if (answer.isEmpty())
            answer = QStringLiteral("No phone is paired.\n");
        return 0;
    }

    if (m_app->services().dryRun && name == QLatin1String("test-shot") && rest.size() == 4) {
        answer = m_app->shoot(rest[0], rest[1], rest[2].toInt(), rest[3].toInt());
        return answer.isEmpty() ? 0 : 1;
    }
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
    if (!phone || !phone->connected()) {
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
        phone->send(QStringLiteral("text"), {{QStringLiteral("text"), rest.join(u' ')}});
    } else if (name == QLatin1String("clipboard")) {
        m_app->share()->sendClipboard(phone);
    } else if (name == QLatin1String("ring")) {
        phone->ring(rest.value(0) != QLatin1String("stop"));
    } else if (name == QLatin1String("ping")) {
        phone->ping(rest.join(u' '));
    } else {
        answer = help();
        return 2;
    }
    return 0;
}

}  // namespace symbolon
