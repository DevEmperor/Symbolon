// What has been copied lately, on this PC and on the phones. Kept in clips.json next to the settings, readable only by the
// user; pictures lie in a folder beside it. What a password manager copies never gets here.
#pragma once

#include "keptlist.h"
#include "settings.h"

#include <QHash>
#include <QObject>
#include <QTimer>
#include <QVariantList>

#include <functional>

namespace symbolon {

class Clips : public QObject {
    Q_OBJECT
    // Maps with id, kind (text, link, color or image), text, picture, from, time and pinned; the newest first
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)
    Q_PROPERTY(QVariantMap latest READ latest NOTIFY changed)
    // For a while nothing is kept: until when, in words, or empty
    Q_PROPERTY(QString paused READ paused NOTIFY pausedChanged)

public:
    // `use` puts something on the clipboard: a text, or a picture with its type.
    Clips(Settings *settings, std::function<void(const QString &text, const QByteArray &image, const QString &type)> use, QObject *parent = nullptr);
    ~Clips() override;

    // `from` is the name of the phone, or empty for this PC.
    void add(const QString &text, const QByteArray &image, const QString &type, const QString &from);

    QVariantList list() const;
    QVariantMap latest() const;
    QString paused() const;
    // So many minutes, 0 = go on, -1 = until somebody says so
    Q_INVOKABLE void pause(int minutes);
    // The whole text, or the picture itself
    Q_INVOKABLE QString textOf(const QString &id) const;
    QByteArray imageOf(const QString &id, QString *type = nullptr) const;

    Q_INVOKABLE void copy(const QString &id);
    Q_INVOKABLE void pin(const QString &id, bool on);
    Q_INVOKABLE void remove(const QString &id);
    // Another text in its place. Returns the id that it has from now on.
    Q_INVOKABLE QString change(const QString &id, const QString &text);
    // Asks for a place and writes the text or the picture there.
    Q_INVOKABLE void saveAs(const QString &id);
    bool write(const QString &id, const QString &file) const;
    // Everything that is not pinned
    Q_INVOKABLE void clear();

signals:
    void changed();
    void pausedChanged();

private:
    struct Clip {
        QString id;
        QString text;
        QString image;  // name of the file
        QString type;
        QString from;
        qint64 time = 0;
        bool pinned = false;
        QString thumb;  // for the window
    };

    qint64 pausedUntil() const { return m_settings->value(QStringLiteral("clipPausedUntil")).toLongLong(); }
    bool resting() const;
    void waitForEnd();
    void renew() { m_list.forget(); emit changed(); }
    void load();
    void save();
    void shorten();
    void drop(const Clip &clip);
    QVariantMap describe(const Clip &clip) const;
    Clip *find(const QString &id);
    QString folder() const { return m_settings->folder() + QStringLiteral("/clips"); }

    Settings *const m_settings;
    const std::function<void(const QString &, const QByteArray &, const QString &)> m_use;
    QList<Clip> m_clips;  // newest first
    mutable KeptList m_list;
    QTimer m_soon;
    QTimer m_pauseEnds;
};

}  // namespace symbolon
