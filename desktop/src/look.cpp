#include "look.h"

#include <QApplication>
#include <QEvent>
#include <QFile>
#include <QFontDatabase>
#include <QJsonDocument>
#include <QJsonObject>
#include <QPalette>
#include <QStyle>

#include <algorithm>
#include <cstdlib>

namespace symbolon {

namespace {
const QString kId = QStringLiteral("id");
const QString kFill = QStringLiteral("fill");
}  // namespace

Look::Look(Settings *settings, QObject *parent) : QObject(parent), m_settings(settings)
{
    QFile file(QStringLiteral(":/design/themes.json"));
    if (file.open(QIODevice::ReadOnly)) {
        const QJsonObject all = QJsonDocument::fromJson(file.readAll()).object();
        m_allThemes = all[QStringLiteral("themes")].toArray().toVariantList();
        m_allTints = all[QStringLiteral("tints")].toArray().toVariantList();
    }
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
        if (key == QLatin1String("theme") || key == QLatin1String("ownTint") || key == QLatin1String("appearance") || key == QLatin1String("lessMotion"))
            update();
    });
    qApp->installEventFilter(this);
    update();
}

void Look::applyFont()
{
    QApplication::setFont(m_settings->on("systemFont") ? m_systemFont : m_ownFont);
}

QString Look::nearestTint(const QColor &color, const QVariantList &tints)
{
    // too pale to have a hue
    if (color.hsvSaturationF() < 0.12f)
        return QStringLiteral("grey");
    QString best;
    int least = 360;
    for (const QVariant &entry : tints) {
        const QVariantMap tint = entry.toMap();
        const QColor fill = tint[QStringLiteral("light")].toMap()[kFill].value<QColor>();
        if (fill.hsvSaturationF() < 0.12f)
            continue;
        const int apart = std::abs(fill.hsvHue() - color.hsvHue());
        if (std::min(apart, 360 - apart) < least) {
            least = std::min(apart, 360 - apart);
            best = tint[kId].toString();
        }
    }
    return best;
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
    QHash<QString, QVariantMap> tints;
    m_tints.clear();
    for (const QVariant &entry : std::as_const(m_allTints)) {
        const QVariantMap tint = entry.toMap();
        tints[tint[kId].toString()] = tint[mode].toMap();
        m_tints.append(QVariantMap{{kId, tint[kId]}, {kFill, tint[mode].toMap()[kFill]}});
    }

    const QString wanted = m_settings->text("theme");
    QString used;
    m_themes.clear();
    m_colors.clear();
    for (const QVariant &entry : std::as_const(m_allThemes)) {
        const QVariantMap theme = entry.toMap();
        QString tint = theme[QStringLiteral("tint")].toString();
        if (tint == QLatin1String("system"))
            tint = nearestTint(palette.color(QPalette::Highlight), m_allTints);
        else if (tint == QLatin1String("own"))
            tint = m_settings->text("ownTint");
        QVariantMap colors = theme[mode].toMap();
        colors.insert(tints.contains(tint) ? tints[tint] : tints[QStringLiteral("grey")]);
        QVariantMap small{{kId, theme[kId]}, {QStringLiteral("name"), theme[QStringLiteral("name")]}};
        for (const auto &name : {QStringLiteral("ground"), QStringLiteral("pc"), QStringLiteral("phone"), kFill, QStringLiteral("text")})
            small[name] = colors[name];
        m_themes.append(small);
        if (m_colors.isEmpty() || theme[kId].toString() == wanted) {
            m_colors = colors;
            used = tint;
        }
    }
    m_used = used;
    emit changed();
    paintIcon(used);
}

QString Look::styleSheet() const
{
    const auto entry = [](const QVariantList &list, const QString &id) {
        for (const QVariant &one : list) {
            if (one.toMap()[kId].toString() == id)
                return one.toMap();
        }
        return list.isEmpty() ? QVariantMap() : list.first().toMap();
    };
    const QVariantMap theme = entry(m_allThemes, m_settings->text("theme")), tint = entry(m_allTints, m_used);
    const auto block = [&](const QString &mode) {
        QVariantMap colors = theme[mode].toMap();
        colors.insert(tint[mode].toMap());
        QString text = QStringLiteral(":root{");
        for (const auto &[name, color] : {std::pair{"ground", "ground"}, {"card", "card"}, {"tile", "tile"}, {"line", "line"}, {"text", "text"}, {"dim", "dim"}, {"pc", "pc"},
                                          {"pc-mark", "pcMark"}, {"phone", "phone"}, {"phone-mark", "phoneMark"}, {"soft", "soft"}, {"accent", "accent"}, {"fill", "fill"}, {"over", "fillOver"}}) {
            if (const QString value = colors[QLatin1String(color)].toString(); !value.isEmpty())
                text += QStringLiteral("--%1:%2;").arg(QLatin1String(name), value);
        }
        return text + u'}';
    };
    return block(QStringLiteral("light")) + QStringLiteral("@media (prefers-color-scheme:dark){") + block(QStringLiteral("dark")) + u'}';
}

void Look::paintIcon(const QString &tint)
{
    QFile file(QStringLiteral(":/data/net.devemperor.Symbolon.svg"));
    if (!file.open(QIODevice::ReadOnly))
        return;
    const QByteArray usual = file.readAll();
    QByteArray icon = usual;
    const auto halves = [this](const QString &id) {
        for (const QVariant &entry : std::as_const(m_allTints)) {
            if (entry.toMap()[kId].toString() == id)
                return entry.toMap()[QStringLiteral("icon")].toStringList();
        }
        return QStringList{};
    };
    // it is drawn in the colour of the first theme
    const QStringList from = halves(m_allThemes.isEmpty() ? QString() : m_allThemes.first().toMap()[QStringLiteral("tint")].toString());
    const QStringList to = halves(tint);
    for (int i = 0; i < std::min(from.size(), to.size()); ++i)
        icon.replace(from[i].toLatin1(), to[i].toLatin1());
    if (icon == m_icon)
        return;
    m_icon = icon;
    m_iconIsUsual = icon == usual;
    emit iconChanged();
}

}  // namespace symbolon
