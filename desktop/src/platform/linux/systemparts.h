// What only an administrator can add to the system. A package brings all of it. The AppImage asks for it when it is needed for the first time,
// and the system then asks for the password.
#pragma once

#include <QByteArray>
#include <QString>
#include <QStringList>

#include <functional>

namespace symbolon {

struct SystemParts {
    struct Call {
        QStringList arguments;  // for pkexec
        QByteArray input;
    };

    static bool canAsk();  // there is somebody who asks for the password
    // The window for the password was closed. Some desktops report that with the code for a command that does not exist.
    static bool declined(int code, const QString &said);

    // Lets whoever sits at this PC create the virtual mouse and keyboard.
    static bool mouseAllowed();
    static Call allowMouse();

    // The helper for the camera of all programs: where it is, or empty. The AppImage has one with it that can be put there.
    static QString cameraHelper();
    static bool cameraPossible();
    static Call camera(bool on);

    // Everything from above that did not come with a package.
    static bool anythingLeft();
    static Call remove();

    // "problem" is empty if all is well. Closing the window for the password is not a problem, but not done either.
    static void run(const Call &call, const std::function<void(bool done, const QString &problem)> &then);
};

}  // namespace symbolon
