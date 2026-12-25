// How the program looks: the chosen theme, light or dark, and whether things move. The colours are the ones of
// design/themes.json, which the phone uses as well: every theme has its greys and one tint.
#pragma once

#include "settings.h"

#include <QColor>
#include <QFont>
#include <QJsonArray>
#include <QObject>
#include <QVariantMap>

namespace symbolon {

class Look : public QObject {
    Q_OBJECT
    Q_PROPERTY(QVariantMap colors READ colors NOTIFY changed)
    Q_PROPERTY(bool dark READ dark NOTIFY changed)
    // Maps with id, name, and the colours ground, pc, phone and fill
    Q_PROPERTY(QVariantList themes READ themes NOTIFY changed)
    // Maps with id and fill, once around the circle and then grey
    Q_PROPERTY(QVariantList tints READ tints NOTIFY changed)
    Q_PROPERTY(bool calm READ calm NOTIFY changed)
    Q_PROPERTY(QString iconSource READ iconSource NOTIFY iconChanged)

public:
    explicit Look(Settings *settings, QObject *parent = nullptr);

    QVariantMap colors() const { return m_colors; }
    bool dark() const { return m_dark; }
    QVariantList themes() const { return m_themes; }
    QVariantList tints() const { return m_tints; }
    // No movement, because the user or the desktop wants it so
    bool calm() const { return m_calm; }

    // The icon of the program in the colour of the theme, and whether it is just the installed one
    QByteArray icon() const { return m_icon; }
    bool iconIsUsual() const { return m_iconIsUsual; }
    QString iconSource() const { return QStringLiteral("data:image/svg+xml;base64,") + QString::fromLatin1(m_icon.toBase64()); }

    // The same colours for a page in a browser, which is light or dark as the other device wants it
    QString styleSheet() const;

    // The id of the tint that comes closest to a colour, out of the "tints" of design/themes.json
    static QString nearestTint(const QColor &color, const QVariantList &tints);

signals:
    void changed();
    void iconChanged();

protected:
    bool eventFilter(QObject *object, QEvent *event) override;

private:
    void update();
    void applyFont();
    void paintIcon(const QString &tint);

    Settings *const m_settings;
    QByteArray m_icon;
    bool m_iconIsUsual = true;
    QFont m_systemFont;
    QFont m_ownFont;
    QVariantList m_allThemes;
    QVariantList m_allTints;
    QVariantMap m_colors;
    QString m_used;  // the tint of the chosen theme
    QVariantList m_themes;
    QVariantList m_tints;
    bool m_dark = false;
    bool m_calm = false;
};

}  // namespace symbolon
