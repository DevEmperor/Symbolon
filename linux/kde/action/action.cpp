// "Send to Galaxy A55" in the menu of files and folders, while a phone is connected.
#include <KAbstractFileItemActionPlugin>
#include <KFileItemListProperties>
#include <KPluginFactory>

#include <QAction>
#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QIcon>
#include <QMenu>

namespace {
const auto kName = QStringLiteral("net.devemperor.Symbolon");

QDBusMessage call(const QString &method, const QVariantList &arguments = {})
{
    QDBusMessage message = QDBusMessage::createMethodCall(kName, QStringLiteral("/"), kName, method);
    message.setArguments(arguments);
    message.setAutoStartService(false);
    return message;
}
}  // namespace

class SendAction : public KAbstractFileItemActionPlugin
{
    Q_OBJECT
public:
    SendAction(QObject *parent, const QVariantList &) : KAbstractFileItemActionPlugin(parent) {}

    QList<QAction *> actions(const KFileItemListProperties &items, QWidget *parent) override
    {
        if (!items.isLocal())
            return {};
        const QDBusConnection bus = QDBusConnection::sessionBus();
        // the menu waits for this, so it has to be quick
        const QDBusPendingReply<QVariantMap> reply = bus.call(call(QStringLiteral("connectedPhones")), QDBus::Block, 400);
        if (reply.isError() || reply.value().isEmpty())
            return {};
        QStringList paths;
        for (const QUrl &url : items.urlList())
            paths += url.toLocalFile();

        const QVariantMap phones = reply.value();
        QList<QAction *> list;
        for (auto it = phones.begin(); it != phones.end(); ++it) {
            const QString name = it.value().toString();
            auto *action = new QAction(QIcon::fromTheme(kName), phones.size() == 1 ? QStringLiteral("Send to %1").arg(escaped(name)) : escaped(name), parent);
            connect(action, &QAction::triggered, this, [this, paths, phone = it.key()] { send(paths, phone); });
            list += action;
        }
        if (list.size() == 1)
            return list;
        auto *menu = new QMenu(parent);
        menu->addActions(list);
        auto *all = new QAction(QIcon::fromTheme(kName), QStringLiteral("Send to phone"), parent);
        all->setMenu(menu);
        return {all};
    }

private:
    // An & in a name would become a shortcut.
    static QString escaped(QString name) { return name.replace(QLatin1Char('&'), QLatin1String("&&")); }

    void send(const QStringList &paths, const QString &phone)
    {
        QStringList arguments{QStringLiteral("send")};
        arguments += paths;
        auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call(QStringLiteral("command"), {arguments, phone, QString()})), this);
        connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher] {
            const QDBusPendingReply<int, QString> reply = *watcher;
            if (reply.isError())
                Q_EMIT error(QStringLiteral("Symbolon is not running any more."));
            else if (reply.argumentAt<0>() != 0)
                Q_EMIT error(reply.argumentAt<1>().trimmed());
            watcher->deleteLater();
        });
    }
};

K_PLUGIN_CLASS_WITH_JSON(SendAction, "symbolonsend.json")

#include "action.moc"
