// Calls that come in on the phone, the list of the ones there were, and new ones from here.
#pragma once

#include "phones.h"

#include <QJsonArray>
#include <QTimer>

namespace symbolon {

class Calls : public Feature {
    Q_OBJECT
    Q_PROPERTY(QString state READ state NOTIFY changed)  // empty, "ringing" or "talking"
    Q_PROPERTY(bool loud READ loud NOTIFY changed)       // the phone rings aloud, so there is something to silence
    Q_PROPERTY(QString who READ who NOTIFY changed)
    Q_PROPERTY(QString number READ number NOTIFY changed)
    Q_PROPERTY(QString photo READ photo NOTIFY changed)
    // Maps with id, number, name, kind ("in", "out", "missed", "declined", "blocked"), day, clock, length and count, the latest first.
    // Calls with the same person right after each other are one entry
    Q_PROPERTY(QVariantList log READ log NOTIFY logChanged)
    Q_PROPERTY(bool loaded READ loaded NOTIFY logChanged)
    Q_PROPERTY(bool more READ more NOTIFY logChanged)
    // Pictures of people by their number, as far as wantFace() has asked for them
    Q_PROPERTY(QVariantMap faces READ faces NOTIFY facesChanged)
    // What has become of a call that was begun here, for a moment
    Q_PROPERTY(QString news READ news NOTIFY newsChanged)

public:
    explicit Calls(Phone *phone);
    ~Calls() override;

    QString state() const { return m_state; }
    bool loud() const { return m_loud; }
    QString who() const { return m_who; }
    QString number() const { return m_number; }
    QString photo() const { return m_photo; }
    QVariantList log() const { return m_log; }
    bool loaded() const { return m_loaded; }
    bool more() const { return m_more; }
    QVariantMap faces() const { return m_faces; }
    QString news() const { return m_news; }
    // accept, decline (which also ends a call), silence, or decline-with-text
    Q_INVOKABLE void act(const QString &action, const QString &text = {});
    // The page is there: loads the list and keeps it fresh until watch(false).
    Q_INVOKABLE void watch(bool on);
    Q_INVOKABLE void loadOlder();
    Q_INVOKABLE void wantFace(const QString &number);
    // Without a SIM card, the phone takes the usual one.
    Q_INVOKABLE void dial(const QString &number, const QString &name = {}, int sim = -1);

    void connected() override;
    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void logChanged();
    void facesChanged();
    void newsChanged();

private:
    void callArrived(const Message &message);
    void arrange();
    void over();
    void say(const QString &news);
    QString note() const { return QStringLiteral("call-") + m_phone->hexId(); }

    QString m_state;
    bool m_loud = false;
    QString m_who;
    QString m_number;
    QString m_photo;
    bool m_watched = false;
    bool m_loaded = false;
    bool m_loadingOlder = false;
    bool m_more = false;
    QJsonArray m_entries;  // as they came
    QVariantList m_log;
    QVariantMap m_faces;
    QString m_dialled;
    QString m_news;
    QTimer m_newsTimer;
};

}  // namespace symbolon
