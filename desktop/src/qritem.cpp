#include "qritem.h"

#include <QPainter>
#include <QPainterPath>

namespace symbolon {

QrItem::QrItem(QQuickItem *parent) : QQuickPaintedItem(parent) { setAntialiasing(true); }

void QrItem::setText(const QString &text)
{
    if (text == m_text)
        return;
    m_text = text;
    m_code = QrCode(text.toUtf8());
    emit textChanged();
    update();
}

void QrItem::setColor(const QColor &color)
{
    if (color == m_color)
        return;
    m_color = color;
    emit colorChanged();
    update();
}

void QrItem::paint(QPainter *painter)
{
    const int n = m_code.size();
    if (n == 0)
        return;
    const double unit = std::min(width(), height()) / n;
    const auto inCorner = [n](int x, int y) { return (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7); };
    QPainterPath path;
    path.setFillRule(Qt::WindingFill);
    for (int y = 0; y < n; ++y) {
        for (int x = 0; x < n; ++x) {
            // a hair larger, so that no light lines show between two of them
            if (m_code.dark(x, y) && !inCorner(x, y))
                path.addRect(QRectF(x * unit, y * unit, unit * 1.02, unit * 1.02));
        }
    }
    painter->setPen(Qt::NoPen);
    painter->setBrush(m_color);
    painter->drawPath(path);
    for (const QPoint corner : {QPoint(0, 0), QPoint(n - 7, 0), QPoint(0, n - 7)}) {
        const QPointF at(corner.x() * unit, corner.y() * unit);
        QPainterPath ring;
        ring.addRoundedRect(QRectF(at, QSizeF(7 * unit, 7 * unit)), 2 * unit, 2 * unit);
        ring.addRoundedRect(QRectF(at + QPointF(unit, unit), QSizeF(5 * unit, 5 * unit)), 1.2 * unit, 1.2 * unit);
        painter->drawPath(ring);
        painter->drawRoundedRect(QRectF(at + QPointF(2 * unit, 2 * unit), QSizeF(3 * unit, 3 * unit)), 0.9 * unit, 0.9 * unit);
    }
}

}  // namespace symbolon
