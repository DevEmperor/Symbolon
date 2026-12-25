// What the phone is playing: in the window, and as a player of this PC (MPRIS), so that the media keys and the controls
// of the desktop work with it.
#pragma once

#include "phones.h"

#include <QDBusAbstractAdaptor>
#include <QDBusConnection>
#include <QDBusObjectPath>
#include <QElapsedTimer>
#include <QTimer>
#include <QVariantMap>

#include <memory>

namespace symbolon {

class PhoneMedia : public Feature {
    Q_OBJECT
    Q_PROPERTY(bool active READ active NOTIFY changed)
    Q_PROPERTY(QString app READ app NOTIFY changed)
    Q_PROPERTY(QString title READ title NOTIFY changed)
    Q_PROPERTY(QString artist READ artist NOTIFY changed)
    Q_PROPERTY(QString cover READ cover NOTIFY changed)
    Q_PROPERTY(bool playing READ playing NOTIFY changed)
    Q_PROPERTY(bool canNext READ canNext NOTIFY changed)
    Q_PROPERTY(bool canPrevious READ canPrevious NOTIFY changed)
    Q_PROPERTY(bool canSeek READ canSeek NOTIFY changed)
    Q_PROPERTY(qint64 length READ length NOTIFY changed)  // ms
    // A film or an episode. Where there is room for three buttons, these are 10 seconds back and forward instead of previous and next.
    Q_PROPERTY(bool lengthy READ lengthy NOTIFY changed)

public:
    explicit PhoneMedia(Phone *phone);
    ~PhoneMedia() override;

    bool active() const { return !m_body.isEmpty(); }
    QString app() const { return text("app"); }
    QString title() const { return text("title"); }
    QString artist() const { return text("artist"); }
    QString album() const { return text("album"); }
    QString cover() const;  // as a file, because the desktop wants it that way
    // After a press on a button here it is what was asked for, until the phone has answered and settled
    bool playing() const { return m_wish.isActive() ? m_wished : flag("playing"); }
    bool canNext() const { return flag("next"); }
    bool canPrevious() const { return flag("previous"); }
    bool canSeek() const { return flag("seek"); }
    qint64 length() const { return m_body[QStringLiteral("length")].toInteger(); }
    bool lengthy() const { return canSeek() && (length() >= 10 * 60 * 1000 || (!canNext() && !canPrevious())); }
    qint64 position() const;
    Q_INVOKABLE qint64 where() const { return position(); }  // it moves all the time, so there is no signal for it
    int volume() const { return m_body[QStringLiteral("volume")].toInt(-1); }
    QString phoneName() const { return m_phone->name(); }

    // play, pause, play-pause, next, previous, stop, position (ms), volume (percent)
    Q_INVOKABLE void act(const QString &action, qint64 value = 0);
    // ms from here, back if it is less than 0
    Q_INVOKABLE void skip(qint64 by) { act(QStringLiteral("position"), std::max<qint64>(0, length() > 0 ? std::min(position() + by, length()) : position() + by)); }

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();

private:
    QString text(const char *key) const { return m_body[QLatin1StringView(key)].toString(); }
    bool flag(const char *key) const { return m_body[QLatin1StringView(key)].toBool(); }
    void publish();
    void tell();
    void keepCover(const QByteArray &picture);

    QJsonObject m_body;
    QElapsedTimer m_since;
    QString m_cover;
    QString m_covered;  // the title it belongs to
    bool m_wished = false;
    QTimer m_wish;
    // Between two pieces, apps have no cover or nothing at all for a moment. Only what stays away is gone.
    QTimer m_bare;
    QTimer m_over;
    std::unique_ptr<QObject> m_player;  // the object on the bus while something is there to play
    QVariantMap m_published;
    qint64 m_expected = 0;              // to notice jumps
};

// The two interfaces of the MPRIS specification
class MprisRoot : public QDBusAbstractAdaptor {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.mpris.MediaPlayer2")
    Q_PROPERTY(bool CanQuit READ no CONSTANT)
    Q_PROPERTY(bool CanRaise READ no CONSTANT)
    Q_PROPERTY(bool HasTrackList READ no CONSTANT)
    Q_PROPERTY(QString Identity READ identity CONSTANT)
    Q_PROPERTY(QString DesktopEntry READ desktopEntry CONSTANT)
    Q_PROPERTY(QStringList SupportedUriSchemes READ none CONSTANT)
    Q_PROPERTY(QStringList SupportedMimeTypes READ none CONSTANT)

public:
    MprisRoot(QObject *object, PhoneMedia *media) : QDBusAbstractAdaptor(object), m_media(media) {}
    bool no() const { return false; }
    QString identity() const { return m_media->phoneName(); }
    QString desktopEntry() const { return QStringLiteral("net.devemperor.Symbolon"); }
    QStringList none() const { return {}; }

public slots:
    void Raise() {}
    void Quit() {}

private:
    PhoneMedia *const m_media;
};

class MprisPlayer : public QDBusAbstractAdaptor {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.mpris.MediaPlayer2.Player")
    Q_PROPERTY(QString PlaybackStatus READ status)
    Q_PROPERTY(double Rate READ rate WRITE setRate)
    Q_PROPERTY(double MinimumRate READ rate CONSTANT)
    Q_PROPERTY(double MaximumRate READ rate CONSTANT)
    Q_PROPERTY(QVariantMap Metadata READ metadata)
    Q_PROPERTY(double Volume READ volume WRITE setVolume)
    Q_PROPERTY(qlonglong Position READ position)
    Q_PROPERTY(bool CanGoNext READ canGoNext)
    Q_PROPERTY(bool CanGoPrevious READ canGoPrevious)
    Q_PROPERTY(bool CanPlay READ yes CONSTANT)
    Q_PROPERTY(bool CanPause READ yes CONSTANT)
    Q_PROPERTY(bool CanSeek READ canSeek)
    Q_PROPERTY(bool CanControl READ yes CONSTANT)

public:
    MprisPlayer(QObject *object, PhoneMedia *media) : QDBusAbstractAdaptor(object), m_media(media) {}

    QString status() const { return m_media->playing() ? QStringLiteral("Playing") : QStringLiteral("Paused"); }
    double rate() const { return 1; }
    void setRate(double) {}
    QVariantMap metadata() const;
    double volume() const { return std::max(0, m_media->volume()) / 100.0; }
    void setVolume(double volume) { m_media->act(QStringLiteral("volume"), qRound(volume * 100)); }
    qlonglong position() const { return m_media->position() * 1000; }
    bool canGoNext() const { return m_media->canNext(); }
    bool canGoPrevious() const { return m_media->canPrevious(); }
    bool canSeek() const { return m_media->canSeek(); }
    bool yes() const { return true; }
    // Everything that can change, for the signal that says so.
    QVariantMap all() const;

public slots:
    void Next() { m_media->act(QStringLiteral("next")); }
    void Previous() { m_media->act(QStringLiteral("previous")); }
    void Pause() { m_media->act(QStringLiteral("pause")); }
    void PlayPause() { m_media->act(QStringLiteral("play-pause")); }
    void Stop() { m_media->act(QStringLiteral("stop")); }
    void Play() { m_media->act(QStringLiteral("play")); }
    void Seek(qlonglong offset) { m_media->skip(offset / 1000); }
    void SetPosition(const QDBusObjectPath &, qlonglong position) { m_media->act(QStringLiteral("position"), position / 1000); }
    void OpenUri(const QString &) {}

signals:
    void Seeked(qlonglong Position);

private:
    PhoneMedia *const m_media;
};

}  // namespace symbolon
