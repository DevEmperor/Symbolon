// Calls that come in on the phone.
#pragma once

#include "phones.h"

namespace symbolon {

class Calls : public Feature {
    Q_OBJECT
    Q_PROPERTY(QString state READ state NOTIFY changed)  // empty, "ringing" or "talking"
    Q_PROPERTY(QString who READ who NOTIFY changed)
    Q_PROPERTY(QString number READ number NOTIFY changed)
    Q_PROPERTY(QString photo READ photo NOTIFY changed)

public:
    explicit Calls(Phone *phone);
    ~Calls() override;

    QString state() const { return m_state; }
    QString who() const { return m_who; }
    QString number() const { return m_number; }
    QString photo() const { return m_photo; }
    // accept, decline, silence, or decline-with-text
    Q_INVOKABLE void act(const QString &action, const QString &text = {});

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();

private:
    void over();
    QString note() const { return QStringLiteral("call-") + m_phone->hexId(); }

    QString m_state;
    QString m_who;
    QString m_number;
    QString m_photo;
};

}  // namespace symbolon
