#!/usr/bin/env python3
"""Moves the real pointer 40 pixels to the right and back, and asks KWin where it was.

Shows whether KWin takes the virtual mouse, and whether one pixel of the phone is one pixel on the screen.

    ./tests/real_pointer.py build/symbolon
"""

import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from PySide6.QtCore import QCoreApplication, QObject, Slot
from PySide6.QtDBus import QDBusConnection, QDBusMessage

import phone as phone_module
from phone import Phone

SCRIPT = """
function report() {
    callDBus("net.devemperor.SymbolonTest", "/Cursor", "net.devemperor.SymbolonTest", "report",
             workspace.cursorPos.x + "," + workspace.cursorPos.y);
}
workspace.cursorPosChanged.connect(report);
report();
"""


class Cursor(QObject):
    position = None

    @Slot(str)
    def report(self, text):
        self.position = tuple(float(v) for v in text.split(","))


def main():
    application = QCoreApplication(sys.argv)
    bus = QDBusConnection.sessionBus()
    cursor = Cursor()
    bus.registerService("net.devemperor.SymbolonTest")
    bus.registerObject("/Cursor", "net.devemperor.SymbolonTest", cursor, QDBusConnection.RegisterOption.ExportAllSlots)

    def kwin(path, interface, method, *arguments):
        message = QDBusMessage.createMethodCall("org.kde.KWin", path, interface, method)
        message.setArguments(list(arguments))
        return bus.call(message).arguments()

    folder = Path(tempfile.mkdtemp(prefix="symbolon-"))
    (folder / "probe.js").write_text(SCRIPT)
    number = kwin("/Scripting", "org.kde.kwin.Scripting", "loadScript", str(folder / "probe.js"), "symbolon-test")[0]
    kwin(f"/Scripting/Script{number}", "org.kde.kwin.Script", "run")

    def wait(seconds):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            application.processEvents()
            time.sleep(0.002)

    phone_module.PORT = 47998
    phone = Phone()
    phone.key = os.urandom(32)
    (folder / "devices.json").write_text(json.dumps({
        "pcId": os.urandom(16).hex(),
        "devices": [{"id": phone.id.hex(), "name": "Test", "key": phone.key.hex()}],
    }))
    pc = subprocess.Popen([sys.argv[1], "--port", "47998", "--store", str(folder / "devices.json"), "--background"])
    try:
        wait(1)
        phone.connect()
        for _ in range(12):  # KWin notices the new mouse
            phone.send()
            wait(0.1)
        start = cursor.position
        for direction in (1, -1):
            for _ in range(80):
                phone.total[0] += 0.5 * direction
                phone.send()
                wait(0.006)
            wait(0.15)
            print("pointer:", cursor.position, " moved:", cursor.position[0] - start[0], cursor.position[1] - start[1])
        import subprocess as sp
        names = sp.run("for i in $(busctl --user tree org.kde.KWin --list | grep InputDevice/event); do "
                       "n=$(busctl --user get-property org.kde.KWin $i org.kde.KWin.InputDevice name); "
                       "case \"$n\" in *Symbolon*) echo \"$n flat=$(busctl --user get-property org.kde.KWin $i org.kde.KWin.InputDevice pointerAccelerationProfileFlat) "
                       "speed=$(busctl --user get-property org.kde.KWin $i org.kde.KWin.InputDevice pointerAcceleration)\";; esac; done", shell=True, capture_output=True, text=True)
        print(names.stdout)
        phone.send(2)
        print(sp.run(["ps", "-o", "rss=,pcpu=", "-p", str(pc.pid)], capture_output=True, text=True).stdout.strip(), "(KB memory, % CPU)")
    finally:
        kwin("/Scripting", "org.kde.kwin.Scripting", "unloadScript", "symbolon-test")
        pc.terminate()
        pc.wait(5)


if __name__ == "__main__":
    main()
