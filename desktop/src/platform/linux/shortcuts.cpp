#include "shortcuts.h"

#include <QDBusArgument>
#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusMetaType>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QGuiApplication>
#include <QTimer>
#include <QWindow>

namespace symbolon {

// One key with its modifiers, as KDE sends it: always four numbers
struct KdeKeys {
    int key = 0;
};

static QDBusArgument &operator<<(QDBusArgument &to, const KdeKeys &keys)
{
    to.beginStructure();
    to << QList<int>{keys.key, 0, 0, 0};
    to.endStructure();
    return to;
}

static const QDBusArgument &operator>>(const QDBusArgument &from, KdeKeys &keys)
{
    QList<int> all;
    from.beginStructure();
    from >> all;
    from.endStructure();
    keys.key = all.value(0);
    return from;
}

}  // namespace symbolon

Q_DECLARE_METATYPE(symbolon::KdeKeys)

namespace symbolon {

namespace {
const auto kService = QStringLiteral("org.kde.kglobalaccel");
const auto kPath = QStringLiteral("/kglobalaccel");
const auto kInterface = QStringLiteral("org.kde.KGlobalAccel");
const auto kComponent = QStringLiteral("org.kde.kglobalaccel.Component");
const auto kProgram = QStringLiteral("net.devemperor.Symbolon");
constexpr uint kPresent = 2, kNoLoading = 4;  // it is in use now, and what KDE has kept does not count

const QStringList kNames{QStringLiteral("panel"), QStringLiteral("window"), QStringLiteral("clipboard")};

QStringList action(const QString &name)
{
    return {kProgram, name, QStringLiteral("Symbolon"), name == QLatin1String("panel") ? QStringLiteral("Open the small panel") : name == QLatin1String("window") ? QStringLiteral("Open the window")
                                                                                                                                 : QStringLiteral("Choose from the clipboard history")};
}

QString taken(const QString &name, const QKeySequence &keys)
{
    const QString called = keys.toString(QKeySequence::NativeText);
    return (name == QLatin1String("panel") ? Shortcuts::tr("%1 already opens the small panel") : name == QLatin1String("window") ? Shortcuts::tr("%1 already opens the window")
                                                                                                 : Shortcuts::tr("%1 already opens the clipboard history")).arg(called);
}

QDBusMessage ask(const QString &method, const QVariantList &arguments)
{
    QDBusMessage call = QDBusMessage::createMethodCall(kService, kPath, kInterface, method);
    call.setArguments(arguments);
    return QDBusConnection::sessionBus().call(call, QDBus::Block, 1500);
}
}  // namespace

void Shortcuts::begin()
{
    qDBusRegisterMetaType<KdeKeys>();
    qDBusRegisterMetaType<QList<KdeKeys>>();
    QDBusConnection bus = QDBusConnection::sessionBus();
    if (!bus.isConnected() || !bus.interface()->isServiceRegistered(kService))
        return;
    m_possible = true;
    for (const QString &name : kNames) {
        ask(QStringLiteral("doRegister"), {action(name)});
        m_keys[name] = store(name, {}, kPresent);
    }
    const QDBusMessage component = ask(QStringLiteral("getComponent"), {kProgram});
    const QString path = component.arguments().value(0).value<QDBusObjectPath>().path();
    if (!path.isEmpty()) {
        // the first one comes right before the second, and only from a newer KDE
        bus.connect(kService, path, kComponent, QStringLiteral("pressed"), this, SLOT(allowed(QString, QVariantMap)));
        bus.connect(kService, path, kComponent, QStringLiteral("globalShortcutPressed"), this, SLOT(heard(QString, QString, qlonglong)));
    }
    // somebody has changed them in the settings of the desktop
    bus.connect(kService, kPath, kInterface, QStringLiteral("yourShortcutsChanged"), this, SLOT(moved(QStringList, QDBusMessage)));
    emit changed();
}

void Shortcuts::leave()
{
    if (!m_possible)
        return;
    for (const QString &name : kNames)
        ask(QStringLiteral("unregister"), {kProgram, name});
    m_possible = false;
    m_keys.clear();
}

QVariantMap Shortcuts::keys() const
{
    QVariantMap all;
    for (const QString &name : kNames)
        all[name] = m_keys.value(name).toString(QKeySequence::NativeText);
    return all;
}

QKeySequence Shortcuts::written(int key, Qt::KeyboardModifiers modifiers)
{
    if (key == 0 || key == Qt::Key_unknown || (key >= Qt::Key_Shift && key <= Qt::Key_ScrollLock) || (key >= Qt::Key_Super_L && key <= Qt::Key_Hyper_R) || key == Qt::Key_AltGr)
        return {};
    modifiers &= Qt::ShiftModifier | Qt::ControlModifier | Qt::AltModifier | Qt::MetaModifier;
    if (key == Qt::Key_Backtab)
        key = Qt::Key_Tab;
    // Shift is already a part of "!" or "%"
    if (key > Qt::Key_Space && key < 0x1000 && !QChar::isLetter(uint(key)))
        modifiers &= ~Qt::ShiftModifier;
    // a letter alone belongs to whoever is typing
    const bool alone = !(modifiers & (Qt::ControlModifier | Qt::AltModifier | Qt::MetaModifier));
    const bool own = (key >= Qt::Key_F1 && key <= Qt::Key_F35) || key >= Qt::Key_Back;
    if (alone && !own)
        return {};
    return QKeySequence(QKeyCombination(modifiers, static_cast<Qt::Key>(key)));
}

QKeySequence Shortcuts::store(const QString &name, const QKeySequence &keys, uint how)
{
    QList<KdeKeys> wanted;
    if (!keys.isEmpty())
        wanted += KdeKeys{keys[0].toCombined()};
    const QDBusMessage reply = ask(QStringLiteral("setShortcutKeys"), {action(name), QVariant::fromValue(wanted), how});
    if (reply.type() != QDBusMessage::ReplyMessage)
        return {};
    const auto got = qdbus_cast<QList<KdeKeys>>(reply.arguments().value(0));
    return got.isEmpty() || got.first().key == 0 ? QKeySequence() : QKeySequence(got.first().key);
}

void Shortcuts::record(const QString &name)
{
    m_recorded = kNames.contains(name) ? name : QString();
    complain({});
}

void Shortcuts::take(int key, int modifiers)
{
    const QString name = m_recorded;
    if (!m_possible || name.isEmpty())
        return;
    const QKeySequence keys = written(key, Qt::KeyboardModifiers(modifiers));
    if (keys.isEmpty())
        return complain(tr("Hold Ctrl, Alt or the Windows key as well"));
    if (m_keys.value(name) == keys)
        return record({});
    const QString called = keys.toString(QKeySequence::NativeText);
    for (const QString &other : kNames) {
        if (m_keys.value(other) == keys)
            return complain(taken(other, keys));
    }
    const QDBusMessage free = ask(QStringLiteral("globalShortcutAvailable"), {QVariant::fromValue(KdeKeys{keys[0].toCombined()}), kProgram});
    if (free.type() == QDBusMessage::ReplyMessage && !free.arguments().value(0).toBool())
        return complain(tr("%1 already belongs to something else on this desktop").arg(called));
    m_keys[name] = store(name, keys, kPresent | kNoLoading);
    if (m_keys[name] == keys)
        record({});
    else
        complain(tr("The desktop did not take %1").arg(called));
}

void Shortcuts::drop(const QString &name)
{
    if (!m_possible || !kNames.contains(name))
        return;
    m_keys[name] = store(name, {}, kPresent | kNoLoading);
    record({});
}

void Shortcuts::complain(const QString &problem)
{
    m_problem = problem;
    emit changed();
}

void Shortcuts::bringForward(QWindow *window)
{
    if (!QGuiApplication::platformName().startsWith(QLatin1String("wayland")))
        return;
    // most of the time asking is enough
    QTimer::singleShot(120, window, [window] {
        const auto kwin = QStringLiteral("org.kde.KWin"), runner = QStringLiteral("/WindowsRunner"), krunner = QStringLiteral("org.kde.krunner1");
        QDBusConnection bus = QDBusConnection::sessionBus();
        if (window->isActive() || !bus.isConnected() || !bus.interface()->isServiceRegistered(kwin))
            return;
        // the same list that the search of KDE has: windows by their title
        QDBusMessage find = QDBusMessage::createMethodCall(kwin, runner, krunner, QStringLiteral("Match"));
        find << window->title();
        auto *watcher = new QDBusPendingCallWatcher(bus.asyncCall(find, 1500), window);
        connect(watcher, &QDBusPendingCallWatcher::finished, window, [=] {
            watcher->deleteLater();
            const QDBusMessage reply = watcher->reply();
            if (reply.type() != QDBusMessage::ReplyMessage || reply.arguments().isEmpty() || window->isActive())
                return;
            const auto list = reply.arguments().constFirst().value<QDBusArgument>();
            if (list.currentSignature() != QLatin1String("a(sssida{sv})"))
                return;
            QStringList found;
            list.beginArray();
            while (!list.atEnd()) {
                QString id, text, icon;
                int type = 0;
                double relevance = 0;
                QVariantMap more;
                list.beginStructure();
                list >> id >> text >> icon >> type >> relevance >> more;
                list.endStructure();
                if (text == window->title())
                    found += id;
            }
            list.endArray();
            // a page about Symbolon in the browser is not meant
            for (const QString &id : std::as_const(found)) {
                QDBusMessage look = QDBusMessage::createMethodCall(kwin, QStringLiteral("/KWin"), kwin, QStringLiteral("getWindowInfo"));
                look << id.section(u'_', 1);
                auto *info = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(look, 1500), window);
                connect(info, &QDBusPendingCallWatcher::finished, window, [=] {
                    info->deleteLater();
                    const QDBusPendingReply<QVariantMap> about = *info;
                    if (about.isError() || about.value().value(QStringLiteral("desktopFile")).toString() != kProgram)
                        return;
                    QDBusMessage run = QDBusMessage::createMethodCall(kwin, runner, krunner, QStringLiteral("Run"));
                    run << id << QString();
                    QDBusConnection::sessionBus().send(run);
                });
            }
        });
    });
}

// With this, a window may come to the front of another program. Qt takes it from there.
void Shortcuts::allowed(const QString &name, const QVariantMap &options)
{
    const QString token = options.value(QStringLiteral("xdgActivationToken")).toString();
    if (kNames.contains(name) && !token.isEmpty())
        qputenv("XDG_ACTIVATION_TOKEN", token.toUtf8());
}

void Shortcuts::heard(const QString &component, const QString &name, qlonglong)
{
    if (component != kProgram || !kNames.contains(name))
        return;
    if (m_recorded.isEmpty())
        emit pressed(name);
    else if (m_recorded == name)
        record({});  // the same keys once more
    else
        complain(taken(name, m_keys.value(name)));
}

void Shortcuts::moved(const QStringList &action, const QDBusMessage &message)
{
    const QString name = action.value(1);
    if (action.value(0) != kProgram || !kNames.contains(name))
        return;
    const auto now = qdbus_cast<QList<KdeKeys>>(message.arguments().value(1));
    m_keys[name] = now.isEmpty() || now.first().key == 0 ? QKeySequence() : QKeySequence(now.first().key);
    emit changed();
}

}  // namespace symbolon
