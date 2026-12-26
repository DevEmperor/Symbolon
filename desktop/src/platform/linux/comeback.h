// A program in the background that crashes is missed only when the phone does not find it. So it starts again by itself, in the tray. The system
// still gets its report about the crash.
#pragma once

namespace symbolon::Comeback {

// From here on, a crash starts the program again, but only if it has run for a while. Otherwise the same crash could go on for ever.
void begin();

// The program is about to end. If something goes wrong on the last steps, nobody has to come back for that. Signals may call this.
void over();

}  // namespace symbolon::Comeback
