// One app of a phone in a window of its own. It runs on the phone, on a display that nobody sees there.
#pragma once

#include "phonecast.h"

#include <QPointF>

namespace symbolon {

class AppCast : public PhoneCast {
    Q_OBJECT
    Q_PROPERTY(QString app READ app CONSTANT)
    Q_PROPERTY(QString name READ name CONSTANT)
    Q_PROPERTY(QString icon READ icon CONSTANT)  // as a data URL, may be empty
    Q_PROPERTY(QObject *phone READ phoneObject CONSTANT)
    Q_PROPERTY(QSize first READ first CONSTANT)  // how large the window was the last time, or nothing
    Q_PROPERTY(qreal zoom READ zoom NOTIFY zoomChanged)
    Q_PROPERTY(bool above READ above WRITE setAbove NOTIFY aboveChanged)  // the window stays in front of the others

public:
    AppCast(Phone *phone, QString app, QString name, QString icon);

    QString app() const { return m_app; }
    QString name() const { return m_name; }
    QString icon() const { return m_icon; }
    QObject *phoneObject() const { return m_phone; }
    QSize first() const;
    qreal zoom() const { return m_zoom; }
    bool above() const { return m_above; }
    void setAbove(bool above);

    // The window has this much room for it, and each of its units has `ratio` pixels. Begins, or changes the display on the phone.
    Q_INVOKABLE void fit(qreal width, qreal height, qreal ratio);
    // Larger or smaller letters. 0 is as usual.
    Q_INVOKABLE void enlarge(int steps);
    // Mouse and keyboard, see "app" in docs/PROTOCOL.md.
    Q_INVOKABLE void input(const QString &kind, const QVariantMap &values = {});
    // Types what is on the clipboard of this PC.
    Q_INVOKABLE void paste();
    // After something went wrong.
    Q_INVOKABLE void again();

signals:
    void zoomChanged();
    void aboveChanged();

protected:
    QVariantMap usual() const override;

private:
    QVariantMap measures() const;
    void apply();
    void keep();

    const QString m_app;
    const QString m_name;
    const QString m_icon;
    QSizeF m_room;
    qreal m_ratio = 1;
    qreal m_zoom = 1;
    bool m_above = false;
    QTimer m_settle;  // while somebody pulls at the window
};

}  // namespace symbolon
