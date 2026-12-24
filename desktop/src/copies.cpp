#include "copies.h"

#include "settings.h"
#include "texts.h"

#include <QDateTime>

#include <chrono>
#include <utility>

namespace symbolon {

namespace {
const QStringList kAll = {QStringLiteral("contacts"), QStringLiteral("messages"), QStringLiteral("calls")};
}

Copies::Copies(Phone *phone) : Feature(phone)
{
    // ten thousand messages take a while, but not for ever
    m_patience.setSingleShot(true);
    m_patience.setInterval(std::chrono::minutes(3));
    connect(&m_patience, &QTimer::timeout, this, [this] { over(tr("The phone does not answer")); });
}

QVariantMap Copies::state() const
{
    const QVariantMap times = m_services.settings->value(QStringLiteral("copies")).toMap().value(m_phone->hexId()).toMap();
    QVariantMap list;
    for (const QString &what : kAll) {
        const qint64 time = times.value(what).toLongLong();
        list[what] = m_problems.contains(what) ? m_problems[what] : time > 0 ? tr("Last saved: %1").arg(timeText(time)) : QString();
    }
    return list;
}

void Copies::make(const QString &what)
{
    if (!m_making.isEmpty() || !kAll.contains(what) || !m_phone->connected())
        return;
    m_making = what;
    m_problems.remove(what);
    m_patience.start();
    send(QStringLiteral("make-copy"), {{QStringLiteral("what"), what}});
    emit changed();
}

void Copies::over(const QString &problem)
{
    m_patience.stop();
    const QString what = std::exchange(m_making, {});
    if (!problem.isEmpty()) {
        m_problems[what] = problem;
    } else {
        QVariantMap all = m_services.settings->value(QStringLiteral("copies")).toMap();
        QVariantMap mine = all.value(m_phone->hexId()).toMap();
        mine[what] = QDateTime::currentMSecsSinceEpoch();
        all[m_phone->hexId()] = mine;
        m_services.settings->set(QStringLiteral("copies"), all);
    }
    emit changed();
}

void Copies::disconnected()
{
    if (!m_making.isEmpty())
        over(tr("The connection was lost"));
}

bool Copies::received(const Message &message)
{
    if (message.type() != QLatin1String("copy-made"))
        return false;
    const QString what = message.body[QStringLiteral("what")].toString();
    if (what.isEmpty() || what != m_making)
        return true;
    const QString error = message.body[QStringLiteral("error")].toString();
    over(error.isEmpty()                            ? QString()
             : error == QLatin1String("empty")      ? tr("There is nothing to save on the phone")
             : error == QLatin1String("off")        ? tr("Switched off on the phone")
             : error == QLatin1String("permission") ? tr("The phone has to allow it first")
                                                    : tr("The phone could not make the file"));
    return true;
}

}  // namespace symbolon
