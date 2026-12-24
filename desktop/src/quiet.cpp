#include "quiet.h"

#include "settings.h"

#include <QDateTime>
#include <QLocale>

#include <algorithm>

namespace symbolon {

namespace {
constexpr qint64 kNoEnd = 253'402'300'799'000;  // the end of the year 9999
}

Quiet::Quiet(Settings *settings, QObject *parent) : QObject(parent), m_settings(settings)
{
    m_timer.setSingleShot(true);
    connect(&m_timer, &QTimer::timeout, this, &Quiet::wait);
    connect(settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("quietUntil"))
            wait();
    });
    wait();
}

qint64 Quiet::until() const { return m_settings->value(QStringLiteral("quietUntil")).toLongLong(); }

bool Quiet::on() const { return until() > QDateTime::currentMSecsSinceEpoch(); }

QString Quiet::text() const
{
    if (!on())
        return {};
    if (until() >= kNoEnd)
        return tr("until you end it");
    const QDateTime end = QDateTime::fromMSecsSinceEpoch(until());
    const QString clock = QLocale().toString(end.time(), QLocale::ShortFormat);
    return end.date() == QDate::currentDate() ? tr("until %1").arg(clock) : tr("until tomorrow, %1").arg(clock);
}

void Quiet::wait()
{
    // in steps, because the clock may be moved and the computer may sleep in between
    if (on())
        m_timer.start(int(std::clamp<qint64>(until() - QDateTime::currentMSecsSinceEpoch(), 50, 30'000)));
    else
        m_timer.stop();
    emit changed();
}

void Quiet::pause(int minutes)
{
    m_settings->set(QStringLiteral("quietUntil"), minutes > 0 ? QDateTime::currentMSecsSinceEpoch() + minutes * 60'000LL : kNoEnd);
}

void Quiet::pauseUntilMorning()
{
    QDateTime morning(QDate::currentDate(), QTime(7, 0));
    if (morning <= QDateTime::currentDateTime())
        morning = QDateTime(QDate::currentDate().addDays(1), QTime(7, 0));
    m_settings->set(QStringLiteral("quietUntil"), morning.toMSecsSinceEpoch());
}

void Quiet::resume() { m_settings->set(QStringLiteral("quietUntil"), 0LL); }

}  // namespace symbolon
