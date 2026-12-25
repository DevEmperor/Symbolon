// The settings, the deck and the rules in a file that the user keeps, and back from there. The keys of the paired phones are not in it.
#pragma once

#include "phones.h"

namespace symbolon {

class Commands;

class SettingsCopy : public QObject {
    Q_OBJECT
    // What has become of it, or empty
    Q_PROPERTY(QString news READ news NOTIFY changed)
    Q_PROPERTY(bool failed READ failed NOTIFY changed)

public:
    SettingsCopy(const Services &services, Commands *commands, QObject *parent = nullptr);

    QString news() const { return m_news; }
    bool failed() const { return m_failed; }

    // Both ask for the file
    Q_INVOKABLE void save();
    Q_INVOKABLE void load();
    Q_INVOKABLE bool saveTo(const QString &path);
    Q_INVOKABLE bool loadFrom(const QString &path);

signals:
    void changed();

private:
    bool say(bool fine, const QString &news);

    const Services &m_services;
    Commands *const m_commands;
    QString m_news;
    bool m_failed = false;
};

}  // namespace symbolon
