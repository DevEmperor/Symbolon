// Tells the phones close by over Bluetooth that somebody here has something to share. A phone with Quick Share only shows
// itself in the network after that, or while Quick Share is open on it.
#pragma once

#include <memory>

namespace symbolon {

class Beacon {
public:
    virtual ~Beacon() = default;
    // Does nothing if there is no Bluetooth, or if it is switched off.
    virtual void set(bool on) = 0;

    static std::unique_ptr<Beacon> make(bool dryRun);
};

}  // namespace symbolon
