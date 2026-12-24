// Contacts, messages and the list of calls of the phone as files on this PC. The phone makes them, and they come like any
// other file it sends.
#pragma once

#include "phones.h"

#include <QTimer>

namespace symbolon {

class Copies : public Feature {
    Q_OBJECT
    // Which one is being made: "contacts", "messages", "calls", or nothing
    Q_PROPERTY(QString making READ making NOTIFY changed)
    // By the same words: when the last one was made, or why the last one was not
    Q_PROPERTY(QVariantMap state READ state NOTIFY changed)

public:
    explicit Copies(Phone *phone);

    QString making() const { return m_making; }
    QVariantMap state() const;
    Q_INVOKABLE void make(const QString &what);

    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();

private:
    void over(const QString &problem);

    QString m_making;
    QHash<QString, QString> m_problems;
    QTimer m_patience;
};

}  // namespace symbolon
