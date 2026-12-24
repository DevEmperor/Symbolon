// A QR code in the window. The three large marks in the corners are drawn round.
#pragma once

#include "qrcode.h"

#include <QColor>
#include <QQuickPaintedItem>

namespace symbolon {

class QrItem : public QQuickPaintedItem {
    Q_OBJECT
    Q_PROPERTY(QString text READ text WRITE setText NOTIFY textChanged)
    Q_PROPERTY(QColor color READ color WRITE setColor NOTIFY colorChanged)

public:
    explicit QrItem(QQuickItem *parent = nullptr);
    void paint(QPainter *painter) override;

    QString text() const { return m_text; }
    void setText(const QString &text);
    QColor color() const { return m_color; }
    void setColor(const QColor &color);

signals:
    void textChanged();
    void colorChanged();

private:
    QString m_text;
    QColor m_color = Qt::black;
    QrCode m_code{QByteArray()};
};

}  // namespace symbolon
