// Text messages (SMS). The phone is asked for what the window shows; nothing is stored here.
#pragma once

#include "phones.h"

#include <QVariantMap>

namespace symbolon {

class Messages : public Feature {
    Q_OBJECT
    // Maps with id, name, text, time, unread and to; the latest conversation first
    Q_PROPERTY(QVariantList threads READ threads NOTIFY threadsChanged)
    Q_PROPERTY(bool loaded READ loaded NOTIFY threadsChanged)
    // The conversation that is open: 0 = none, -1 = a new one that the phone does not know yet
    Q_PROPERTY(double thread READ thread NOTIFY threadChanged)
    Q_PROPERTY(QString name READ name NOTIFY threadChanged)
    // Maps with id, text, mine, failed, from, time, day, pictures and others; the newest first
    Q_PROPERTY(QVariantList messages READ messages NOTIFY messagesChanged)
    Q_PROPERTY(bool more READ more NOTIFY messagesChanged)
    Q_PROPERTY(QVariantMap pictures READ pictures NOTIFY picturesChanged)
    Q_PROPERTY(QVariantList contacts READ contacts NOTIFY contactsChanged)
    Q_PROPERTY(bool sending READ sending NOTIFY sendingChanged)
    Q_PROPERTY(QString error READ error NOTIFY sendingChanged)
    // What has been typed for the open conversation. Each keeps its own until it is sent
    Q_PROPERTY(QString draft READ draft WRITE setDraft NOTIFY draftChanged)
    // The SIM card that writes in the open conversation: the one that has done so before, unless somebody has chosen another
    Q_PROPERTY(int sim READ sim WRITE setSim NOTIFY simChanged)

public:
    explicit Messages(Phone *phone);

    QVariantList threads() const { return m_threads; }
    bool loaded() const { return m_loaded; }
    double thread() const { return static_cast<double>(m_thread); }
    QString name() const { return m_name; }
    QVariantList messages() const { return m_messages; }
    bool more() const { return m_more; }
    QVariantMap pictures() const { return m_pictures; }
    QVariantList contacts() const { return m_contacts; }
    bool sending() const { return m_sending; }
    QString error() const { return m_error; }
    QString draft() const { return m_drafts.value(m_to.join(u';')); }
    Q_INVOKABLE void setDraft(const QString &text);
    int sim() const;
    Q_INVOKABLE void setSim(int sim);

    // The page is there: loads the conversations and keeps them fresh until watch(false).
    Q_INVOKABLE void watch(bool on);
    Q_INVOKABLE void open(double thread);
    Q_INVOKABLE void close();
    // Opens the conversation with a number, or begins one.
    Q_INVOKABLE void write(const QString &number, const QString &name);
    Q_INVOKABLE void loadOlder();
    Q_INVOKABLE void wantPicture(double part);
    Q_INVOKABLE void searchContacts(const QString &text);
    Q_INVOKABLE void sendText(const QString &text);

    void connected() override;
    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void threadsChanged();
    void threadChanged();
    void messagesChanged();
    void picturesChanged();
    void contactsChanged();
    void sendingChanged();
    void draftChanged();
    void simChanged();

private:
    void show(qint64 thread, const QString &name, const QStringList &to);
    void messagesArrived(const Message &message);
    // It did not go out: the text comes back into the field, before what has been typed since then.
    void giveBack();
    // The conversation a number belongs to, or nothing.
    QVariantMap threadWith(const QString &number) const;

    bool m_watched = false;
    bool m_loaded = false;
    QVariantList m_threads;
    qint64 m_thread = 0;
    QString m_name;
    QStringList m_to;
    QVariantList m_messages;
    bool m_more = false;
    bool m_loadingOlder = false;
    QVariantMap m_pictures;       // by the number of the part, as text
    QVariantList m_contacts;
    bool m_sending = false;
    QString m_sentTo;             // as in m_drafts
    QString m_sentText;
    QHash<QString, QString> m_drafts;  // by the numbers
    QHash<QString, int> m_sims;        // the same, as far as somebody has chosen
    QString m_error;
};

}  // namespace symbolon
