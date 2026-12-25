#!/usr/bin/env python3
"""Takes the pictures of the app for the README and the wiki, in an emulator that talks to a PC program with made-up data.

    tools/pictures/phone.py emulator-5554                     all of them, into docs/pictures
    tools/pictures/phone.py emulator-5554 home touchpad       only these; the app has to be paired already

Without names, the app is installed anew and paired first. Only for an emulator that may be changed: this gives the app every
permission, sets a PIN, and puts pictures into its gallery. Needs desktop/build/symbolon and the release APK.
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
OUT = os.environ.get("OUT", ROOT + "/docs/pictures")
STATE = os.path.join(tempfile.gettempdir(), "symbolon-pictures")
PORT = "48820"
APP = "net.devemperor.symbolon"
PIN = "2468"

if len(sys.argv) < 2 or not sys.argv[1].startswith("emulator-"):
    sys.exit(__doc__)
if os.environ.get("SYMBOLON_PICTURES") != "1":
    # a PC with another name
    os.environ |= {"SYMBOLON_PICTURES": "1", "SYMBOLON_TEST_BUS": "1", "SYMBOLON_TEST_PORT": PORT, "SYMBOLON_TEST_SCREEN": STATE + "/screen.png", "LANG": "en_GB.UTF-8", "LC_ALL": "en_GB.UTF-8", "SHELL": "/bin/bash"}
    os.execvp("unshare", ["unshare", "--map-current-user", "--uts", "--keep-caps", "dbus-run-session", "--", sys.executable, os.path.abspath(__file__), *sys.argv[1:]])

subprocess.run(["hostname", "Studio"], check=True)
sys.path[:0] = [ROOT + "/desktop/tests", HERE]
import channel
from channel import Pc, until
from desktop import Desktop, Player
from PIL import Image
from scenery import data, landscape

SERIAL = sys.argv[1]


# --- the emulator -------------------------------------------------------------------------------------------------

def adb(*arguments):
    return subprocess.run(["adb", "-s", SERIAL, *arguments], capture_output=True, timeout=120).stdout


def sh(command):
    return adb("shell", command).decode(errors="replace")


def nodes():
    """What stands on the screen, and where."""
    found = []
    for node in re.findall(r"<node [^>]*>", sh("uiautomator dump /sdcard/window.xml >/dev/null; cat /sdcard/window.xml")):
        value = lambda name: (re.search(rf' {name}="([^"]*)"', node) or ["", ""])[1].replace("&amp;", "&")
        x0, y0, x1, y1 = map(int, re.findall(r"-?\d+", value("bounds")))
        found.append({"names": (value("text"), value("content-desc")), "kind": value("class"), "at": ((x0 + x1) // 2, (y0 + y1) // 2)})
    return found


def find(name):
    return next((node for node in nodes() if name in node["names"]), None)


def tap(name, wait=0.6):
    node = until(lambda: find(name), 6)
    if not node:
        sys.exit(f"'{name}' is not there, only {[n for node in nodes() for n in node['names'] if n]}")
    sh("input tap %d %d" % node["at"])
    time.sleep(wait)


def show(what, wait=1.2):
    """A page of the app, as in "tab HOME" or "screen DECK"."""
    sh(f"am start -f 0x24000000 -n {APP}/.MainActivity --es {what}")
    time.sleep(wait)


def shot(name, wide=False):
    os.makedirs(OUT, exist_ok=True)
    path = f"{STATE}/shot.png"
    with open(path, "wb") as file:
        file.write(adb("exec-out", "screencap", "-p"))
    picture = Image.open(path).convert("RGB")
    width, height = picture.size
    picture = picture.resize((round(width * 0.67), round(height * 0.67)), Image.LANCZOS)
    picture.save(f"{OUT}/phone-{name}.webp", quality=86, method=6)
    print("phone-" + name, flush=True)


def turn(lying):
    sh(f"settings put system accelerometer_rotation 0; settings put system user_rotation {int(lying)}")
    time.sleep(1.5)


def prepare():
    apk = ROOT + "/android/app/build/outputs/apk/release/app-release.apk"
    adb("uninstall", APP)
    print(adb("install", apk).decode().strip())
    for name in ("CAMERA", "RECORD_AUDIO", "POST_NOTIFICATIONS", "READ_CONTACTS", "READ_SMS", "SEND_SMS", "READ_PHONE_STATE", "READ_CALL_LOG", "ANSWER_PHONE_CALLS", "CALL_PHONE"):
        sh(f"pm grant {APP} android.permission.{name}")
    for name in ("MANAGE_EXTERNAL_STORAGE", "SYSTEM_ALERT_WINDOW", "WRITE_SETTINGS", "REQUEST_INSTALL_PACKAGES"):
        sh(f"appops set {APP} {name} allow")
    sh(f"cmd notification allow_listener {APP}/.features.NotificationListener; cmd notification allow_dnd {APP}; dumpsys deviceidle whitelist +{APP}")
    sh(f"settings put secure enabled_accessibility_services {APP}/{APP}.features.PhoneControlService; settings put secure accessibility_enabled 1")
    sh("settings put global device_name 'Pixel 9'; cmd uimode night no; settings put system font_scale 1.0; svc power stayon true")
    # uiautomator waits until nothing moves
    sh("settings put global animator_duration_scale 0; settings put global transition_animation_scale 0; settings put global window_animation_scale 0")
    sh("cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural")
    sh(f"locksettings set-pin {PIN}")
    # a gallery
    sh("rm -rf /sdcard/DCIM/Camera; mkdir -p /sdcard/DCIM/Camera")
    os.makedirs(STATE + "/Camera", exist_ok=True)
    for i in range(24):
        landscape(f"gallery {i}", (1200, 900) if i % 4 else (900, 1200)).save(f"{STATE}/Camera/IMG_{2000 + i}.jpg", quality=88)
    adb("push", STATE + "/Camera/.", "/sdcard/DCIM/Camera/")
    sh("content call --uri content://media --method scan_volume --arg external_primary")


def dress():
    """The same status bar in every picture, and no explanations by Android."""
    sh("settings put global sysui_demo_allowed 1; settings put secure immersive_mode_confirmations confirmed")
    demo = "am broadcast -a com.android.systemui.demo -e command "
    sh("; ".join([demo + "enter", demo + "clock -e hhmm 1000", demo + "battery -e level 72 -e plugged false", demo + "network -e wifi show -e level 4 -e fully true", demo + "notifications -e visible false"]))


# --- the PC -------------------------------------------------------------------------------------------------------

def desk():
    """A desktop with the program on it, for the page that shows the screen of the PC."""
    path = f"{ROOT}/docs/pictures/pc-home.webp"
    wall = landscape("desk", (1600, 900))
    if os.path.exists(path):
        window = Image.open(path).convert("RGBA")
        window = window.resize((round(window.width * 760 / window.height), 760), Image.LANCZOS)
        wall.paste(window, ((1600 - window.width) // 2, 60), window)
    wall.save(os.environ["SYMBOLON_TEST_SCREEN"])


class Studio(Pc):
    def start(self):
        home = self.folder + "/home/robin"
        for name in ("Documents", "Music", "Pictures", "Videos", "Music sheets"):
            os.makedirs(f"{home}/{name}", exist_ok=True)
        os.makedirs(self.downloads, exist_ok=True)
        for name, size in (("Bridge.flac", 31_000_000), ("Packing list.txt", 1200), ("Timetable winter.pdf", 830_000)):
            with open(f"{home}/{name}", "wb") as file:
                file.truncate(size)
        for i in range(3):
            landscape(f"pc {i}", (800, 600)).save(f"{home}/Pictures/Hut {i + 1}.jpg")
        with open(home + "/.bashrc", "w") as file:
            file.write("PS1='\\[\\e[1;32m\\]robin@studio\\[\\e[0m\\]:\\[\\e[1;34m\\]\\w\\[\\e[0m\\]$ '\nalias ls='ls --color'\n")
        self.env["HOME"] = home
        super().start()


def fill(pc):
    def button(name, kind, value="", hue="", icon="", **more):
        pc.call("commands", "save", "", {"name": name, "kind": kind, "command": value, "hue": hue, "icon": icon, **more})

    button("Mute", "do", "mute", "rose", "muted")
    button("Lock", "do", "lock", "petrol", "lock")
    button("Notes for the talk", "open", "https://example.org/talk", "blue", "text")
    button("Copy photos", "command", "rsync -a ~/Pictures /mnt/copy", "moss", "photos")
    button("Thank you", "text", "Thank you, I will get back to you tomorrow.", "amber", "message")
    button("New document", "keys", "29+49 Ctrl+N", "blue", "file")
    button("Start the stream", "several", "", "violet", "record", steps=[{"kind": "do", "command": "mute", "wait": 500}])
    if pc.read("notes", "list"):
        return
    for text, hue in (("Songs for Sunday\nThe river\nMorning light", "blue"), ("Bread with walnuts\n500 g flour, 1 tsp salt, 350 ml water\nBake for 45 min at 220 °C", "amber"), ("Saturday\n- [x] Tent\n- [x] Map\n- [ ] Small stove\n- [ ] Something sweet", "moss")):
        pc.call("notes", "add", text, hue)


# --- the pictures -------------------------------------------------------------------------------------------------

def connect():
    sh(f"am start -n {APP}/.MainActivity")
    time.sleep(2.5)
    if find("Tap to pair"):
        print("A real PC of this network answers. Its name does not belong into a picture, so phone-start stays as it was.")
    else:
        shot("start")
    tap("Enter the address")
    field = next(node for node in nodes() if "EditText" in node["kind"])
    sh("input tap %d %d; input text 10.0.2.2:%s" % (*field["at"], PORT))
    tap("Connect", 1.5)
    shot("pairing")
    tap("Yes, same code", 3)
    shot("welcome")


def home():
    show("tab HOME", 2)
    shot("home")
    sh("cmd uimode night yes")
    time.sleep(1.5)
    shot("home-dark")
    sh("cmd uimode night no")
    time.sleep(1)


def touchpad():
    show("tab TOUCHPAD")
    shot("touchpad")


def air():
    show("tab AIR")
    shot("air")


def remote():
    show("tab REMOTE")
    shot("remote")


def keyboard():
    show("tab TOUCHPAD --ez keyboard true", 2)
    shot("keyboard")
    show("tab HOME")


def files():
    show("tab FILES", 1.8)
    shot("files")


def more():
    show("tab MORE")
    shot("more")


def deck():
    show("screen DECK")
    shot("deck")


def notes():
    show("screen NOTES")
    shot("notes")


def tablet():
    show("screen TABLET")
    shot("tablet")


def gamepad():
    turn(True)
    show("screen GAMEPAD", 2)
    shot("gamepad")
    turn(False)


def desk_clock():
    turn(True)
    show("screen DESK", 2)
    shot("desk")
    turn(False)


def recorder():
    show("screen RECORDER")
    shot("recorder")


def look():
    show("screen SET_LOOK")
    shot("look")


def notices():
    show("screen SET_NOTICES")
    shot("notices")


def rights():
    show("screen SET_RIGHTS")
    shot("rights")


def lock():
    show("screen SET_LOCK")
    shot("lock")


def widgets():
    show("screen SET_WIDGETS")
    shot("widgets")


ALL = [home, touchpad, air, remote, keyboard, files, more, deck, notes, tablet, gamepad, desk_clock, recorder, look, notices, rights, lock, widgets]


def pc_screen(desktop):
    turn(True)
    show("screen PC_SCREEN", 2)
    ask = until(lambda: desktop.notifications.find("Show this screen"), 3)
    if ask:
        desktop.notifications.press(ask, "always")
    time.sleep(2)
    shot("pc-screen")
    show("tab HOME")
    turn(False)


def terminal(pc, desktop):
    show("screen TERMINAL")
    if find("Ask the PC"):
        tap("Ask the PC", 0.3)
        ask = until(lambda: desktop.notifications.find("terminal") or desktop.notifications.find("Terminal"), 4)
        if ask:
            print("   the PC asks", ask.get("actions"))
            desktop.notifications.press(ask, os.environ.get("ANSWER", "allow"))
        time.sleep(1)
    if find("New terminal"):  # the one of the last time
        tap("New terminal", 1)
    sh(f"input text {PIN}; input keyevent 66")
    time.sleep(2)
    for command in ("ls", "ls%sPictures"):
        sh(f"input text '{command}'; input keyevent 66")
        time.sleep(0.7)
    shot("terminal")


def main():
    os.makedirs(STATE, exist_ok=True)
    wanted = sys.argv[2:]
    # stays the same PC until the app is installed anew
    channel.new_folder = lambda *_: STATE + "/pc"
    if not wanted:
        shutil.rmtree(STATE + "/pc", ignore_errors=True)
    os.makedirs(STATE + "/pc", exist_ok=True)
    desk()
    desktop = Desktop()
    landscape("song", (300, 300)).save(STATE + "/cover.jpg")
    Player("rhythmbox", "Rhythmbox", "Rivers and Bridges", ("The Weir Quartet",), art="file://" + STATE + "/cover.jpg")
    pc = Studio(ROOT + "/desktop/build/symbolon", settings={"theme": "clay", "appearance": "light", "settleAsked": True, "introduced": True})
    try:
        until(lambda: pc.command("status")[0] == 0, 8)
        fill(pc)
        dress()
        if not wanted:
            prepare()
            connect()
        elif not until(lambda: "connected," in pc.command("status")[1], 12):
            sys.exit("The phone does not come. Without names, it is paired anew")
        for each in ALL:
            if not wanted or each.__name__ in wanted:
                each()
        if not wanted or "pc_screen" in wanted:
            pc_screen(desktop)
        if not wanted or "terminal" in wanted:
            terminal(pc, desktop)
        if os.environ.get("STAY"):
            input("The phone is connected. Enter ends it ")
    finally:
        pc.stop()


if __name__ == "__main__":
    main()
