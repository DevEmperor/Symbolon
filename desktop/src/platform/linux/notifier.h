// Notifications on the desktop, through the service that every desktop offers (org.freedesktop.Notifications).
#pragma once

#include <QElapsedTimer>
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
        QString origin;      // the device it comes from, if it is not from this PC
        QString replyHint;   // not empty: offers a field for an answer, where the desktop can do that
        QString replyLabel;  // on the button that opens the field
        bool urgent = false;
        bool transient = false;
        bool stays = false;
        std::function<void(const QString &action, const QString &text)> activated;  // "reply" brings the text
        std::function<void()> dismissed;  // closed by the user
    };

    explicit Notifier(QObject *parent = nullptr);

    void show(const Note &note);
    // Changes a notification that is there already, without asking for attention.
    void update(const Note &note);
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
        bool waiting = false;  // for its number
        bool changed = false;  // in the meantime
        bool closeWhenShown = false;
        bool faded = false;    // has left the screen without the user having done anything
        QElapsedTimer since;   // the last time it asked for attention
    };
    void askWhatItCan();
    void send(const QString &id);
    void withdraw(uint number);
    QString idOf(uint number) const;

    QStringList m_capabilities;
    QHash<QString, Shown> m_shown;
};

}  // namespace symbolon
