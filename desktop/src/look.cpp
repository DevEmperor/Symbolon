#include "look.h"

#include <QApplication>
#include <QEvent>
#include <QFile>
#include <QFontDatabase>
#include <QJsonArray>
#include <QJsonDocument>
#include <QPalette>
#include <QStyle>

#include <algorithm>
#include <cmath>

namespace symbolon {

namespace {
double luminance(const QColor &color)
{
    const auto linear = [](double v) { return v <= 0.04045 ? v / 12.92 : std::pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * linear(color.redF()) + 0.7152 * linear(color.greenF()) + 0.0722 * linear(color.blueF());
}

QColor blend(const QColor &a, const QColor &b, double part)
{
    return QColor::fromRgbF(float(a.redF() + (b.redF() - a.redF()) * part), float(a.greenF() + (b.greenF() - a.greenF()) * part), float(a.blueF() + (b.blueF() - a.blueF()) * part));
}
}  // namespace

Look::Look(Settings *settings, QObject *parent) : QObject(parent), m_settings(settings)
{
    QFile file(QStringLiteral(":/design/themes.json"));
    if (file.open(QIODevice::ReadOnly))
        m_themes = QJsonDocument::fromJson(file.readAll()).array().toVariantList();
    m_systemFont = QApplication::font();
    m_ownFont = m_systemFont;
    for (const int weight : {400, 500, 600})
        QFontDatabase::addApplicationFont(QStringLiteral(":/design/fonts/commissioner-%1.ttf").arg(weight));
    if (QFontDatabase::hasFamily(QStringLiteral("Commissioner")))
        m_ownFont.setFamilies(QStringList{QStringLiteral("Commissioner")} + m_systemFont.families());
    applyFont();
    connect(settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("systemFont"))
            applyFont();
        if (key == QLatin1String("theme") || key == QLatin1String("appearance") || key == QLatin1String("lessMotion"))
            update();
    });
    qApp->installEventFilter(this);
    update();
}

void Look::applyFont()
{
    QApplication::setFont(m_settings->on("systemFont") ? m_systemFont : m_ownFont);
}

double Look::contrast(const QColor &a, const QColor &b)
{
    const double x = luminance(a);
    const double y = luminance(b);
    return (std::max(x, y) + 0.05) / (std::min(x, y) + 0.05);
}

QColor Look::readable(QColor color, const QList<QColor> &grounds, double least)
{
    const bool lighter = !grounds.isEmpty() && luminance(grounds.first()) < 0.2;
    float hue, saturation, lightness;
    color.getHslF(&hue, &saturation, &lightness);
    hue = std::max(hue, 0.f);
    for (int i = 0; i < 100; ++i) {
        const QColor now = QColor::fromHslF(hue, saturation, lightness);
        if (std::ranges::all_of(grounds, [&](const QColor &ground) { return contrast(now, ground) >= least; }))
            return now;
        lightness = std::clamp(lightness + (lighter ? 0.01f : -0.01f), 0.f, 1.f);
    }
    return lighter ? Qt::white : Qt::black;
}

bool Look::eventFilter(QObject *object, QEvent *event)
{
    if (object == qApp && (event->type() == QEvent::ApplicationPaletteChange || event->type() == QEvent::StyleChange))
        update();
    return QObject::eventFilter(object, event);
}

void Look::update()
{
    const QPalette palette = QApplication::palette();
    const QString appearance = m_settings->text("appearance");
    m_dark = appearance == QLatin1String("dark") || (appearance != QLatin1String("light") && palette.color(QPalette::Window).lightness() < 128);
    m_calm = m_settings->on("lessMotion") || QApplication::style()->styleHint(QStyle::SH_Widget_Animation_Duration) == 0;

    const QString mode = m_dark ? QStringLiteral("dark") : QStringLiteral("light");
    const QString wanted = m_settings->text("theme");
    m_list.clear();
    m_colors.clear();
    for (const QVariant &entry : std::as_const(m_themes)) {
        const QVariantMap theme = entry.toMap();
        QVariantMap colors = theme[mode].toMap();
        if (!colors.contains(QStringLiteral("fill"))) {
            // the accent of the desktop, made readable
            const QColor accent = palette.color(QPalette::Highlight);
            const QColor card = colors[QStringLiteral("card")].value<QColor>();
            const QColor soft = blend(card, accent, m_dark ? 0.26 : 0.14);
            colors[QStringLiteral("soft")] = soft.name();
            colors[QStringLiteral("accent")] = readable(accent, {card, colors[QStringLiteral("tile")].value<QColor>(), colors[QStringLiteral("ground")].value<QColor>(), soft}, 4.6).name();
            const QColor fill = readable(accent, {Qt::white}, 4.6);
            colors[QStringLiteral("fill")] = fill.name();
            colors[QStringLiteral("fillOver")] = fill.darker(115).name();
        }
        QVariantMap small{{QStringLiteral("id"), theme[QStringLiteral("id")]}, {QStringLiteral("name"), theme[QStringLiteral("name")]}};
        for (const auto &name : {QStringLiteral("ground"), QStringLiteral("pc"), QStringLiteral("phone"), QStringLiteral("fill"), QStringLiteral("text")})
            small[name] = colors[name];
        m_list.append(small);
        if (m_colors.isEmpty() || theme[QStringLiteral("id")].toString() == wanted)
            m_colors = colors;
    }
    emit changed();
}

}  // namespace symbolon
