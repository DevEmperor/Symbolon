// Apps of a phone in the application menu of this PC. An entry runs "symbolon --phone PHONE app ID", which opens the window.
#pragma once

#include "phones.h"

namespace symbolon {

class AppEntries {
public:
    explicit AppEntries(const Services &services) : m_services(services) {}

    bool has(const Phone *phone, const QString &app) const;
    // The icon is a data URL and may be empty. Returns what went wrong, or nothing.
    QString put(const Phone *phone, const QString &app, const QString &name, const QString &icon) const;
    void remove(const Phone *phone, const QString &app) const;
    // The program lies somewhere else now
    void moved() const;
    // Every entry of this phone, or of all
    void clear(const Phone *phone = nullptr) const;

private:
    QString folder() const;
    QString pictures() const;
    static QString nameOf(const Phone *phone, const QString &app);

    const Services &m_services;
};

}  // namespace symbolon
