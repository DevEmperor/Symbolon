#include "phonenotifications.h"

#include "notifier.h"
#include "texts.h"

#include <QImage>
#include <QJsonArray>

#include <algorithm>

namespace symbolon {

PhoneNotifications::PhoneNotifications(Phone *phone) : Feature(phone) {}

QString PhoneNotifications::noteOf(const QString &key) const { return QStringLiteral("phone-%1-%2").arg(m_phone->hexId(), key); }

QVariantList PhoneNotifications::list() const
{
    QList<const Entry *> entries;
    for (const Entry &entry : m_entries)
        entries.append(&entry);
    std::ranges::sort(entries, std::greater(), &Entry::time);
    QVariantList list;
    for (const Entry *entry : std::as_const(entries)) {
        QVariantMap shown = entry->shown;
        shown[QStringLiteral("time")] = timeText(entry->time);  // today becomes yesterday
        list.append(shown);
    }
    return list;
}

void PhoneNotifications::disconnected()
{
    // their buttons would do nothing now
    for (auto it = m_entries.begin(); it != m_entries.end(); ++it)
        m_services.notifier->close(noteOf(it.key()));
    m_entries.clear();
    emit changed();
}

bool PhoneNotifications::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("notification")) {
        arrived(message);
    } else if (type == QLatin1String("notification-gone")) {
        gone(message.text("key"));
    } else if (type == QLatin1String("notifications")) {
        // the ones that are there now; everything else has disappeared while the phone was away
        QStringList there;
        for (const QJsonValue key : message.body[QStringLiteral("keys")].toArray())
            there += key.toString();
        for (const QString &key : m_entries.keys()) {
            if (!there.contains(key))
                gone(key);
        }
    } else {
        return false;
    }
    return true;
}

void PhoneNotifications::arrived(const Message &message)
{
    const QString key = message.text("key");
    const QString app = message.text("app");
    const QString text = message.text("text");
    const QString title = message.text("title");
    const QString code = findCode(title + u'\n' + text);
    Entry entry;
    entry.time = message.body[QStringLiteral("time")].toInteger();
    entry.shown = {
        {QStringLiteral("key"), key}, {QStringLiteral("app"), app}, {QStringLiteral("title"), title}, {QStringLiteral("text"), text},
        {QStringLiteral("clearable"), message.body[QStringLiteral("clearable")].toBool()},
        {QStringLiteral("reply"), message.text("reply")}, {QStringLiteral("replyLabel"), message.text("replyLabel")}, {QStringLiteral("actions"), message.body[QStringLiteral("actions")].toArray().toVariantList()},
        {QStringLiteral("icon"), dataUrl(message.blob)}, {QStringLiteral("code"), code},
    };
    m_entries[key] = entry;
    emit changed();

    if (message.body[QStringLiteral("known")].toBool() || !m_services.settings->on("showNotifications") || m_services.settings->list("quietApps").contains(app))
        return;
    Notifier::Note note{.id = noteOf(key), .app = app, .title = title, .body = text, .image = QImage::fromData(message.blob), .origin = m_phone->name(),
                        .replyHint = message.text("reply"), .replyLabel = message.text("replyLabel")};
    if (!code.isEmpty())
        note.actions.append({QStringLiteral("code"), tr("Copy %1").arg(code)});
    for (const QJsonValue action : message.body[QStringLiteral("actions")].toArray())
        note.actions.append({QStringLiteral("a%1").arg(action[QStringLiteral("index")].toInt()), action[QStringLiteral("label")].toString()});
    // an answer in the notification itself is not possible on every desktop
    if (!note.replyHint.isEmpty() && !m_services.notifier->canReply())
        note.actions.append({QStringLiteral("window"), note.replyLabel.isEmpty() ? tr("Reply") : note.replyLabel});
    note.activated = [this, key, code](const QString &action, const QString &answer) {
        if (action == QLatin1String("reply"))
            reply(key, answer);
        else if (action == QLatin1String("code"))
            m_services.copy(code);
        else if (action == QLatin1String("window"))
            m_services.showPage(m_phone, QStringLiteral("notifications"));
        else if (action.startsWith(u'a'))
            act(key, action.mid(1).toInt());
    };
    note.dismissed = [this, key] {
        if (m_entries.value(key).shown.value(QStringLiteral("clearable")).toBool())
            dismiss(key);
    };
    if (message.body[QStringLiteral("silent")].toBool())
        m_services.notifier->update(note);
    else
        m_services.notifier->show(note);
}

void PhoneNotifications::gone(const QString &key)
{
    if (!m_entries.remove(key))
        return;
    m_services.notifier->close(noteOf(key));
    emit changed();
}

void PhoneNotifications::dismiss(const QString &key)
{
    send(QStringLiteral("notification-dismiss"), {{QStringLiteral("key"), key}});
    gone(key);
}

void PhoneNotifications::dismissAll()
{
    for (const QString &key : m_entries.keys()) {
        if (m_entries[key].shown.value(QStringLiteral("clearable")).toBool())
            dismiss(key);
    }
}

void PhoneNotifications::act(const QString &key, int index)
{
    send(QStringLiteral("notification-action"), {{QStringLiteral("key"), key}, {QStringLiteral("index"), index}});
}

void PhoneNotifications::reply(const QString &key, const QString &text)
{
    if (!text.trimmed().isEmpty())
        send(QStringLiteral("notification-reply"), {{QStringLiteral("key"), key}, {QStringLiteral("text"), text}});
}

}  // namespace symbolon
