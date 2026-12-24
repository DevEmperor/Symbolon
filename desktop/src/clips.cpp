#include "clips.h"

#include "texts.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QImage>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QSaveFile>

#include <algorithm>

namespace symbolon {

namespace {
constexpr qsizetype kMostText = 200'000;

QString idOf(const QString &text, const QByteArray &image)
{
    return QString::fromLatin1(QCryptographicHash::hash(text.toUtf8() + image, QCryptographicHash::Sha256).toHex().left(24));
}

QString kindOf(const QString &text)
{
    static const QRegularExpression link(QStringLiteral("^https?://\\S+$"), QRegularExpression::CaseInsensitiveOption);
    static const QRegularExpression color(QStringLiteral("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})$"));
    const QString trimmed = text.trimmed();
    return link.match(trimmed).hasMatch() ? QStringLiteral("link") : color.match(trimmed).hasMatch() ? QStringLiteral("color") : QStringLiteral("text");
}

QString thumbOf(const QByteArray &image)
{
    const QImage picture = QImage::fromData(image);
    if (picture.isNull())
        return {};
    QByteArray small;
    QBuffer buffer(&small);
    buffer.open(QIODevice::WriteOnly);
    picture.scaled(360, 240, Qt::KeepAspectRatio, Qt::SmoothTransformation).save(&buffer, "PNG");
    return dataUrl(small);
}

bool writePrivate(const QString &path, const QByteArray &data)
{
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly))
        return false;
    file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    file.write(data);
    return file.commit();
}
}  // namespace

Clips::Clips(Settings *settings, std::function<void(const QString &, const QByteArray &, const QString &)> use, QObject *parent)
    : QObject(parent), m_settings(settings), m_use(std::move(use))
{
    m_soon.setSingleShot(true);
    m_soon.setInterval(1500);
    connect(&m_soon, &QTimer::timeout, this, &Clips::save);
    connect(settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("clipHistory") && !m_settings->on("clipHistory"))
            clear();
        else if (key == QLatin1String("clipCount"))
            shorten();
    });
    load();
}

Clips::~Clips()
{
    if (m_soon.isActive())
        save();
}

void Clips::load()
{
    QFile file(m_settings->folder() + QStringLiteral("/clips.json"));
    if (!file.open(QIODevice::ReadOnly))
        return;
    for (const QJsonValue value : QJsonDocument::fromJson(file.readAll()).array()) {
        Clip clip{value[QStringLiteral("id")].toString(), value[QStringLiteral("text")].toString(), value[QStringLiteral("image")].toString(), value[QStringLiteral("type")].toString(),
                  value[QStringLiteral("from")].toString(), value[QStringLiteral("time")].toInteger(), value[QStringLiteral("pinned")].toBool(), {}};
        if (!clip.image.isEmpty()) {
            QFile picture(folder() + u'/' + clip.image);
            if (clip.image.contains(u'/') || !picture.open(QIODevice::ReadOnly))
                continue;
            clip.thumb = thumbOf(picture.readAll());
        }
        if (!clip.id.isEmpty() && (!clip.text.isEmpty() || !clip.thumb.isEmpty()))
            m_clips.append(clip);
    }
}

void Clips::save()
{
    m_soon.stop();
    QJsonArray list;
    for (const Clip &clip : std::as_const(m_clips)) {
        list.append(QJsonObject{{QStringLiteral("id"), clip.id}, {QStringLiteral("text"), clip.text}, {QStringLiteral("image"), clip.image}, {QStringLiteral("type"), clip.type},
                                {QStringLiteral("from"), clip.from}, {QStringLiteral("time"), clip.time}, {QStringLiteral("pinned"), clip.pinned}});
    }
    QDir().mkpath(m_settings->folder());
    writePrivate(m_settings->folder() + QStringLiteral("/clips.json"), QJsonDocument(list).toJson(QJsonDocument::Compact));
}

void Clips::add(const QString &text, const QByteArray &image, const QString &type, const QString &from)
{
    if (!m_settings->on("clipHistory") || (text.trimmed().isEmpty() && image.isEmpty()) || text.size() > kMostText)
        return;
    const QString id = idOf(text, image);
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    if (Clip *known = find(id)) {
        // copied once more, or it has come back from the phone
        if (now - known->time > 3000)
            known->from = from;
        known->time = now;
        const auto at = known - m_clips.data();
        m_clips.move(at, 0);
    } else {
        Clip clip{id, text, {}, type, from, now, false, {}};
        if (!image.isEmpty()) {
            clip.thumb = thumbOf(image);
            if (clip.thumb.isEmpty())
                return;
            QDir().mkpath(folder());
            QFile::setPermissions(folder(), QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
            clip.image = id;
            if (!writePrivate(folder() + u'/' + clip.image, image))
                return;
        }
        m_clips.prepend(clip);
    }
    shorten();
    m_soon.start();
    emit changed();
}

void Clips::shorten()
{
    const int most = std::clamp(m_settings->value(QStringLiteral("clipCount")).toInt(), 10, 500);
    int free = 0;
    for (qsizetype i = 0; i < m_clips.size();) {
        if (!m_clips[i].pinned && ++free > most) {
            drop(m_clips[i]);
            m_clips.removeAt(i);
        } else {
            ++i;
        }
    }
}

void Clips::drop(const Clip &clip)
{
    if (!clip.image.isEmpty())
        QFile::remove(folder() + u'/' + clip.image);
}

Clips::Clip *Clips::find(const QString &id)
{
    const auto found = std::ranges::find(m_clips, id, &Clip::id);
    return found == m_clips.end() ? nullptr : &*found;
}

QVariantMap Clips::describe(const Clip &clip) const
{
    const QString kind = clip.image.isEmpty() ? kindOf(clip.text) : QStringLiteral("image");
    return {{QStringLiteral("id"), clip.id}, {QStringLiteral("kind"), kind}, {QStringLiteral("text"), clip.text.left(600).trimmed()}, {QStringLiteral("picture"), clip.thumb},
            {QStringLiteral("from"), clip.from}, {QStringLiteral("time"), timeText(clip.time)}, {QStringLiteral("pinned"), clip.pinned}};
}

QVariantList Clips::list() const
{
    QVariantList list;
    for (const bool pinned : {true, false}) {
        for (const Clip &clip : m_clips) {
            if (clip.pinned == pinned)
                list.append(describe(clip));
        }
    }
    return list;
}

QVariantMap Clips::latest() const { return m_clips.isEmpty() ? QVariantMap() : describe(m_clips.first()); }

QString Clips::textOf(const QString &id) const
{
    const auto found = std::ranges::find(m_clips, id, &Clip::id);
    return found == m_clips.end() ? QString() : found->text;
}

QByteArray Clips::imageOf(const QString &id, QString *type) const
{
    const auto found = std::ranges::find(m_clips, id, &Clip::id);
    if (found == m_clips.end() || found->image.isEmpty())
        return {};
    if (type)
        *type = found->type;
    QFile file(folder() + u'/' + found->image);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

void Clips::copy(const QString &id)
{
    if (const Clip *clip = find(id)) {
        QString type;
        const QByteArray image = imageOf(id, &type);
        m_use(clip->text, image, type);
    }
}

void Clips::pin(const QString &id, bool on)
{
    if (Clip *clip = find(id)) {
        clip->pinned = on;
        m_soon.start();
        emit changed();
    }
}

void Clips::remove(const QString &id)
{
    if (Clip *clip = find(id)) {
        drop(*clip);
        m_clips.removeAt(clip - m_clips.data());
        m_soon.start();
        emit changed();
    }
}

void Clips::clear()
{
    for (const Clip &clip : std::as_const(m_clips)) {
        if (!clip.pinned)
            drop(clip);
    }
    m_clips.removeIf([](const Clip &clip) { return !clip.pinned; });
    save();
    emit changed();
}

}  // namespace symbolon
