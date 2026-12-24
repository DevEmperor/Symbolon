// Commands of this PC that can be started from the phone. Only what is written down here can be run.
#pragma once

#include "phones.h"

#include <QHash>

class QProcess;

namespace symbolon {

class Commands : public QObject {
    Q_OBJECT
    // The ones that were started in the window, by id: maps with running, text and code
    Q_PROPERTY(QVariantMap here READ here NOTIFY hereChanged)
public:
    Commands(const Services &services, Phones *phones, QObject *parent = nullptr);
    ~Commands() override;

    // An empty id adds one.
    Q_INVOKABLE void save(const QString &id, const QString &name, const QString &command, bool ask, const QString &icon = {}, const QString &hue = {});
    Q_INVOKABLE void remove(const QString &id);
    Q_INVOKABLE void move(const QString &id, int by);
    // On this PC, by its own user; with toggle, starting it once more while it runs ends it.
    Q_INVOKABLE void start(const QString &id, bool toggle = true);
    QVariantMap here() const { return m_here; }

signals:
    void hereChanged();

private:
    void tell(Phone *phone);
    void tellAll();
    void run(Phone *phone, const QString &id);
    void stop(const QString &key);

    const Services &m_services;
    Phones *const m_phones;
    QHash<QString, QProcess *> m_running;  // by phone and command
    QVariantMap m_here;
};

}  // namespace symbolon
