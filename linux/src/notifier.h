// Notifications on the desktop, through the service that every desktop offers (org.freedesktop.Notifications).
#pragma once

#include <QHash>
#include <QImage>
#include <QObject>
#include <QPair>
#include <QStringList>

#include <functional>

namespace symbolon {

class Notifier : public QObject {
    Q_OBJECT
public:
    struct Note {
        QString id;          // the same id again replaces the notification
        QString app = QStringLiteral("Symbolon");
        QString title;
        QString body;
        QImage image;
        QString icon = QStringLiteral("net.devemperor.Symbolon");
        QList<QPair<QString, QString>> actions;  // key and label; "default" is a click on the notification itself
        QString replyHint;   // not empty: offers a field for an answer, where the desktop can do that
        bool urgent = false;
        bool transient = false;
        bool stays = false;
        std::function<void(const QString &action, const QString &text)> activated;  // "reply" brings the text
        std::function<void()> dismissed;  // closed by the user
    };

    explicit Notifier(QObject *parent = nullptr);

    void show(const Note &note);
    void close(const QString &id);
    bool canReply() const { return m_capabilities.contains(QStringLiteral("inline-reply")); }

private slots:
    void actionInvoked(uint number, const QString &action);
    void replied(uint number, const QString &text);
    void closed(uint number, uint reason);
    void activationToken(uint number, const QString &token);

private:
    struct Shown {
        Note note;
        uint number = 0;
        bool closeWhenShown = false;
    };
    QString idOf(uint number) const;

    QStringList m_capabilities;
    QHash<QString, Shown> m_shown;
};

}  // namespace symbolon
