#include "remote.h"

#include "app.h"
#include "share.h"
#include "transfers.h"

#include <QDBusConnection>
#include <QDBusInterface>
#include <QDBusMessage>
#include <QDir>
#include <QFileInfo>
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

int Remote::command(const QStringList &arguments, const QString &phoneName, const QString &folder, QString &answer)
{
    const QString name = arguments.value(0);
    const QStringList rest = arguments.mid(1);

    if (name == QLatin1String("status")) {
        for (const QObject *object : m_app->phones()) {
            const auto *phone = static_cast<const Phone *>(object);
            answer += phone->name() + (phone->connected() ? QStringLiteral(": connected") : QStringLiteral(": not connected"));
            if (phone->connected() && phone->battery() >= 0)
                answer += QStringLiteral(", battery %1 %").arg(phone->battery()) + (phone->charging() ? QStringLiteral(", charging") : QString());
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

    Phone *phone = nullptr;
    if (phoneName.isEmpty()) {
        phone = m_app->current();
    } else {
        for (QObject *object : m_app->phones()) {
            auto *candidate = static_cast<Phone *>(object);
            if (candidate->name().compare(phoneName, Qt::CaseInsensitive) == 0)
                phone = candidate;
        }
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
