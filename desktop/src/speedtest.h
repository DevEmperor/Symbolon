// How good the way between phone and PC is. Either side may ask: it opens a connection of the kind "speed", and the other one
// answers. Takes about four seconds.
#pragma once

#include "channel.h"

namespace symbolon {

struct Speed {
    bool complete = false;
    double delay = 0;     // milliseconds there and back
    double sending = 0;   // megabits per second
    double receiving = 0;
};

Speed measureSpeed(SecureSocket &socket);
void answerSpeed(SecureSocket &socket);

}  // namespace symbolon
