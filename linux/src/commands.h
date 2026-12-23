// Commands of this PC that can be started from the phone. Only what is written down here can be run.
#pragma once

#include "phones.h"

#include <QHash>

class QProcess;

namespace symbolon {

class Commands : public QObject {
    Q_OBJECT
public:
    Commands(const Services &services, Phones *phones, QObject *parent = nullptr);
    ~Commands() override;

    // An empty id adds one.
    Q_INVOKABLE void save(const QString &id, const QString &name, const QString &command, bool ask);
    Q_INVOKABLE void remove(const QString &id);
    Q_INVOKABLE void move(const QString &id, int by);

private:
    void tell(Phone *phone);
    void tellAll();
    void run(Phone *phone, const QString &id);
    void stop(const QString &key);

    const Services &m_services;
    Phones *const m_phones;
    QHash<QString, QProcess *> m_running;  // by phone and command
};

}  // namespace symbolon
