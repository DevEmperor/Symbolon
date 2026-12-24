// What this PC plays, for a phone that wants to hear it. Every system has its own way to get at it.
#pragma once

#include "wire.h"

#include <functional>
#include <memory>

namespace symbolon {

class SoundTap {
public:
    // 48 kHz, 16 bit, two channels, little-endian, ten milliseconds at a time. In a thread of its own that may wait.
    // Silence does not come at all.
    using Out = std::function<void(View samples)>;

    // Null if there is no sound here. In a dry run, it is a tone.
    static std::unique_ptr<SoundTap> open(bool dryRun, Out out);
    virtual ~SoundTap() = default;
};

}  // namespace symbolon
