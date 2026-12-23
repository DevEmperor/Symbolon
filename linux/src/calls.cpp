#include "calls.h"

#include "messages.h"
#include "notifier.h"
#include "texts.h"

#include <QImage>

namespace symbolon {

Calls::Calls(Phone *phone) : Feature(phone) {}

Calls::~Calls()
{
    // its buttons need this phone
    m_services.notifier->close(note() + QStringLiteral("-missed"));
}

void Calls::disconnected() { over(); }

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
    if (message.type() != QLatin1String("call"))
        return false;
    const QString state = message.text("state");
    if (!m_services.settings->on("showCalls")) {
        // switched off during a call: it still ends
        if (state != QLatin1String("ringing") && state != QLatin1String("talking"))
            over();
        return true;
    }
    m_number = message.text("number");
    m_who = message.text("name");
    if (m_who.isEmpty())
        m_who = m_number.isEmpty() ? tr("Unknown number") : m_number;
    m_photo = dataUrl(message.blob);
    const QString more = m_who == m_number || m_number.isEmpty() ? QString() : m_number;

    if (state == QLatin1String("ringing") || state == QLatin1String("talking")) {
        m_state = state;
        if (m_services.settings->on("pauseOnCall"))
            m_services.holdMusic(m_phone->hexId(), true);
    }
    if (state == QLatin1String("ringing")) {
        m_services.notifier->show({.id = note(),
                                   .title = m_who,
                                   .body = more.isEmpty() ? tr("Incoming call") : tr("Incoming call, %1").arg(more),
                                   .image = QImage::fromData(message.blob),
                                   .icon = QStringLiteral("call-start"),
                                   .actions = {{QStringLiteral("accept"), tr("Accept")}, {QStringLiteral("decline"), tr("Decline")}, {QStringLiteral("silence"), tr("Silence")}},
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
                        send(QStringLiteral("link"), {{QStringLiteral("url"), QStringLiteral("tel:") + number}});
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
    return true;
}

void Calls::act(const QString &action, const QString &text)
{
    if (m_state.isEmpty())
        return;
    send(QStringLiteral("call-action"), {{QStringLiteral("action"), action}, {QStringLiteral("text"), text}});
}

}  // namespace symbolon
