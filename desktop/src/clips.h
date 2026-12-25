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

public:
    // `use` puts something on the clipboard: a text, or a picture with its type.
    Clips(Settings *settings, std::function<void(const QString &text, const QByteArray &image, const QString &type)> use, QObject *parent = nullptr);
    ~Clips() override;

    // `from` is the name of the phone, or empty for this PC.
    void add(const QString &text, const QByteArray &image, const QString &type, const QString &from);

    QVariantList list() const;
    QVariantMap latest() const;
    // The text or the picture itself
    QString textOf(const QString &id) const;
    QByteArray imageOf(const QString &id, QString *type = nullptr) const;

    Q_INVOKABLE void copy(const QString &id);
    Q_INVOKABLE void pin(const QString &id, bool on);
    Q_INVOKABLE void remove(const QString &id);
    // Everything that is not pinned
    Q_INVOKABLE void clear();

signals:
    void changed();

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
};

}  // namespace symbolon
