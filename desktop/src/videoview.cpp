#include "videoview.h"

#include "phonecast.h"

#include <QQuickWindow>
#include <QSGImageNode>
#include <cmath>

namespace symbolon {

VideoView::VideoView(QQuickItem *parent) : QQuickItem(parent)
{
    setFlag(ItemHasContents);
    connect(this, &VideoView::mirroredChanged, this, &QQuickItem::update);
    connect(this, &VideoView::radiusChanged, this, &QQuickItem::update);
}

VideoView::~VideoView()
{
    if (m_watched)
        m_watched->watch(false);
}

QObject *VideoView::source() const { return m_source; }

void VideoView::itemChange(ItemChange change, const ItemChangeData &data)
{
    QQuickItem::itemChange(change, data);
    // for its parents as well
    if (change == ItemVisibleHasChanged)
        watch();
}

// What nobody sees does not have to be made into a picture.
void VideoView::watch()
{
    PhoneCast *wanted = isVisible() ? m_source.data() : nullptr;
    if (wanted == m_watched)
        return;
    if (m_watched)
        m_watched->watch(false);
    m_watched = wanted;
    if (wanted)
        wanted->watch(true);
}

void VideoView::setSource(QObject *source)
{
    auto *cast = qobject_cast<PhoneCast *>(source);
    if (cast == m_source)
        return;
    if (m_source)
        disconnect(m_source, nullptr, this, nullptr);
    m_source = cast;
    if (cast) {
        connect(cast, &PhoneCast::fresh, this, &VideoView::renew);
        connect(cast, &PhoneCast::changed, this, &VideoView::renew);
    }
    watch();
    renew();
    emit sourceChanged();
}

void VideoView::setStill(const QString &still)
{
    if (still == m_still)
        return;
    m_still = still;
    m_stillPicture = QImage::fromData(QByteArray::fromBase64(QStringView(still).mid(still.indexOf(u',') + 1).toLatin1())).convertToFormat(QImage::Format_RGB32);
    renew();
    emit stillChanged();
}

// A still one fills the area, whatever its shape is.
QImage VideoView::picture() const
{
    if (m_source)
        return m_source->picture();
    const QSize size = m_stillPicture.isNull() ? QSize() : QSizeF(width(), height()).scaled(m_stillPicture.size(), Qt::KeepAspectRatio).toSize();
    return size.isEmpty() || size == m_stillPicture.size() ? m_stillPicture
                                                          : m_stillPicture.copy((m_stillPicture.width() - size.width()) / 2, (m_stillPicture.height() - size.height()) / 2, size.width(), size.height());
}

void VideoView::renew()
{
    m_changed = true;
    const bool ready = !picture().isNull();
    if (ready != m_ready) {
        m_ready = ready;
        emit readyChanged();
    }
    update();
}

// The corners become transparent in the picture itself. That works without a graphics card as well, unlike a mask.
void VideoView::cutCorners(QImage &image, int radius)
{
    if (int(m_cover.size()) != radius * radius) {
        m_cover.resize(radius * radius);
        for (int y = 0; y < radius; ++y)
            for (int x = 0; x < radius; ++x)
                m_cover[y * radius + x] = uchar(255 * std::clamp(radius + 0.5 - std::hypot(radius - x - 0.5, radius - y - 0.5), 0.0, 1.0));
    }
    const int right = image.width() - 1, bottom = image.height() - 1;
    image.reinterpretAsFormat(QImage::Format_ARGB32_Premultiplied);
    for (int y = 0; y < radius; ++y) {
        auto *above = reinterpret_cast<QRgb *>(image.scanLine(y));
        auto *below = reinterpret_cast<QRgb *>(image.scanLine(bottom - y));
        for (int x = 0; x < radius; ++x) {
            const uint cover = m_cover[y * radius + x];
            if (cover == 255)
                break;
            for (QRgb *pixel : {above + x, above + right - x, below + x, below + right - x})
                *pixel = qPremultiply((*pixel & 0xFFFFFF) | cover << 24);
        }
    }
}

QSGNode *VideoView::updatePaintNode(QSGNode *old, UpdatePaintNodeData *)
{
    auto *node = static_cast<QSGImageNode *>(old);
    QImage image = picture();
    if (image.isNull() || width() <= 0 || height() <= 0) {
        delete node;
        return nullptr;
    }
    const int radius = std::min(int(std::lround(m_radius * image.width() / width())), std::min(image.width(), image.height()) / 2);
    if (!node) {
        node = window()->createImageNode();
        node->setOwnsTexture(true);
        node->setFiltering(QSGTexture::Linear);
        // it is usually shown smaller than it is, and fine text would flicker without the smaller copies
        node->setMipmapFiltering(QSGTexture::Linear);
        m_changed = true;
    }
    // all three have to be remembered; the size of a still one changes with the window
    const bool changed = std::exchange(m_changed, false), cut = radius != std::exchange(m_cut, radius), shape = image.size() != std::exchange(m_size, image.size());
    if (changed || cut || shape) {
        const QSizeF size = image.size();
        QQuickWindow::CreateTextureOptions options = QQuickWindow::TextureHasMipmaps;
        if (radius > 0) {
            cutCorners(image, radius);
            options |= QQuickWindow::TextureHasAlphaChannel;
        } else {
            options |= QQuickWindow::TextureIsOpaque;
        }
        node->setTexture(window()->createTextureFromImage(image, options));
        node->setSourceRect(QRectF(QPointF(0, 0), size));
    }    node->setTextureCoordinatesTransform(m_mirrored ? QSGImageNode::MirrorHorizontally : QSGImageNode::NoTransform);
    node->setRect(boundingRect());
    return node;
}

}  // namespace symbolon
