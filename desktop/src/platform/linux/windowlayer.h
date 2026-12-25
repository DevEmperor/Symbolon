// Keeps a window in front of all others, and fetches the window of another program. Under X11 a window may ask for that itself. Under
// Wayland only the desktop decides, and KWin does it when a small script tells it to.
#pragma once

#include <QString>

class QObject;
class QWindow;

namespace symbolon::WindowLayer {

bool possible();
void keepAbove(QWindow *window, bool on);
// By its process or the name of its .desktop file. Only KWin does that
bool canBringForward();
void bringForward(uint process, const QString &program, QObject *parent);

}  // namespace symbolon::WindowLayer
