#include "messages.h"

#include "texts.h"

#include <QDateTime>
#include <QJsonArray>
#include <QLocale>

#include <algorithm>

namespace symbolon {

namespace {
QString digits(const QString &number)
{
    QString result;
    for (const QChar c : number) {
        if (c.isDigit())
            result += c;
    }
    return result;
}

// The same person with and without the code of the country.
bool sameNumber(const QString &a, const QString &b)
{
    const QString left = digits(a);
    const QString right = digits(b);
    if (left.size() < 7 || right.size() < 7)
        return left == right && a.trimmed().compare(b.trimmed(), Qt::CaseInsensitive) == 0;
    return left.right(8) == right.right(8);
}
}  // namespace

Messages::Messages(Phone *phone) : Feature(phone)
{
    connect(this, &Messages::threadChanged, this, &Messages::simChanged);
    connect(this, &Messages::messagesChanged, this, &Messages::simChanged);
    connect(phone, &Phone::changed, this, &Messages::simChanged);
}

void Messages::watch(bool on)
{
    m_watched = on;
    if (on)
        connected();
}

void Messages::connected()
{
    if (!m_watched)
        return;
    send(QStringLiteral("sms-threads"));
    if (m_thread > 0)
        send(QStringLiteral("sms-messages"), {{QStringLiteral("thread"), m_thread}});
    // the ones that were still on their way when the connection was lost
    for (auto it = m_pictures.cbegin(); it != m_pictures.cend(); ++it) {
        if (it.value().toString().isEmpty())
            send(QStringLiteral("sms-picture"), {{QStringLiteral("part"), it.key().toLongLong()}});
    }
}

void Messages::disconnected()
{
    m_loadingOlder = false;
    if (m_sending) {
        m_sending = false;
        m_error = tr("The connection was lost. The phone may have sent the message all the same");
        giveBack();
        emit sendingChanged();
    }
}

void Messages::show(qint64 thread, const QString &name, const QStringList &to)
{
    m_thread = thread;
    m_name = name;
    m_to = to;
    m_messages.clear();
    m_pictures.clear();
    m_more = false;
    m_loadingOlder = false;
    m_error.clear();
    emit threadChanged();
    emit draftChanged();
    emit messagesChanged();
    emit picturesChanged();
    emit sendingChanged();
    if (thread > 0)
        send(QStringLiteral("sms-messages"), {{QStringLiteral("thread"), thread}});
}

void Messages::open(double thread)
{
    for (const QVariant &value : std::as_const(m_threads)) {
        const QVariantMap entry = value.toMap();
        if (entry[QStringLiteral("id")].toDouble() == thread)
            return show(static_cast<qint64>(thread), entry[QStringLiteral("name")].toString(), entry[QStringLiteral("to")].toStringList());
    }
}

void Messages::close() { show(0, {}, {}); }

QVariantMap Messages::threadWith(const QString &number) const
{
    for (const QVariant &value : m_threads) {
        const QVariantMap entry = value.toMap();
        const QStringList to = entry[QStringLiteral("to")].toStringList();
        if (to.size() == 1 && sameNumber(to.first(), number))
            return entry;
    }
    return {};
}

void Messages::write(const QString &number, const QString &name)
{
    if (const QVariantMap known = threadWith(number); !known.isEmpty())
        open(known[QStringLiteral("id")].toDouble());
    else
        show(-1, name.isEmpty() ? number : name, {number});
}

void Messages::loadOlder()
{
    if (!m_more || m_loadingOlder || m_messages.isEmpty())
        return;
    m_loadingOlder = true;
    send(QStringLiteral("sms-messages"), {{QStringLiteral("thread"), m_thread}, {QStringLiteral("before"), m_messages.last().toMap()[QStringLiteral("time")].toLongLong()}});
}

void Messages::wantPicture(double part)
{
    const QString key = QString::number(static_cast<qint64>(part));
    if (m_pictures.contains(key))
        return;
    m_pictures[key] = QString();
    send(QStringLiteral("sms-picture"), {{QStringLiteral("part"), static_cast<qint64>(part)}});
}

void Messages::searchContacts(const QString &text) { send(QStringLiteral("contacts"), {{QStringLiteral("query"), text}}); }

void Messages::sendText(const QString &text)
{
    if (text.trimmed().isEmpty() || m_to.isEmpty() || m_sending)
        return;
    m_sending = m_phone->connected();
    m_error = m_sending ? QString() : tr("The phone is not connected");
    emit sendingChanged();
    if (!m_sending)
        return;
    send(QStringLiteral("sms-send"), {{QStringLiteral("to"), QJsonArray::fromStringList(m_to)}, {QStringLiteral("text"), text}, {QStringLiteral("sim"), sim()}});
    m_sentTo = m_to.join(u';');
    m_sentText = text;
    setDraft({});
}

void Messages::setDraft(const QString &text)
{
    if (text == draft() || m_to.isEmpty())
        return;
    if (text.isEmpty())
        m_drafts.remove(m_to.join(u';'));
    else
        m_drafts[m_to.join(u';')] = text;
    emit draftChanged();
}

int Messages::sim() const
{
    const QVariantMap all = m_phone->sims();
    const QVariantList cards = all[QStringLiteral("sims")].toList();
    const auto there = [&cards](int sim) { return std::ranges::any_of(cards, [sim](const QVariant &card) { return card.toMap()[QStringLiteral("id")].toInt() == sim; }); };
    if (const int chosen = m_sims.value(m_to.join(u';'), -1); there(chosen))
        return chosen;
    for (const QVariant &message : m_messages) {
        if (const int sim = message.toMap().value(QStringLiteral("sim"), -1).toInt(); there(sim))
            return sim;
    }
    return all.value(QStringLiteral("sms"), -1).toInt();
}

void Messages::setSim(int sim)
{
    if (m_to.isEmpty())
        return;
    m_sims[m_to.join(u';')] = sim;
    emit simChanged();
}

void Messages::giveBack()
{
    QString &draft = m_drafts[m_sentTo];
    draft = draft.isEmpty() ? m_sentText : m_sentText + u'\n' + draft;
    emit draftChanged();
}

bool Messages::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("sms-threads")) {
        m_threads.clear();
        for (const QJsonValue value : message.body[QStringLiteral("threads")].toArray()) {
            QVariantMap entry = value.toObject().toVariantMap();
            entry[QStringLiteral("time")] = timeText(value[QStringLiteral("time")].toInteger());
            m_threads.append(entry);
        }
        m_loaded = true;
        emit threadsChanged();
        // the new conversation has got its number
        if (m_thread == -1 && !m_to.isEmpty()) {
            if (const QVariantMap known = threadWith(m_to.first()); !known.isEmpty()) {
                const QString written = draft();
                setDraft({});
                open(known[QStringLiteral("id")].toDouble());
                if (!written.isEmpty())
                    setDraft(written);
            }
        }
    } else if (type == QLatin1String("sms-messages")) {
        messagesArrived(message);
    } else if (type == QLatin1String("sms-picture")) {
        m_pictures[QString::number(message.body[QStringLiteral("part")].toInteger())] = dataUrl(message.blob);
        emit picturesChanged();
    } else if (type == QLatin1String("sms-changed")) {
        connected();
    } else if (type == QLatin1String("sms-sent")) {
        m_sending = false;
        const bool ok = message.body[QStringLiteral("ok")].toBool();
        m_error = ok ? QString() : message.text("error");
        if (!ok)
            giveBack();
        emit sendingChanged();
    } else if (type == QLatin1String("contacts")) {
        m_contacts = message.body[QStringLiteral("contacts")].toArray().toVariantList();
        emit contactsChanged();
    } else {
        return false;
    }
    return true;
}

void Messages::messagesArrived(const Message &message)
{
    if (message.body[QStringLiteral("thread")].toInteger() != m_thread)
        return;
    QVariantList list;
    for (const QJsonValue value : message.body[QStringLiteral("messages")].toArray()) {
        QVariantMap entry = value.toObject().toVariantMap();
        const qint64 time = value[QStringLiteral("time")].toInteger();
        const QDateTime when = QDateTime::fromMSecsSinceEpoch(time);
        entry[QStringLiteral("time")] = time;
        entry[QStringLiteral("clock")] = QLocale().toString(when.time(), QLocale::ShortFormat);
        entry[QStringLiteral("day")] = when.date() == QDate::currentDate() ? tr("Today") : timeText(time);
        list.prepend(entry);
    }
    const bool more = message.body[QStringLiteral("more")].toBool();
    if (message.body[QStringLiteral("older")].toBool()) {
        m_loadingOlder = false;
        m_messages += list;
        m_more = more;
    } else if (!m_messages.isEmpty() && !list.isEmpty()) {
        // a fresh first page; older ones that have been loaded stay
        const qint64 oldest = list.last().toMap()[QStringLiteral("time")].toLongLong();
        QVariantList rest;
        for (const QVariant &old : std::as_const(m_messages)) {
            if (old.toMap()[QStringLiteral("time")].toLongLong() < oldest)
                rest.append(old);
        }
        if (rest.isEmpty())
            m_more = more;
        m_messages = list + rest;
    } else {
        m_messages = list;
        m_more = more;
    }
    emit messagesChanged();
}

}  // namespace symbolon
