#include "phonenotifications.h"

#include "notifier.h"
#include "phoneapps.h"
#include "texts.h"

#include <QDateTime>
#include <QImage>
#include <QJsonArray>
#include <QLocale>

#include <algorithm>

namespace symbolon {

PhoneNotifications::PhoneNotifications(Phone *phone) : Feature(phone)
{
    connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("hiddenApps"))
            renew();
    });
}

void PhoneNotifications::renew()
{
    m_list.forget();
    m_history.forget();
    emit changed();
}

QString PhoneNotifications::noteOf(const QString &key) const { return QStringLiteral("phone-%1-%2").arg(m_phone->hexId(), key); }

QVariantList PhoneNotifications::list() const
{
    return m_list.get([this] {
        const QStringList hidden = m_services.settings->list("hiddenApps");
        QList<const Entry *> entries;
        for (const Entry &entry : m_entries) {
            if (!hidden.contains(entry.shown.value(QStringLiteral("app")).toString()))
                entries.append(&entry);
        }
        std::ranges::sort(entries, std::greater(), &Entry::time);
        QVariantList list;
        for (const Entry *entry : std::as_const(entries)) {
            QVariantMap shown = entry->shown;
            shown[QStringLiteral("time")] = timeText(entry->time);  // today becomes yesterday
            list.append(shown);
        }
        return list;
    });
}

QVariantList PhoneNotifications::earlier() const
{
    return m_history.get([this] {
        const QStringList hidden = m_services.settings->list("hiddenApps");
        const QDate today = QDate::currentDate();
        QVariantList list;
        for (const Entry &entry : m_earlier) {
            if (hidden.contains(entry.shown.value(QStringLiteral("app")).toString()))
                continue;
            QVariantMap shown = entry.shown;
            const QDateTime time = QDateTime::fromMSecsSinceEpoch(entry.time);
            shown[QStringLiteral("day")] = time.date() == today ? tr("Today") : timeText(entry.time);
            shown[QStringLiteral("clock")] = QLocale().toString(time.time(), QLocale::ShortFormat);
            list.append(shown);
        }
        return list;
    });
}

void PhoneNotifications::keep(const Entry &entry)
{
    constexpr int most = 300;
    Entry kept = entry;
    kept.shown[QStringLiteral("id")] = ++m_kept;
    // by time, because all of them come at once when the connection ends
    m_earlier.insert(std::ranges::upper_bound(m_earlier, kept.time, std::greater(), &Entry::time), kept);
    if (m_earlier.size() > most)
        m_earlier.removeLast();
}

void PhoneNotifications::forget()
{
    m_earlier.clear();
    renew();
}

void PhoneNotifications::disconnected()
{
    // their buttons would do nothing now
    for (auto it = m_entries.begin(); it != m_entries.end(); ++it) {
        m_services.notifier->close(noteOf(it.key()));
        keep(it.value());
    }
    m_entries.clear();
    m_live.clear();
    renew();
    emit liveChanged();
}

void PhoneNotifications::lives(const Message &message)
{
    const QString key = message.text("key");
    const auto same = [&key](const QVariant &entry) { return entry.toMap().value(QStringLiteral("key")).toString() == key; };
    const auto found = std::ranges::find_if(m_live, same);
    if (message.body[QStringLiteral("gone")].toBool()) {
        if (found == m_live.end())
            return;
        m_live.erase(found);
    } else {
        QVariantMap entry{{QStringLiteral("key"), key}};
        for (const char *name : {"app", "title", "text"})
            entry[QLatin1String(name)] = message.text(name);
        entry[QStringLiteral("progress")] = message.body[QStringLiteral("progress")].toDouble(-1);
        entry[QStringLiteral("running")] = message.body[QStringLiteral("running")].toBool();
        entry[QStringLiteral("until")] = double(message.body[QStringLiteral("until")].toInteger());
        // the picture only comes with the first message
        entry[QStringLiteral("icon")] = message.blob.isEmpty() && found != m_live.end() ? found->toMap().value(QStringLiteral("icon")) : dataUrl(message.blob);
        if (found != m_live.end())
            *found = entry;
        else if (m_live.size() < 20)
            m_live.append(entry);
    }
    emit liveChanged();
}

bool PhoneNotifications::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("notification")) {
        arrived(message);
    } else if (type == QLatin1String("notification-gone")) {
        gone(message.text("key"));
    } else if (type == QLatin1String("live")) {
        lives(message);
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
        {QStringLiteral("package"), message.body[QStringLiteral("launch")].toBool(true) ? message.text("package") : QString()},
    };
    m_entries[key] = entry;
    // it was only away because the phone was
    m_earlier.removeIf([&](const Entry &before) { return before.time == entry.time && before.shown.value(QStringLiteral("key")).toString() == key; });
    renew();

    const Settings &settings = *m_services.settings;
    if (!message.body[QStringLiteral("known")].toBool() && settings.on("showNotifications") && !settings.list("quietApps").contains(app) && !settings.list("hiddenApps").contains(app)
        && !(m_services.quiet && m_services.quiet()))
        popUp(message, entry);
}

void PhoneNotifications::popUp(const Message &message, const Entry &entry)
{
    const auto word = [&entry](const char *name) { return entry.shown.value(QLatin1String(name)).toString(); };
    const QString key = word("key"), app = word("app"), title = word("title"), text = word("text"), code = word("code");
    Notifier::Note note{.id = noteOf(key), .app = app, .title = title, .body = text, .image = QImage::fromData(message.blob), .origin = m_phone->name(),
                        .replyHint = message.text("reply"), .replyLabel = message.text("replyLabel")};
    if (!code.isEmpty())
        note.actions.append({QStringLiteral("code"), tr("Copy %1").arg(code)});
    for (const QJsonValue action : message.body[QStringLiteral("actions")].toArray())
        note.actions.append({QStringLiteral("a%1").arg(action[QStringLiteral("index")].toInt()), action[QStringLiteral("label")].toString()});
    // an answer in the notification itself is not possible on every desktop
    if (!note.replyHint.isEmpty() && !m_services.notifier->canReply())
        note.actions.append({QStringLiteral("window"), note.replyLabel.isEmpty() ? tr("Reply") : note.replyLabel});
    note.actions.append({QStringLiteral("default"), tr("Open")});
    note.activated = [this, key, code, package = word("package")](const QString &action, const QString &answer) {
        if (action == QLatin1String("default"))
            open(package);
        else if (action == QLatin1String("reply"))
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

// The app in a window here, or at least the page with all that is there
void PhoneNotifications::open(const QString &package)
{
    if (m_phone->apps()->windows() && !package.isEmpty())
        m_phone->apps()->openNamed(package);
    else
        m_services.showPage(m_phone, QStringLiteral("notifications"));
}

void PhoneNotifications::gone(const QString &key)
{
    if (!m_entries.contains(key))
        return;
    keep(m_entries.take(key));
    m_services.notifier->close(noteOf(key));
    renew();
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
