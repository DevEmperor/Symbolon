#include "rules.h"

#include "controls.h"
#include "notifier.h"
#include "texts.h"

#include <QDateTime>
#include <QRandomGenerator>
#include <QTimer>

namespace symbolon {

namespace {
const QString kId = QStringLiteral("id"), kOn = QStringLiteral("on"), kWhen = QStringLiteral("when"), kAmount = QStringLiteral("amount"), kAct = QStringLiteral("act"), kValue = QStringLiteral("value"),
              kDays = QStringLiteral("days");

// A connection that breaks off for a moment is not a phone that comes home.
constexpr qint64 kShortest = 60'000;

qsizetype indexOf(const QVariantList &rules, const QString &id)
{
    for (qsizetype i = 0; i < rules.size(); ++i) {
        if (rules[i].toMap()[kId].toString() == id)
            return i;
    }
    return -1;
}
}  // namespace

Rules::Rules(const Services &services, Phones *phones, std::function<void(const QString &, const QString &)> here, QObject *parent)
    : QObject(parent), m_services(services), m_phones(phones), m_here(std::move(here))
{
    connect(phones, &Phones::connected, this, &Rules::came);
    connect(phones, &Phones::disconnected, this, &Rules::gone);
    connect(phones, &Phones::received, this, &Rules::received);
    connect(phones, &Phones::removed, this, [this](Phone *phone) { m_states.remove(phone->hexId()); });
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("rules"))
            emit changed();
    });
    m_clock.setSingleShot(true);
    connect(&m_clock, &QTimer::timeout, this, &Rules::lookAtClock);
    connect(this, &Rules::changed, this, &Rules::lookAtClock);
    lookAtClock();
}

void Rules::lookAtClock()
{
    const bool wanted = std::ranges::any_of(stored(), [](const QVariant &value) { return value.toMap()[kWhen] == QLatin1String("time") && value.toMap()[kOn].toBool(); });
    if (!wanted) {
        m_clock.stop();
        m_minute = {};
        return;
    }
    const QDateTime now = QDateTime::currentDateTime();
    const QDateTime minute(now.date(), QTime(now.time().hour(), now.time().minute()));
    // set before the rules run, because they come back here
    const QDateTime before = std::exchange(m_minute, minute);
    m_clock.start(60'000 - now.time().second() * 1000 - now.time().msec() + 200);
    // the minute in which a rule was written does not count, and neither does what the PC has slept through
    if (before.isValid() && before < minute && before.secsTo(minute) <= 180) {
        for (QDateTime at = before.addSecs(60); at <= minute; at = at.addSecs(60))
            minuteBegins(at.date().dayOfWeek(), at.time().hour() * 60 + at.time().minute());
    }
}

void Rules::minuteBegins(int day, int minute)
{
    when(QStringLiteral("time"), nullptr, [day, minute](const QVariantMap &rule) {
        const QString days = rule[kDays].toString();
        return rule[kAmount].toInt() == minute && (days.isEmpty() || days.contains(QString::number(day)));
    });
}

QVariantList Rules::list() const
{
    QVariantList rules = stored();
    for (QVariant &value : rules) {
        QVariantMap rule = value.toMap();
        if (const qint64 last = m_last.value(rule[kId].toString()))
            rule[QStringLiteral("last")] = timeText(last);
        value = rule;
    }
    return rules;
}

void Rules::store(const QVariantList &rules)
{
    m_services.settings->set(QStringLiteral("rules"), rules);
}

void Rules::save(const QString &id, const QVariantMap &rule)
{
    QVariantList rules = stored();
    const qsizetype at = indexOf(rules, id);
    QVariantMap kept;
    for (const char *key : {"when", "amount", "days", "app", "words", "act", "value"})
        kept[QLatin1String(key)] = rule.value(QLatin1String(key));
    kept[kOn] = true;
    kept[kId] = at >= 0 ? id : QString::number(QRandomGenerator::system()->generate(), 16);
    if (at >= 0)
        rules[at] = kept;
    else
        rules.append(kept);
    for (State &state : m_states)
        state.spent.remove(id);
    store(rules);
}

void Rules::remove(const QString &id)
{
    QVariantList rules = stored();
    if (const qsizetype at = indexOf(rules, id); at >= 0) {
        rules.removeAt(at);
        store(rules);
    }
}

void Rules::turn(const QString &id, bool on)
{
    QVariantList rules = stored();
    if (const qsizetype at = indexOf(rules, id); at >= 0) {
        QVariantMap rule = rules[at].toMap();
        rule[kOn] = on;
        rules[at] = rule;
        store(rules);
    }
}

void Rules::when(const QString &what, Phone *phone, const std::function<bool(const QVariantMap &)> &fits)
{
    for (const QVariant &value : stored()) {
        const QVariantMap rule = value.toMap();
        if (rule[kOn].toBool() && rule[kWhen].toString() == what && (!fits || fits(rule)))
            run(rule, phone);
    }
}

void Rules::run(const QVariantMap &rule, Phone *phone)
{
    const QString act = rule[kAct].toString();
    const QString value = rule[kValue].toString();
    m_last[rule[kId].toString()] = QDateTime::currentMSecsSinceEpoch();
    if (act == QLatin1String("ringer") || act == QLatin1String("dnd")) {
        // the phone it is about, or all of them
        for (Phone *one : phone ? QList<Phone *>{phone} : m_phones->all())
            one->controls()->set(act, act == QLatin1String("dnd") ? QVariant(value == QLatin1String("on")) : QVariant(value));
    } else if (act == QLatin1String("message")) {
        m_services.notifier->show({.id = QStringLiteral("rule-") + rule[kId].toString(), .title = value.isEmpty() ? tr("One of your rules") : value, .body = phone ? phone->name() : QString()});
    } else {
        m_here(act, value);
    }
    emit changed();
}

void Rules::came(Phone *phone)
{
    State &state = m_states[phone->hexId()];
    ++state.absence;
    const bool first = state.left == 0;
    if (first || QDateTime::currentMSecsSinceEpoch() - state.left > kShortest) {
        // the phone says what it can do after it has said hello
        QTimer::singleShot(1500, phone, [this, phone] {
            if (phone->connected())
                when(QStringLiteral("connected"), phone);
        });
    }
}

void Rules::gone(Phone *phone)
{
    State &state = m_states[phone->hexId()];
    state.left = QDateTime::currentMSecsSinceEpoch();
    const int absence = ++state.absence;
    const QString id = phone->hexId();
    QSet<int> minutes;
    for (const QVariant &value : stored()) {
        if (const QVariantMap rule = value.toMap(); rule[kWhen].toString() == QLatin1String("away"))
            minutes.insert(rule[kAmount].toInt());
    }
    for (const int wait : std::as_const(minutes)) {
        // tests do not wait for minutes
        QTimer::singleShot(wait * (m_services.dryRun ? 100 : 60'000), phone, [this, phone, id, absence, wait] {
            if (m_states.value(id).absence == absence)
                when(QStringLiteral("away"), phone, [wait](const QVariantMap &rule) { return rule[kAmount].toInt() == wait; });
        });
    }
}

void Rules::received(Phone *phone, const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("battery")) {
        battery(phone, message.body[QStringLiteral("level")].toInt(-1), message.body[QStringLiteral("charging")].toBool());
    } else if (type == QLatin1String("call")) {
        if (message.text("state") == QLatin1String("ringing"))
            when(QStringLiteral("call"), phone);
    } else if (type == QLatin1String("notification")) {
        const QString title = message.text("title"), text = message.text("text"), app = message.text("app");
        QString &seen = m_seen[phone->hexId() + message.text("key")];
        const QString now = title + u'\n' + text;
        // what was there already when the phone connected, and an update that says the same
        if (std::exchange(seen, now) == now || message.body[QStringLiteral("known")].toBool())
            return;
        when(QStringLiteral("notification"), phone, [&](const QVariantMap &rule) {
            const QString wantedApp = rule[QStringLiteral("app")].toString().trimmed(), words = rule[QStringLiteral("words")].toString().trimmed();
            return !(wantedApp.isEmpty() && words.isEmpty()) && (wantedApp.isEmpty() || app.compare(wantedApp, Qt::CaseInsensitive) == 0) && now.contains(words, Qt::CaseInsensitive);
        });
    } else if (type == QLatin1String("notification-gone")) {
        m_seen.remove(phone->hexId() + message.text("key"));
    }
}

void Rules::battery(Phone *phone, int level, bool charging)
{
    State &state = m_states[phone->hexId()];
    if (level < 0)
        return;
    const bool known = state.level >= 0;
    const bool turned = known && state.charging != charging;
    state.level = level;
    state.charging = charging;
    if (turned)
        when(charging ? QStringLiteral("plugged") : QStringLiteral("unplugged"), phone);
    for (const QVariant &value : stored()) {
        const QVariantMap rule = value.toMap();
        const QString what = rule[kWhen].toString(), id = rule[kId].toString();
        const bool low = what == QLatin1String("battery");
        if (!low && what != QLatin1String("full"))
            continue;
        const int limit = rule[kAmount].toInt();
        const bool there = low ? !charging && level <= limit : charging && level >= limit;
        // it has to be left clearly before it counts once more
        if (there && rule[kOn].toBool() && !state.spent.contains(id)) {
            state.spent.insert(id);
            run(rule, phone);
        } else if (low ? charging || level > limit + 2 : !charging || level < limit - 2) {
            state.spent.remove(id);
        }
    }
}

void Rules::setPossible(bool screenOff, bool sleep)
{
    m_missing.clear();
    if (!screenOff)
        m_missing += QStringLiteral("screen-off");
    if (!sleep)
        m_missing += QStringLiteral("sleep");
    emit changed();
}

void Rules::pcLocked(bool locked) { when(locked ? QStringLiteral("locked") : QStringLiteral("unlocked"), nullptr); }

}  // namespace symbolon
