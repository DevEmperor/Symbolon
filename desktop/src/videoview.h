// Shows the pictures of a cast in the window.
#pragma once

#include <QImage>
#include <QPointer>
#include <QQuickItem>
#include <vector>

namespace symbolon {

class PhoneCast;

class VideoView : public QQuickItem {
    Q_OBJECT
    Q_PROPERTY(QObject *source READ source WRITE setSource NOTIFY sourceChanged)
    Q_PROPERTY(QString still READ still WRITE setStill NOTIFY stillChanged)  // a picture as a data address, instead of a cast
    Q_PROPERTY(bool mirrored MEMBER m_mirrored NOTIFY mirroredChanged)  // like looking into a mirror
    Q_PROPERTY(qreal radius MEMBER m_radius NOTIFY radiusChanged)       // of its corners
    Q_PROPERTY(bool ready READ ready NOTIFY readyChanged)               // there is something to see

public:
    explicit VideoView(QQuickItem *parent = nullptr);
    ~VideoView() override;

    QObject *source() const;
    void setSource(QObject *source);
    QString still() const { return m_still; }
    void setStill(const QString &still);
    bool ready() const { return m_ready; }

signals:
    void sourceChanged();
    void stillChanged();
    void mirroredChanged();
    void radiusChanged();
    void readyChanged();

protected:
    void itemChange(ItemChange change, const ItemChangeData &data) override;
    QSGNode *updatePaintNode(QSGNode *old, UpdatePaintNodeData *) override;

private:
    void renew();
    void watch();
    QImage picture() const;
    void cutCorners(QImage &image, int radius);

    std::vector<uchar> m_cover;  // how much of each pixel of a corner stays
    int m_cut = 0;
    QSize m_size;
    QPointer<PhoneCast> m_source;
    QPointer<PhoneCast> m_watched;
    QString m_still;
    QImage m_stillPicture;
    bool m_mirrored = false;
    qreal m_radius = 0;
    bool m_ready = false;
    bool m_changed = false;
};

}  // namespace symbolon
