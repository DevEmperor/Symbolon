#include "controls.h"

#include <QDateTime>

#include <cmath>

namespace symbolon {

namespace {
constexpr int kPatience = 4000;  // ms

// The phone rounds to its own steps.
bool agrees(const QVariant &wanted, const QVariant &now)
{
    if (wanted.typeId() == QMetaType::QString || now.typeId() == QMetaType::QString || wanted.typeId() == QMetaType::Bool)
        return wanted.toString() == now.toString();
    return std::abs(wanted.toDouble() - now.toDouble()) <= 7;
}
}  // namespace

Controls::Controls(Phone *phone) : Feature(phone)
{
    m_expiry.setInterval(500);
    connect(&m_expiry, &QTimer::timeout, this, &Controls::expire);
}

QVariantMap Controls::state() const
{
    QVariantMap state = m_state;
    for (auto it = m_wanted.begin(); it != m_wanted.end(); ++it)
        state[it.key()] = it->value;
    return state;
}

void Controls::set(const QString &what, const QVariant &value)
{
    if (!m_phone->connected() || m_can.value(what).toString() != QLatin1String("yes"))
        return;
    m_wanted[what] = {value, QDateTime::currentMSecsSinceEpoch() + kPatience};
    m_expiry.start();
    send(QStringLiteral("control"), {{QStringLiteral("what"), what}, {QStringLiteral("value"), QJsonValue::fromVariant(value)}});
    emit changed();
}

void Controls::expire()
{
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    const auto before = m_wanted.size();
    m_wanted.removeIf([now](const auto &entry) { return entry.value().until < now; });
    if (m_wanted.isEmpty())
        m_expiry.stop();
    if (m_wanted.size() != before)
        emit changed();
}

void Controls::disconnected()
{
    m_wanted.clear();
    m_expiry.stop();
    emit changed();
}

bool Controls::received(const Message &message)
{
    if (message.type() == QLatin1String("control-refused")) {
        const QString what = message.text("what");
        m_wanted.remove(what);
        emit changed();
        emit refused(what, message.text("reason"));
        return true;
    }
    if (message.type() != QLatin1String("controls"))
        return false;
    // only what has changed is sent, the first time everything
    const QVariantMap state = message.body[QStringLiteral("state")].toObject().toVariantMap();
    for (auto it = state.begin(); it != state.end(); ++it)
        m_state[it.key()] = it.value();
    if (message.body.contains(QStringLiteral("can")))
        m_can = message.body[QStringLiteral("can")].toObject().toVariantMap();
    // an older report may still be on its way; only the one that agrees ends the wait
    m_wanted.removeIf([this](const auto &entry) { return agrees(entry.value().value, m_state.value(entry.key())); });
    emit changed();
    return true;
}

}  // namespace symbolon
