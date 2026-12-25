#include "calls.h"

#include "messages.h"
#include "notifier.h"
#include "texts.h"

#include <QDateTime>
#include <QImage>
#include <QLocale>

namespace symbolon {

namespace {
QString lengthText(int seconds)
{
    if (seconds < 60)
        return Calls::tr("%1 s").arg(seconds);
    if (seconds < 3600)
        return Calls::tr("%1 min").arg((seconds + 30) / 60);
    return Calls::tr("%1 h %2 min").arg(seconds / 3600).arg(seconds % 3600 / 60);
}
}  // namespace

Calls::Calls(Phone *phone) : Feature(phone)
{
    m_newsTimer.setSingleShot(true);
    m_newsTimer.setInterval(8000);
    connect(&m_newsTimer, &QTimer::timeout, this, [this] { say({}); });
}

Calls::~Calls()
{
    // its buttons need this phone
    m_services.notifier->close(note() + QStringLiteral("-missed"));
}

void Calls::connected()
{
    if (m_watched)
        send(QStringLiteral("call-log"));
}

void Calls::disconnected()
{
    m_loadingOlder = false;
    over();
    say({});
}

// --- the list ---------------------------------------------------------------------------------------------

void Calls::watch(bool on)
{
    m_watched = on;
    if (on)
        connected();
}

void Calls::loadOlder()
{
    if (!m_more || m_loadingOlder || m_entries.isEmpty())
        return;
    m_loadingOlder = true;
    send(QStringLiteral("call-log"), {{QStringLiteral("before"), m_entries.last()[QStringLiteral("time")]}});
}

void Calls::arrange()
{
    m_log.clear();
    for (const QJsonValue value : std::as_const(m_entries)) {
        const qint64 time = value[QStringLiteral("time")].toInteger();
        const QDateTime when = QDateTime::fromMSecsSinceEpoch(time);
        const QString day = when.date() == QDate::currentDate() ? tr("Today") : timeText(time);
        const QString number = value[QStringLiteral("number")].toString();
        const QString kind = value[QStringLiteral("kind")].toString();
        if (!m_log.isEmpty()) {
            QVariantMap last = m_log.last().toMap();
            if (last[QStringLiteral("number")] == number && last[QStringLiteral("kind")] == kind && last[QStringLiteral("day")] == day) {
                last[QStringLiteral("count")] = last[QStringLiteral("count")].toInt() + 1;
                m_log.last() = last;
                continue;
            }
        }
        QString name = value[QStringLiteral("name")].toString();
        if (name.isEmpty())
            name = number.isEmpty() ? tr("Unknown number") : number;
        const int seconds = value[QStringLiteral("seconds")].toInt();
        m_log.append(QVariantMap{{QStringLiteral("id"), value[QStringLiteral("id")].toVariant()},
                                 {QStringLiteral("number"), number},
                                 {QStringLiteral("name"), name},
                                 {QStringLiteral("kind"), kind},
                                 {QStringLiteral("day"), day},
                                 {QStringLiteral("clock"), QLocale().toString(when.time(), QLocale::ShortFormat)},
                                 {QStringLiteral("length"), seconds > 0 ? lengthText(seconds) : QString()},
                                 {QStringLiteral("count"), 1}});
    }
    emit logChanged();
}

void Calls::wantFace(const QString &number)
{
    if (number.isEmpty() || m_faces.contains(number) || !m_phone->connected())
        return;
    m_faces[number] = QString();
    send(QStringLiteral("face"), {{QStringLiteral("number"), number}});
}

// --- a new call -------------------------------------------------------------------------------------------

void Calls::dial(const QString &number, const QString &name, int sim)
{
    if (number.trimmed().isEmpty() || !m_phone->connected())
        return;
    m_dialled = name.isEmpty() ? number : name;
    send(QStringLiteral("dial"), {{QStringLiteral("number"), number.trimmed()}, {QStringLiteral("sim"), sim}});
}

void Calls::say(const QString &news)
{
    if (!news.isEmpty())
        m_newsTimer.start();
    if (news == m_news)
        return;
    m_news = news;
    emit newsChanged();
}

// --- the call that is going on ----------------------------------------------------------------------------

void Calls::over()
{
    if (m_state.isEmpty())
        return;
    m_state.clear();
    m_services.notifier->close(note());
    m_services.holdMusic(m_phone->hexId(), false);
    emit changed();
}

bool Calls::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("call")) {
        callArrived(message);
    } else if (type == QLatin1String("call-log")) {
        const QJsonArray list = message.body[QStringLiteral("calls")].toArray();
        const bool older = message.body[QStringLiteral("older")].toBool();
        if (older) {
            m_loadingOlder = false;
            for (const QJsonValue value : list)
                m_entries.append(value);
        } else {
            m_entries = list;
        }
        m_more = message.body[QStringLiteral("more")].toBool();
        m_loaded = true;
        arrange();
    } else if (type == QLatin1String("calls-changed")) {
        connected();
    } else if (type == QLatin1String("face")) {
        if (!message.blob.isEmpty()) {
            m_faces[message.text("number")] = dataUrl(message.blob);
            emit facesChanged();
        }
    } else if (type == QLatin1String("dialled")) {
        const QString how = message.text("how");
        say(how == QLatin1String("calling") ? tr("The phone calls %1").arg(m_dialled) : how == QLatin1String("ready") ? tr("The number is ready on the phone") : tr("The phone cannot make this call"));
    } else {
        return false;
    }
    return true;
}

void Calls::callArrived(const Message &message)
{
    const QString state = message.text("state");
    if (!m_services.settings->on("showCalls")) {
        // switched off during a call: it still ends
        if (state != QLatin1String("ringing") && state != QLatin1String("talking"))
            over();
        return;
    }
    m_number = message.text("number");
    m_who = message.text("name");
    if (m_who.isEmpty())
        m_who = m_number.isEmpty() ? tr("Unknown number") : m_number;
    m_photo = dataUrl(message.blob);
    const QString more = m_who == m_number || m_number.isEmpty() ? QString() : m_number;

    if (state == QLatin1String("ringing") || state == QLatin1String("talking")) {
        m_state = state;
        m_loud = state == QLatin1String("ringing") && !message.body[QStringLiteral("quiet")].toBool();
        if (m_services.settings->on("pauseOnCall"))
            m_services.holdMusic(m_phone->hexId(), true);
    }
    if (state == QLatin1String("ringing")) {
        QList<std::pair<QString, QString>> actions = {{QStringLiteral("accept"), tr("Accept")}, {QStringLiteral("decline"), tr("Decline")}};
        if (m_loud)
            actions.append({QStringLiteral("silence"), tr("Silence")});
        m_services.notifier->show({.id = note(),
                                   .title = m_who,
                                   .body = more.isEmpty() ? tr("Incoming call") : tr("Incoming call, %1").arg(more),
                                   .image = QImage::fromData(message.blob),
                                   .icon = QStringLiteral("call-start"),
                                   .actions = actions,
                                   .replyHint = m_number.isEmpty() ? QString() : tr("Decline with a message"),
                                   .urgent = true,
                                   .stays = true,
                                   .activated = [this](const QString &action, const QString &text) {
                                       if (action == QLatin1String("reply"))
                                           act(QStringLiteral("decline-with-text"), text);
                                       else if (action != QLatin1String("default"))
                                           act(action);
                                   },
                                   .dismissed = [this] { act(QStringLiteral("silence")); }});
    } else if (state == QLatin1String("talking")) {
        m_services.notifier->close(note());
    } else {
        over();
        if (state == QLatin1String("missed")) {
            Notifier::Note missed{.id = note() + QStringLiteral("-missed"), .title = tr("Missed call from %1").arg(m_who), .body = more, .image = QImage::fromData(message.blob),
                                  .icon = QStringLiteral("call-missed")};
            if (!m_number.isEmpty()) {
                missed.actions = {{QStringLiteral("call"), tr("Call back")}, {QStringLiteral("write"), tr("Write a message")}};
                missed.activated = [this, number = m_number, who = m_who](const QString &action, const QString &) {
                    if (!m_phone->connected()) {
                        m_services.warn(tr("That did not work"), tr("%1 is not connected").arg(m_phone->name()));
                    } else if (action == QLatin1String("call")) {
                        dial(number, who);
                    } else if (action == QLatin1String("write")) {
                        m_phone->messages()->write(number, who);
                        m_services.showPage(m_phone, QStringLiteral("messages"));
                    }
                };
            }
            m_services.notifier->show(missed);
        }
    }
    emit changed();
}

void Calls::act(const QString &action, const QString &text)
{
    const bool silence = action == QLatin1String("silence");
    if (m_state.isEmpty() || (silence && !m_loud))
        return;
    send(QStringLiteral("call-action"), {{QStringLiteral("action"), action}, {QStringLiteral("text"), text}});
    if (silence) {
        m_loud = false;
        emit changed();
    }
}

}  // namespace symbolon
