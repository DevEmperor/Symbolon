// The paired phones, kept in ~/.config/symbolon/devices.json (readable only by the user).
#pragma once

#include "crypto.h"

#include <QJsonObject>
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
    bool mayWatch = false;    // sees the screen without a question
    bool mayLook = false;     // the same for the camera
    bool apart = false;       // somebody has disconnected it on this PC, and it stays so until they connect it again
    std::string calledHere;   // the name it has been given on this PC, or empty
    std::string far;          // who it is when it comes over the internet, or empty, see far.h
    bool farFollows = false;  // that was switched here, and the phone has not said anything about it since
};

struct Store {
    Id pcId{};
    std::vector<Device> devices;
    QJsonObject secrets;  // what others have given to this program and want to see again

    static QString defaultPath();
    // Creates a new identity for this PC if the file does not exist yet.
    static Store load(const QString &path);
    bool save(const QString &path) const;
};

// A file that only this user can read. It is there as a whole or not at all.
bool writePrivate(const QString &path, const QByteArray &data);

}  // namespace symbolon
