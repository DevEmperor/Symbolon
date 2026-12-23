// The paired phones, kept in ~/.config/symbolon/devices.json (readable only by the user).
#pragma once

#include "crypto.h"

#include <QString>

#include <vector>

namespace symbolon {

struct Device {
    Id id{};
    std::string name;
    Key key{};
    qint64 lastSeen = 0;  // seconds since 1970
    std::string address;  // where it was last
    std::string terminalKey;  // hex; empty: it may not open a terminal
};

struct Store {
    Id pcId{};
    std::vector<Device> devices;

    static QString defaultPath();
    // Creates a new identity for this PC if the file does not exist yet.
    static Store load(const QString &path);
    bool save(const QString &path) const;
};

}  // namespace symbolon
