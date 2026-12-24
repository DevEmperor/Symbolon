#!/usr/bin/env python3
"""Takes the pictures of the PC program for the README and the wiki, with a phone and people that do not exist.

    tools/pictures/pc.py                 all of them, into docs/pictures
    tools/pictures/pc.py home photos     only these
    PROGRAM=…AppImage APPIMAGE_EXTRACT_AND_RUN=1 tools/pictures/pc.py settle program     the ones that show how it is installed

Needs desktop/build/symbolon. Nothing appears on the screen, and the program runs in a network of its own.
"""

import json
import os
import shutil
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
OUT = os.environ.get("OUT", ROOT + "/docs/pictures")

if os.environ.get("SYMBOLON_PICTURES") != "1":
    # a PC with a name and an address of its own
    os.environ |= {"SYMBOLON_PICTURES": "1", "SYMBOLON_TEST_BUS": "1", "SYMBOLON_TEST_PORT": "47820", "QT_SCALE_FACTOR": "2", "LANG": "en_GB.UTF-8", "LC_ALL": "en_GB.UTF-8"}
    os.execvp("unshare", ["unshare", "--map-current-user", "--net", "--uts", "--keep-caps", "dbus-run-session", "--", sys.executable, os.path.abspath(__file__), *sys.argv[1:]])

for command in ("ip link set lo up", "ip route add 224.0.0.0/4 dev lo", "ip link add home type dummy", "ip address add 192.168.1.20/24 dev home", "ip link set home up", "hostname Studio"):
    subprocess.run(command.split(), check=True)

sys.path[:0] = [ROOT + "/desktop/tests", HERE]
import localsend
import quickshare
from channel import Connection, Pc, Phone, new_folder, pair, until
from desktop import Desktop, Player
from features import Film, Storage
from PIL import Image
from scenery import app_icon, data, landscape

NOW = int(time.time() * 1000)
MINUTE = 60_000
SIZE = (1080, 700)
TOP = "/storage/emulated/0"


class Gallery(Storage):
    """The storage of the phone, with photos out of nothing."""

    def answer(self, stream, q):
        if q["op"] == "thumb" or q["op"] == "read" and q["path"].endswith(".jpg"):
            size = q.get("size", 1600)
            wide = sum(map(ord, q["path"])) % 4 != 0
            picture = data(landscape(q["path"], (size, size * 3 // 4) if wide else (size * 3 // 4, size)))
            stream.send({"ok": True} if q["op"] == "thumb" else {"ok": True, "size": len(picture)}, picture if q["op"] == "thumb" else b"")
            if q["op"] == "read":
                stream.write(picture)
        else:
            super().answer(stream, q)

    def photos(self):
        import random
        dice = random.Random(7)
        at, found = NOW - 50 * MINUTE, []
        for i in range(140):
            at -= dice.choice([1, 2, 4, 15, 70, 1100, 1500]) * MINUTE
            video, album = i % 11 == 4, "Screenshots" if i % 9 == 7 else "Hiking" if i % 13 == 5 else "Camera"
            path = f"{TOP}/DCIM/{album}/IMG_{1000 + i}.{'mp4' if video else 'jpg'}"
            wide = sum(map(ord, path)) % 4 != 0
            found.append({"path": path, "name": os.path.basename(path), "time": at, "size": dice.randint(800_000, 6_000_000), "video": video,
                          "length": dice.randint(4000, 190_000) if video else 0, "width": 4000 if wide else 3000, "height": 3000 if wide else 4000})
        return found


class Filled(Pc):
    """With a clipboard that somebody has already used."""

    def start(self):
        if not os.path.exists(self.folder + "/clips.json"):
            os.makedirs(self.folder + "/clips")
            with open(self.folder + "/clips/" + "ab" * 12, "wb") as file:
                file.write(data(landscape("clip", (640, 420)), "PNG"))
            clips = [("The rehearsal moves to the small hall, please tell the others", "Pixel 9", 4, True), ("https://www.openstreetmap.org/#map=15/47.3769/8.5417", "", 9, False), ("", "", 20, False),
                     ("#8c3b2a", "", 31, False), ("482 913", "Pixel 9", 60, False), ("for file in *.flac; do\n    opusenc --bitrate 128 \"$file\"\ndone", "", 170, False), ("Flour, 3 eggs, a lemon, yeast", "Pixel 9", 400, False)]
            with open(self.folder + "/clips.json", "w") as file:
                json.dump([{"id": f"{i:024x}", "text": text, "image": "" if text else "ab" * 12, "type": "" if text else "image/png", "from": origin, "time": NOW - age * MINUTE, "pinned": pinned}
                           for i, (text, origin, age, pinned) in enumerate(clips)], file)
        # everything else stands in a home of its own
        home = self.folder + "/home/robin"
        for name in ("Documents", "Music", "Pictures"):
            os.makedirs(f"{home}/{name}", exist_ok=True)
        self.env["HOME"] = home
        usual = self.program
        if "PROGRAM" in os.environ:
            # where somebody would have downloaded it
            os.makedirs(home + "/Downloads", exist_ok=True)
            self.program = shutil.copy(os.environ["PROGRAM"], home + "/Downloads/")
        super().start()
        self.program = usual

    def stop(self):
        super().stop()
        # an AppImage that has unpacked itself leaves the program running
        subprocess.run(["pkill", "-f", self.folder + "/log"])


def yes(*names):
    return {name: "yes" for name in names}


class Stage:
    def __init__(self, theme="clay", appearance="light"):
        self.desktop = Desktop()
        Player("rhythmbox", "Rhythmbox", "Rivers and Bridges", ("The Weir Quartet",), art=self.cover("song"))
        self.pc = Filled(ROOT + "/desktop/build/symbolon", settings={"theme": theme, "appearance": appearance, "settleAsked": True})
        until(lambda: self.pc.command("status")[0] == 0, 8)

    def cover(self, seed):
        path = new_folder() + "/cover.jpg"
        landscape(seed, (300, 300)).save(path)
        return "file://" + path

    def connect(self):
        pc = self.pc
        self.phone = phone = Phone(pair())
        phone.wait("hello")
        self.folder = pc.folder + "/phone"
        for name in ("DCIM/Camera", "Documents", "Download", "Hiking maps", "Movies", "Music", "Pictures", "Recordings"):
            os.makedirs(f"{self.folder}/{name}")
        for name, size in (("Timetable winter.pdf", 830_000), ("Packing list.txt", 1200), ("Bridge.mp3", 4_100_000)):
            with open(f"{self.folder}/{name}", "wb") as file:
                file.write(b"x" * size)
        phone.streams.extend([Gallery(self.folder).serve] * 80)
        phone.say("hello", name="Pixel 9", model="Pixel 9", version="0")
        phone.say("can", **yes("notify", "background", "calls", "contacts", "sms", "notifications", "files", "overlay", "control", "apps", "casts", "windows"), helper="yes")
        phone.say("battery", level=72, charging=False)
        phone.say("signal", network="5G", bars=3)
        base = {"package": "x", "clearable": True}
        phone.say("notification", app_icon("#25a25a", "M"), key="1", app="Messenger", title="Miriam", text="We meet at half past six in front of the station. Can you bring the tent?", time=NOW - MINUTE, reply="Reply to Miriam", replyLabel="Reply", actions=[{"index": 1, "label": "Mark as read"}], **base)
        phone.say("notification", app_icon("#3b6fd6", "B"), key="2", app="Bank", title="Confirm your payment", text="Your code is 482 913. It is valid for five minutes.", time=NOW - 7 * MINUTE, actions=[], **base)
        phone.say("notification", app_icon("#c2452d", "C"), key="3", app="Calendar", title="Choir rehearsal", text="Tomorrow, 19:00 to 20:30", time=NOW - 66 * MINUTE, actions=[{"index": 0, "label": "Navigate"}, {"index": 1, "label": "Snooze"}], **base)
        phone.say("live", app_icon("#e0a030", "P"), key="parcel", app="Parcel", title="Your parcel is nearby", text="4 stops to go", progress=0.7)
        phone.say("phone-media", data(landscape("podcast", (300, 300))), app="Podcasts", title="How rivers find their way", artist="Science on foot", album="", length=2_400_000, position=900_000, playing=True, next=True, previous=True, seek=True, volume=50)
        phone.say("phone-screen", width=1080, height=2340)
        phone.say("phone-shape", data(landscape("tide", (270, 585))), width=1080, height=2340, corner=0.12)
        can = yes("torch", "ringer", "dnd", "rotate", "music", "brightness", "wifi", "bluetooth", "hotspot")
        phone.say("controls", state={"torch": False, "ringer": "vibrate", "dnd": False, "rotate": True, "music": 45, "brightness": 62, "wifi": True, "bluetooth": True, "hotspot": False}, can=can)

        def button(name, kind, value="", hue="", icon="", page="", **more):
            pc.call("commands", "save", "", {"name": name, "kind": kind, "command": value, "hue": hue, "icon": icon, "page": page, **more})

        button("Mute", "do", "mute", "rose", "muted")
        button("Lock", "do", "lock", "petrol", "lock")
        button("Notes for the talk", "open", "https://example.org/talk", "blue", "text")
        button("Copy photos", "command", "rsync -a ~/Pictures /mnt/copy", "moss", "photos")
        button("Thank you", "text", "Thank you, I will get back to you tomorrow.", "amber", "message")
        button("New document", "keys", "29+49 Ctrl+N", "blue", "file")
        button("Start the stream", "several", "", "violet", "record", steps=[{"kind": "do", "command": "mute", "wait": 500}, {"kind": "keys", "command": "68 F10", "wait": 0}])
        time.sleep(0.4)

    def shot(self, page, name=None, size=SIZE):
        path = f"/tmp/symbolon-picture-{os.getpid()}.png"
        code, text = self.pc.command("test-shot", page, path, *map(str, size))
        if code:
            sys.exit(f"{page}: {text}")
        if name:
            os.makedirs(OUT, exist_ok=True)
            Image.open(path).save(f"{OUT}/pc-{name}.webp", quality=88, method=6)
            print("pc-" + name, flush=True)
        os.unlink(path)

    def close(self):
        self.pc.stop()


# --- the pictures -------------------------------------------------------------------------------------------------

def pairing(stage):
    stage.shot("overview", "pairing")


def home(stage):
    for name, size in (("Timetable winter.pdf", 5),):
        stream = Connection(stage.phone.identity)
        stream.send({"kind": "files", "files": [{"name": name, "size": size, "time": NOW}]})
        stream.write(b"12345")
        stream.receive()
    stage.shot("overview")
    time.sleep(1.2)
    stage.shot("overview", "home", (1080, 860))


def control(stage):
    stage.shot("control", "phone")


def camera(stage):
    stage.shot("camera", "camera")


def notifications(stage):
    stage.shot("notifications", "notifications")


def messages(stage):
    pc, phone = stage.pc, stage.phone
    stage.shot("messages")
    names = [("Miriam", "Great, see you there", 0), ("Mum", "Call me when you have time", 1), ("Jonathan Field", "The scores are in the cupboard", 0), ("+44 20 7946 0958", "Your parcel arrives today between 14 and 16", 0),
             ("Paul, Ruth, Simon", "Paul: I bring the salad", 0), ("Dr. Hopkins", "Reminder: your appointment on Tuesday at 9:15", 0)]
    phone.say("sms-threads", threads=[{"id": i + 1, "time": NOW - i * 830 * MINUTE - MINUTE, "text": text, "unread": unread, "name": name, "to": [f"+44207946010{i}"]} for i, (name, text, unread) in enumerate(names)])
    time.sleep(0.1)
    pc.call("messages", "open", 1)
    talk = [("Are you coming along on Saturday?", 0, 0), ("Yes, but a little later. The train leaves at ten past.", 1, 0), ("No problem, we take the easy path first anyway.", 0, 0), ("", 0, 1), ("That is the view from the hut", 0, 0),
            ("It looks wonderful!", 1, 0), ("We meet at half past six in front of the station. Can you bring the tent?", 0, 0), ("Sure, and the small stove.", 1, 0), ("Great, see you there", 0, 0)]
    phone.say("sms-messages", thread=1, older=False, more=False, messages=[{"id": i, "text": text, "mine": bool(mine), "failed": False, "from": "", "time": NOW - (len(talk) - i) * 11 * MINUTE - (1440 * MINUTE if i < 2 else 0),
                                                                           "pictures": [77] if picture else [], "others": []} for i, (text, mine, picture) in enumerate(talk)])
    time.sleep(0.2)
    phone.say("sms-picture", data(landscape("hut", (640, 420))), part=77)
    time.sleep(0.3)
    stage.shot("messages", "messages")


def calls(stage):
    stage.pc.call("calls", "watch", True)
    log = [("Miriam", "in", 12, 254), ("Mum", "missed", 95, 0), ("Mum", "missed", 97, 0), ("Jonathan Field", "out", 300, 3900), ("+44 20 7946 0958", "in", 1500, 41), ("Ruth", "out", 1720, 610), ("Unknown number", "blocked", 2900, 0), ("Dr. Hopkins", "in", 3100, 122)]
    stage.shot("calls")
    stage.phone.say("call-log", older=False, more=False, calls=[{"id": 99 - i, "number": f"+4420794601{len(name):02}" if not name.startswith(("+", "U")) else name if name[0] == "+" else "", "name": "" if name.startswith(("+", "U")) else name, "kind": kind, "time": NOW - at * MINUTE, "seconds": seconds}
                                                              for i, (name, kind, at, seconds) in enumerate(log)])
    stage.phone.say("call", state="ringing", number="+442079460102", name="Jonathan Field")
    time.sleep(0.3)
    stage.shot("calls", "calls")
    stage.phone.say("call", state="idle")


def photos(stage):
    stage.shot("photos")
    time.sleep(2.5)
    stage.shot("photos", "photos")


def photo(stage):
    stage.shot("photos")
    time.sleep(1)
    stage.pc.call("photos", "setShown", stage.pc.read("photos", "photos")[3]["path"])
    time.sleep(1.5)
    stage.shot("photos", "photo")
    stage.pc.call("photos", "setShown", "")


def files(stage):
    stage.shot("files")
    time.sleep(0.4)
    stage.pc.call("files", "open", TOP)
    time.sleep(0.8)
    stage.shot("files", "files")


def sync(stage):
    pc = stage.pc
    home = pc.env["HOME"]
    os.makedirs(home + "/Documents/Notes", exist_ok=True)
    with open(home + "/Documents/Notes/Recipes.md", "w") as file:
        file.write("Bread")
    pc.call("sync", "save", {"local": home + "/Documents/Notes", "remote": TOP + "/Documents", "way": "both", "remove": True, "hidden": False, "leave": "", "every": 0})
    pc.call("sync", "save", {"local": home + "/Music", "remote": TOP + "/Music", "way": "phone", "remove": False, "hidden": False, "leave": "", "every": 0})
    time.sleep(1.5)
    stage.shot("files/sync", "sync")


def clipboard(stage):
    stage.shot("clipboard", "clipboard")


def notes(stage):
    for text, hue in (("Songs for Sunday\nThe river\nMorning light", "blue"), ("Ask Ruth about the projector", "violet"), ("Bread with walnuts\n500 g flour, 1 tsp salt, 350 ml water\nBake for 45 min at 220 °C", "amber"), ("Saturday\n- [x] Tent\n- [x] Map\n- [ ] Small stove\n- [ ] Something sweet", "moss")):
        stage.pc.call("notes", "add", text, hue)
    time.sleep(0.4)
    stage.shot("notes", "notes")


def deck(stage):
    stage.shot("commands", "deck")


def rules(stage):
    save = lambda when, act, **more: stage.pc.call("rules", "save", "", {"when": when, "act": act, **more})
    save("away", "lock", amount=3)
    save("call", "pause")
    save("battery", "message", amount=20, value="Charge the phone")
    save("locked", "ringer", value="normal")
    time.sleep(0.2)
    stage.shot("commands/rules", "rules")


def apps(stage):
    names = [("Calendar", "#d9534f"), ("Camera", "#5b8def"), ("Clock", "#3a3f4b"), ("Contacts", "#4aa3a2"), ("Files", "#e0a030"), ("Gallery", "#8e6cc7"), ("Hiking", "#7a5230"), ("Maps", "#3f9b5f"), ("Messenger", "#25a25a"), ("Music", "#d1457b"),
             ("Notes", "#c99a1c"), ("Phone", "#2f80c9"), ("Podcasts", "#6f4fc0"), ("Recipes", "#c96b2c"), ("Settings", "#6b7280"), ("Trains", "#a3303a"), ("Weather", "#3d93c4")]
    stage.shot("apps")
    stage.phone.say("apps", apps=[{"id": f"a/.{name}", "name": name, "own": True} for name, _ in names])
    time.sleep(0.2)
    for name, colour in names:
        stage.phone.say("app-icon", app_icon(colour, name[0]), id=f"a/.{name}")
    time.sleep(0.4)
    stage.shot("apps", "apps")


def share(stage):
    pc = stage.pc
    pc.call("quickshare", "setOn", True)
    pc.call("localsend", "setOn", True)
    # the sockets need a moment before anybody can hear them
    time.sleep(0.5)
    port = int(os.environ["SYMBOLON_TEST_PORT"])
    near = [quickshare.Device(port + 3, "Miriam's Galaxy"), quickshare.Device(port + 3, "Tablet in the kitchen", 2)]
    others = [localsend.Device(port + 2, "Ruth's iPhone"), localsend.Device(port + 2, "Office PC", "desktop")]
    others[0].about["deviceModel"], others[1].about["deviceModel"] = "iPhone", "Linux"
    pc.call("quickshare", "watch", True)
    for device in near:
        device.show()
    for device in others:
        device.announce()
    until(lambda: len(pc.read("localsend", "devices")) == 2 and len(pc.read("quickshare", "devices")) == 2)
    with open(pc.folder + "/Timetable winter.pdf", "wb") as file:
        file.write(b"x" * 60_000)
    stage.shot("share", "share")


def live(stage):
    """The living screen of the phone, for which phone.py has to have been there before."""
    for kind, name in (("home-dark", "mirror"), ("home", "phone-live")):
        path = f"{ROOT}/docs/pictures/phone-{kind}.webp"
        width, height = 720, 1600
        film = subprocess.run(["ffmpeg", "-v", "error", "-loop", "1", "-i", path, "-vf", f"scale={width}:{height},format=yuv420p", "-frames:v", "12", "-r", "30", "-c:v", "libx264", "-preset", "medium", "-tune", "zerolatency",
                               "-crf", "14", "-g", "999", "-x264-params", "aud=1:threads=1", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-f", "h264", "-"], capture_output=True, check=True).stdout
        films = []
        stage.phone.streams.insert(0, lambda stream: films.append(Film(stream)))
        stage.shot("control")
        stage.pc.call("mirror", "start")
        one = until(lambda: films and films[0])
        one.agree()
        one.format(width=width, height=height, screenWidth=1080, screenHeight=2400, sound=True)
        one.play([b"\0\0\0\1\x09" + part for part in film.split(b"\0\0\0\1\x09")[1:]])
        time.sleep(0.8)
        if name == "mirror":
            stage.pc.call("app", "openMirror")
            time.sleep(0.6)
            stage.shot("mirror", name, (400, 760))
            stage.pc.call("app", "closeMirror", True)
        else:
            stage.shot("control", name)
        stage.pc.call("mirror", "stop")
        time.sleep(0.5)


def look(stage):
    stage.shot("settings/look", "look")


def program(stage):
    stage.shot("settings/program", "program")


def settle(stage):
    """The question at the first start of the AppImage, only to be seen with it."""
    stage.pc.command("test-set", "settleAsked", "false")
    time.sleep(0.3)
    stage.shot("overview", "settle")


def panel(stage):
    stage.shot("panel", "panel", (0, 0))


def themes(stage):
    """The start page in the dark, and in three other themes."""
    stage.shot("overview")
    time.sleep(1)
    for theme, appearance, name in (("clay", "dark", "dark"), ("aegean", "dark", "aegean"), ("olive", "light", "olive"), ("murex", "dark", "murex")):
        stage.pc.command("test-set", "theme", theme)
        stage.pc.command("test-set", "appearance", appearance)
        time.sleep(0.6)
        stage.shot("overview", f"home-{name}", (1080, 860))
    stage.pc.command("test-set", "theme", "clay")
    stage.pc.command("test-set", "appearance", "light")


ALL = [home, control, camera, notifications, messages, calls, photos, photo, files, sync, clipboard, notes, deck, rules, apps, share, live, look, program, panel, themes, settle]


def main():
    wanted = sys.argv[1:] or [each.__name__ for each in [pairing, *ALL] if each is not settle]
    stage = Stage()
    try:
        if "pairing" in wanted:
            pairing(stage)
        stage.connect()
        for each in ALL:
            if each.__name__ in wanted:
                each(stage)
    finally:
        stage.close()


if __name__ == "__main__":
    main()
