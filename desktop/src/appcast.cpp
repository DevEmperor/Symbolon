#include "appcast.h"

#include <QClipboard>
#include <QGuiApplication>

#include <algorithm>
#include <array>
#include <cmath>

namespace symbolon {

namespace {
constexpr std::array kZooms = {0.7, 0.8, 0.9, 1.0, 1.15, 1.3, 1.5, 1.75, 2.0};
constexpr qreal kDots = 160;  // of Android: one of its units is then one of the window
}  // namespace

AppCast::AppCast(Phone *phone, QString app, QString name, QString icon)
    : PhoneCast(phone, Kind::App), m_app(std::move(app)), m_name(std::move(name)), m_icon(std::move(icon))
{
    const QVariantMap known = m_services.settings->value(QStringLiteral("appWindows")).toMap()[m_app].toMap();
    m_zoom = known.value(QStringLiteral("zoom"), 1.0).toReal();
    m_above = known[QStringLiteral("above")].toBool();
    m_settle.setSingleShot(true);
    m_settle.setInterval(160);
    connect(&m_settle, &QTimer::timeout, this, &AppCast::apply);
}

QSize AppCast::first() const
{
    const QVariantMap known = m_services.settings->value(QStringLiteral("appWindows")).toMap()[m_app].toMap();
    return {known[QStringLiteral("width")].toInt(), known[QStringLiteral("height")].toInt()};
}

QVariantMap AppCast::usual() const
{
    QVariantMap all = PhoneCast::usual();
    all.remove(QStringLiteral("size"));
    all.remove(QStringLiteral("dark"));
    all[QStringLiteral("sound")] = m_services.settings->on("appSound");
    all[QStringLiteral("app")] = m_app;
    all.insert(measures());
    return all;
}

QVariantMap AppCast::measures() const
{
    return {{QStringLiteral("width"), static_cast<int>(std::lround(m_room.width() * m_ratio))},
            {QStringLiteral("height"), static_cast<int>(std::lround(m_room.height() * m_ratio))},
            {QStringLiteral("density"), static_cast<int>(std::lround(kDots * m_ratio * m_zoom))}};
}

void AppCast::fit(qreal width, qreal height, qreal ratio)
{
    if (width < 1 || height < 1 || (m_room == QSizeF(width, height) && m_ratio == ratio))
        return;
    const bool begins = m_room.isEmpty();
    m_room = {width, height};
    m_ratio = ratio;
    if (begins)
        start();
    else
        m_settle.start();
}

void AppCast::apply()
{
    change(measures());
    keep();
}

void AppCast::keep()
{
    QVariantMap all = m_services.settings->value(QStringLiteral("appWindows")).toMap();
    all[m_app] = QVariantMap{{QStringLiteral("width"), qRound(m_room.width())}, {QStringLiteral("height"), qRound(m_room.height())}, {QStringLiteral("zoom"), m_zoom}, {QStringLiteral("above"), m_above}};
    m_services.settings->set(QStringLiteral("appWindows"), all);
}

void AppCast::setAbove(bool above)
{
    if (above == m_above)
        return;
    m_above = above;
    keep();
    emit aboveChanged();
}

void AppCast::enlarge(int steps)
{
    const auto now = std::ranges::min_element(kZooms, {}, [this](double zoom) { return std::abs(zoom - m_zoom); }) - kZooms.begin();
    const qreal zoom = steps == 0 ? 1.0 : kZooms[std::clamp<qsizetype>(now + steps, 0, kZooms.size() - 1)];
    if (zoom == m_zoom)
        return;
    m_zoom = zoom;
    emit zoomChanged();
    apply();
}

void AppCast::input(const QString &kind, const QVariantMap &values)
{
    QVariantMap input = values;
    input[QStringLiteral("kind")] = kind;
    change({{QStringLiteral("input"), input}});
}

void AppCast::paste()
{
    if (const QString text = QGuiApplication::clipboard()->text(); !text.isEmpty())
        input(QStringLiteral("text"), {{QStringLiteral("text"), text}});
}

void AppCast::again() { start(); }

}  // namespace symbolon
