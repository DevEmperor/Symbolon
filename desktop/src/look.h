// How the program looks: the chosen theme, light or dark, and whether things move. The colours are the ones of
// design/themes.json, which the phone uses as well.
#pragma once

#include "settings.h"

#include <QColor>
#include <QFont>
#include <QObject>
#include <QVariantMap>

namespace symbolon {

class Look : public QObject {
    Q_OBJECT
    Q_PROPERTY(QVariantMap colors READ colors NOTIFY changed)
    Q_PROPERTY(bool dark READ dark NOTIFY changed)
    // Maps with id, name, and the colours ground, pc, phone and fill
    Q_PROPERTY(QVariantList themes READ themes NOTIFY changed)
    Q_PROPERTY(bool calm READ calm NOTIFY changed)

public:
    explicit Look(Settings *settings, QObject *parent = nullptr);

    QVariantMap colors() const { return m_colors; }
    bool dark() const { return m_dark; }
    QVariantList themes() const { return m_list; }
    // No movement, because the user or the desktop wants it so
    bool calm() const { return m_calm; }

    // The nearest colour of this hue that can be read on all of these grounds.
    static QColor readable(QColor color, const QList<QColor> &grounds, double least);
    static double contrast(const QColor &a, const QColor &b);

signals:
    void changed();

protected:
    bool eventFilter(QObject *object, QEvent *event) override;

private:
    void update();
    void applyFont();

    Settings *const m_settings;
    QFont m_systemFont;
    QFont m_ownFont;
    QVariantList m_themes;
    QVariantMap m_colors;
    QVariantList m_list;
    bool m_dark = false;
    bool m_calm = false;
};

}  // namespace symbolon
