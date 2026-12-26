#!/usr/bin/env python3
"""Everything the phone and the PC do for each other, against the real program. Each group runs on its own.

    ./tests/features.py build/symbolon saving
    ./tests/run.sh          runs all groups side by side
"""

import base64
import contextlib
import datetime
import filecmp
import functools
import fcntl
import glob
import hashlib
import http.client
import json
import os
import re
import shutil
import signal
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import xml.etree.ElementTree

GROUPS = ["saving", "notifications", "calls", "messages", "phone_media", "players", "phone_files", "file_manager", "pc_files", "commands", "power", "pen", "pc_notifications", "volume", "switches", "dolphin", "dolphin_alone", "terminal", "mirror", "pc_screen", "camera", "virtual_camera",
          "call_log", "apps", "history", "pages", "photos", "photo_backup", "folder_sync", "asked_pictures", "waiting", "web_share", "notes", "rules", "terminal_commands", "connection_check", "pad", "deck", "copies", "local_send", "helper", "app_windows", "quick_share", "updates", "apart", "timer", "clipboard", "app_menu", "command_line", "deck_pictures", "settings_copy", "far", "comeback"]
IN_VM = ["device_camera", "device_pad", "device_webcam"]  # these need tests/vm.sh
KDE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "build/kde")
if __name__ == "__main__":
    os.environ.setdefault("SYMBOLON_TEST_PORT", str(27900 + 4 * (GROUPS + IN_VM).index(sys.argv[2])))

import channel
import phone as pointer
from channel import Connection, Pc, Phone, pair
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from desktop import Bluez, Desktop, Player, ScreenSaver, until
from gi.repository import Gio, GLib
from phone import expect

# the smallest picture there is
PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")


def upload(phone, files, asked=False, again=False):
    stream = Connection(phone.identity)
    stream.send({"kind": "files", "asked": asked, "again": again, "files": [{"name": n, "size": len(d), "time": 1_700_000_000_000} for n, d in files]})
    for _, data in files:
        if data:
            stream.write(data)
    return stream.receive()[0]


def labels(note):
    """The buttons as {key: label}."""
    return dict(zip(note["actions"][::2], note["actions"][1::2]))


def saving(pc, phone, desktop):
    notes = desktop.notifications
    target = os.path.join(pc.folder, "Pictures")
    os.makedirs(target)

    upload(phone, [("photo.png", PNG)])
    note = until(lambda: notes.find("photo.png"))
    expect(note and "From" in note["body"] and "Downloads" in note["body"], "the notification says what has come and where it lies")
    expect(note and labels(note).get("save") == "Save to…" and "recent" not in labels(note), "it offers another place")
    expect(note and "image-data" in note["hints"], "and shows the picture")
    pc.command("test-save", target)
    expect(until(lambda: os.path.exists(os.path.join(target, "photo.png"))) and not os.path.exists(os.path.join(pc.downloads, "photo.png")), "the file moves there")
    expect(int(os.path.getmtime(os.path.join(target, "photo.png"))) == 1_700_000_000, "with its date")
    expect(until(lambda: "Saved in Pictures" in (notes.find("photo.png") or {}).get("body", "")), "the notification says so")

    upload(phone, [("photo.png", b"second")])
    note = until(lambda: next((n for n in notes.shown.values() if n["title"] == "photo.png" and "recent" in labels(n)), None))
    expect(note and labels(note)["recent"] == "Save to Pictures", "the next file offers the same folder")
    notes.press(note, "recent")
    expect(until(lambda: os.path.exists(os.path.join(target, "photo (2).png"))), "one press, and nothing is overwritten")

    upload(phone, [("trip/a.txt", b"A"), ("trip/b/c.txt", b"C"), ("alone.txt", b"D")])
    expect(until(lambda: notes.find("3 files received")), "several files are one notification")
    pc.command("test-save", target)
    expect(until(lambda: os.path.exists(os.path.join(target, "trip", "b", "c.txt")) and os.path.exists(os.path.join(target, "alone.txt"))), "folders move as a whole")
    expect(not os.listdir(pc.downloads), "nothing stays behind")

    upload(phone, [("note.txt", b"text")])
    until(lambda: notes.find("note.txt"))
    pc.command("test-save", os.path.join(target, "shopping.txt"))
    expect(until(lambda: os.path.exists(os.path.join(target, "shopping.txt"))), "a single file can get a new name")
    upload(phone, [("list.txt", b"another")])
    until(lambda: notes.find("list.txt"))
    pc.command("test-save", os.path.join(target, "shopping.txt"))
    expect(until(lambda: os.path.exists(os.path.join(target, "shopping (2).txt"))) and open(os.path.join(target, "shopping.txt")).read() == "text",
           "a name that is taken does not replace what is there")
    os.makedirs(os.path.join(pc.folder, "empty"))
    pc.command("send", os.path.join(pc.folder, "empty"))
    expect(until(lambda: notes.find("Nothing was sent")), "sending an empty folder says that there is nothing in it")
    # to another disk, which the memory of the PC is
    memory = tempfile.mkdtemp(prefix="symbolon-", dir="/dev/shm")
    try:
        upload(phone, [("album/one.txt", b"1"), ("album/more/two.txt", b"2")])
        until(lambda: notes.find("2 files received"))
        pc.command("test-save", memory)
        expect(until(lambda: os.path.exists(os.path.join(memory, "album/more/two.txt"))) and until(lambda: not os.path.exists(os.path.join(pc.downloads, "album"))),
               "a folder also moves to another disk")
    finally:
        shutil.rmtree(memory)

    upload(phone, [("stuck.txt", b"text")])
    until(lambda: notes.find("stuck.txt"))
    pc.command("test-save", "/proc/nowhere")
    expect(until(lambda: notes.find("could not be saved there")) and os.path.exists(os.path.join(pc.downloads, "stuck.txt")), "a folder that cannot be written leaves the file alone")


def notifications(pc, phone, desktop):
    notes = desktop.notifications
    base = {"package": "org.chat", "app": "Chat", "time": int(time.time() * 1000), "clearable": True}
    phone.say("notification", PNG, key="1", title="Anna", text="Are you there? <b>", reply="Reply to Anna", actions=[{"index": 0, "label": "Mark as read"}], **base)
    note = until(lambda: notes.find("Anna"))
    expect(note and note["app"] == "Chat" and "&lt;b&gt;" in note["body"], "a notification of the phone, with its app")
    expect(note and labels(note).get("a0") == "Mark as read" and "inline-reply" in labels(note), "with its buttons")
    expect(note and note["hints"].get("x-kde-origin-name") == "Test phone","and the name of the phone")
    before = note["number"]
    phone.say("notification", PNG, key="1", title="Anna", text="You: soon", reply="Reply to Anna", silent=True, **base)
    expect(until(lambda: notes.find("Anna")["body"] == "You: soon") and notes.find("Anna")["number"] == before, "a silent change does not ask for attention")
    time.sleep(4.2)  # Plasma would only change the old one in its list
    phone.say("notification", PNG, key="1", title="Anna", text="Hello?", reply="Reply to Anna", replyLabel="Antworten", actions=[{"index": 0, "label": "Mark as read"}], **base)
    note = until(lambda: notes.find("Anna")["body"] == "Hello?" and notes.find("Anna"))
    expect(note and note["number"] != before and len([n for n in notes.shown.values() if n["title"] == "Anna"]) == 1, "the next message pops up again")
    expect(note and labels(note).get("inline-reply") == "Antworten", "the button for an answer is called what it is called on the phone")
    notes.press(note, "a0")
    expect(phone.wait("notification-action", key="1", index=0)[0], "a button is pressed on the phone")
    notes.reply(note, "On my way")
    expect(phone.wait("notification-reply", key="1", text="On my way")[0], "an answer goes to the phone")
    notes.dismiss(note)
    expect(phone.wait("notification-dismiss", key="1")[0], "closing it here closes it there")
    expect(until(lambda: pc.read("notifications", "list") == []), "and it leaves the list")
    phone.say("notification", key="sys", title="System", text="Update", launch=False, **dict(base, package="android"))
    expect(until(lambda: pc.read("notifications", "list")) and pc.read("notifications", "list")[0]["package"] == "", "what comes from Android itself has no app to open")
    phone.say("notification-gone", key="sys")
    until(lambda: pc.read("notifications", "list") == [])

    phone.say("notification", key="2", title="Bank", text="Your code is 482 913.", **base)
    note = until(lambda: notes.find("Bank"))
    expect(note and labels(note).get("code") == "Copy 482913", "a code can be copied")
    notes.press(note, "code")
    expect(pc.noted("copy text/plain 482913"), "and is on the clipboard")

    phone.say("notification", key="3", title="Old", text="was there before", known=True, **base)
    phone.say("notification", key="4", title="Quiet", text="no sound", silent=True, **base)
    entries = until(lambda: len(pc.read("notifications", "list") or []) == 3 and pc.read("notifications", "list"))
    expect(entries and not notes.find("Old") and not notes.find("Quiet"), "old and silent ones are only in the list")
    phone.say("notification-gone", key="2")
    expect(until(lambda: not notes.find("Bank")), "what is read on the phone disappears here")
    phone.say("notifications", keys=["4"])
    expect(until(lambda: [e["key"] for e in pc.read("notifications", "list")] == ["4"]), "the list is put right after a new connection")

    # an app that is switched off here; the settings only take texts from the command line
    pc.command("test-set", "showNotifications", "false")
    phone.say("notification", key="5", title="Hidden", text="x", **base)
    until(lambda: len(pc.read("notifications", "list")) == 2)
    expect(not notes.find("Hidden"), "nothing pops up when it is switched off")


def calls(pc, phone, desktop):
    notes = desktop.notifications
    music = Player("music", "Music")
    quiet = Player("other", "Other", playing=False)
    phone.wait("players")
    until(lambda: phone.wait("players", 0.3)[0], 2)
    phone.say("call", PNG, state="ringing", number="+49301234567", name="Anna")
    note = until(lambda: notes.find("Anna"))
    expect(note and "Incoming call" in note["body"] and "+49301234567" in note["body"] and note["hints"]["urgency"] == 2, "a call shows who it is")
    expect(note and {"accept", "decline", "silence", "inline-reply"} <= labels(note).keys(), "with everything that can be done")
    expect(until(lambda: music.calls == ["Pause"]) and quiet.calls == [], "the music pauses")
    notes.press(note, "accept")
    expect(phone.wait("call-action", action="accept")[0], "accepting goes to the phone")
    phone.say("call", state="talking", number="+49301234567", name="Anna")
    expect(until(lambda: not notes.find("Anna")) and pc.read("calls", "state") == "talking", "the notification goes when the call begins")
    phone.say("call", state="over", number="+49301234567", name="Anna")
    expect(until(lambda: music.calls == ["Pause", "Play"]) and quiet.calls == [], "afterwards the same music goes on")

    phone.say("call", state="ringing", number="0301234567", name="", quiet=True)
    note = until(lambda: notes.find("0301234567"))
    expect("silence" not in labels(note) and pc.read("calls", "loud") is False, "a phone that only vibrates cannot be silenced")
    phone.say("call", state="over", number="0301234567", name="")
    until(lambda: not notes.find("0301234567"))
    phone.say("call", state="ringing", number="0301234567", name="")
    note = until(lambda: notes.find("0301234567"))
    expect(pc.read("calls", "loud") and pc.call("calls", "act", "silence") and phone.wait("call-action", action="silence")[0], "one that rings can")
    expect(pc.read("calls", "loud") is False and pc.read("calls", "state") == "ringing", "once, and the call goes on")
    notes.reply(note, "I call you back")
    expect(phone.wait("call-action", action="decline-with-text", text="I call you back")[0], "declining with a message")
    phone.say("call", state="missed", number="0301234567", name="")
    missed = until(lambda: notes.find("Missed call from 0301234567"))
    expect(missed and labels(missed).get("call") == "Call back", "a missed call stays visible")
    notes.press(missed, "call")
    expect(phone.wait("dial", number="0301234567")[0], "calling back")
    phone.say("dialled", how="calling")
    expect(until(lambda: pc.read("calls", "news") == "The phone calls 0301234567"), "and what has become of it")
    phone.say("call", state="ringing", number="", name="")
    expect(until(lambda: notes.find("Unknown number")), "a hidden number")
    phone.socket.shutdown(socket.SHUT_RDWR)
    expect(until(lambda: not notes.find("Unknown number")) and until(lambda: music.calls[-1:] == ["Play"]), "a lost connection ends it here, too")


def local_send(pc, phone, desktop):
    from localsend import Device
    port = channel.PORT + 2
    notes = desktop.notifications
    devices = lambda: {d["name"]: d for d in pc.read("localsend", "devices")}
    visits = lambda: pc.read("localsend", "visits")
    asking = lambda: pc.read("localsend", "asking")

    def closed():
        try:
            socket.create_connection(("127.0.0.1", port), 1).close()
            return False
        except OSError:
            return True

    miriam = Device(port)
    expect(closed() and not pc.read("localsend", "on"), "at first nobody can find this PC")
    miriam.announce()
    time.sleep(0.3)
    expect(miriam.heard == [] and miriam.registered == [], "and it does not answer")

    # --- finding each other
    pc.call("localsend", "setOn", True)
    expect(pc.read("localsend", "on") and until(lambda: miriam.heard), "switched on, it says that it is there")
    said = miriam.heard[-1]
    status, info, theirs = miriam.ask(port, "info", verb="GET")
    expect(status == 200 and said["fingerprint"] == theirs == info["fingerprint"], "its fingerprint is the one of its certificate")
    expect(said["port"] == port and said["protocol"] == "https" and said["announce"] is True and said["deviceType"] == "desktop" and said["alias"], f"and it says how to reach it: {said}")
    status, body, _ = miriam.ask(port, "register", miriam.info())
    expect(status == 200 and body["alias"] == said["alias"] and until(lambda: "Miriam" in devices()), "a device that introduces itself appears")
    expect(devices()["Miriam"] == {"key": miriam.fingerprint.lower(), "name": "Miriam", "detail": "Pixel", "icon": "phone", "small": True, "usable": True}, f"with what it says about itself: {devices()['Miriam']}")
    miriam.registered.clear()
    miriam.announce()
    expect(until(lambda: miriam.registered) and miriam.registered[-1]["fingerprint"] == theirs, "whoever asks who is there gets an answer straight away")
    ben = Device(port, "Ben\n<b>" + "x" * 100, "desktop")
    ben.announce(False)
    expect(until(lambda: any(n.startswith("Ben <b>xxx") and len(n) == 60 for n in devices())), "an answer to everybody counts as well, and a long name is cut")
    open_one = Device(port, "Open", encrypted=False)
    open_one.announce()
    expect(until(lambda: "Open" in devices()) and not devices()["Open"]["usable"], "one without encryption is shown, but nothing can be sent to it")
    for rubbish in (b"", b"x", b"[]", b"{}", b'{"alias": 3}', json.dumps({**miriam.info(), "fingerprint": "", "alias": "Bad"}).encode(), json.dumps({**miriam.info(), "fingerprint": "abc", "port": 70000, "alias": "Bad"}).encode(), b"\xff" * 15000):
        miriam.shout(rubbish)
    miriam.ask(port, "register", {"alias": "Bad"}), miriam.ask(port, "register", b"rubbish", raw=True)
    expect(miriam.ask(port, "nothing", {})[0] == 404 and miriam.ask(port, "../../x", verb="GET")[0] == 404 and "Bad" not in devices(), "rubbish does no harm")
    line = socket.create_connection(("127.0.0.1", port), 5)
    line.sendall(b"GET / HTTP/1.1\r\n\r\n")
    try:
        expect(b"HTTP" not in line.recv(100), "nothing without encryption")
    except ConnectionResetError:
        pass
    line.close()

    # --- somebody sends something
    answers = []

    def offer(files, answer="yes", wait="wants to send", device=miriam):
        thread = threading.Thread(target=lambda: answers.append(device.offer(port, files)))
        thread.start()
        note = until(lambda: notes.find(wait))
        shown = asking()
        if answer:
            notes.press(note, answer)
            thread.join(10)
            return note, shown, answers.pop()
        return note, shown, thread

    big = os.urandom(3_000_000)
    long_ago = "2020-05-04T10:20:30.000Z"
    note, shown, (status, session, _) = offer({"photo.jpg": {"data": big, "metadata": {"modified": long_ago}}, "Grüße.txt": b"hello", "empty": b"", "sum.bin": {"data": b"abc", "sha256": hashlib.sha256(b"abc").hexdigest()}})
    expect(note["title"] == "Miriam wants to send 4 files" and shown["title"] == note["title"] and "photo.jpg" in note["body"] and "3.0 MB" in note["body"].replace(",", "."), f"the PC asks first: {note['title']}, {note['body']}")
    expect(status == 200 and set(session["files"]) == {"f0", "f1", "f2", "f3"} and len(set(session["files"].values())) == 4, "after a yes, each file gets a key of its own")
    expect(asking() == {} and until(lambda: notes.find("wants to send") is None), "the question is gone")
    expect(ben.offer(port, {"x": b"1"})[0] == 409, "one after the other")
    expect(miriam.upload(port, session, "f0", token="wrong")[0] == 403 and miriam.upload(port, {**session, "sessionId": "x"}, "f0")[0] == 403 and miriam.ask(port, "upload?fileId=f0", b"", raw=True)[0] == 400 and miriam.upload(port, session, "f9", b"", token="x")[0] == 403, "without the right key nothing gets in")
    expect(miriam.upload(port, session, "f0", big + b"more")[0] == 400 and miriam.upload(port, session, "f0", big[:-1])[0] == 400, "neither more nor less than what was announced")
    expect(not os.path.exists(pc.downloads + "/photo.jpg") and not os.path.exists(pc.downloads + "/photo.jpg.part"), "what is wrong does not stay")
    expect(miriam.upload(port, session, "f3", b"abd")[0] == 422 and miriam.upload(port, session, "f3")[0] == 200, "a wrong sum is noticed, and it may be tried again")
    both = [threading.Thread(target=lambda f=f: answers.append(miriam.upload(port, session, f)[0])) for f in ("f0", "f1")]
    [t.start() for t in both], [t.join() for t in both]
    expect(answers == [200, 200] and open(pc.downloads + "/photo.jpg", "rb").read() == big and open(pc.downloads + "/Grüße.txt", "rb").read() == b"hello", "two at the same time")
    answers.clear()
    expect(abs(os.path.getmtime(pc.downloads + "/photo.jpg") - 1588587630) < 1, "it keeps its time")
    expect(miriam.upload(port, session, "f0")[0] == 403, "nothing comes twice")
    expect(visits()[0]["state"] == "running" and miriam.upload(port, session, "f2")[0] == 200 and until(lambda: visits()[0]["state"] == "done"), "with the last one it is over")
    done = until(lambda: notes.find("4 files"))
    expect(done and "From: Miriam" in done["body"] and miriam.upload(port, session, "f2")[0] == 403, "and that is said")
    notes.press(done, "folder")
    expect(pc.noted("show ") or pc.noted("photo.jpg"), "it can be found")

    _, _, (_, session, _) = offer({"../../evil.sh": b"1", "C:\\Users\\x\\.bashrc": b"2", "/etc/.hidden/x": b"3", "trip/a.txt": b"4", "trip/day/b.txt": b"5", "...": b"6"})
    for file in session["files"]:
        miriam.upload(port, session, file)
    everything = sorted(os.path.relpath(os.path.join(at, name), pc.downloads) for at, _, names in os.walk(pc.downloads) for name in names)
    expect(everything == sorted(["photo.jpg", "Grüße.txt", "empty", "sum.bin", "evil.sh", "C:/Users/x/bashrc", "etc/hidden/x", "trip/a.txt", "trip/day/b.txt", "file"]), f"names lead nowhere else: {everything}")
    _, _, (_, session, _) = offer({"trip/a.txt": b"7", "trip/day/c.txt": b"8", "photo.jpg": b"9"})
    for file in session["files"]:
        miriam.upload(port, session, file)
    expect(open(pc.downloads + "/trip (2)/a.txt").read() == "7" and open(pc.downloads + "/trip (2)/day/c.txt").read() == "8" and open(pc.downloads + "/photo (2).jpg").read() == "9" and open(pc.downloads + "/trip/a.txt").read() == "4", "nothing is overwritten, and a folder stays together")

    # in pieces, as some programs do it
    _, _, (_, session, _) = offer({"chunks": b"abcdef"})
    line = http.client.HTTPSConnection("127.0.0.1", port, timeout=5, context=ssl._create_unverified_context())
    line.request("POST", "/api/localsend/v2/upload?" + urllib.parse.urlencode({"sessionId": session["sessionId"], "fileId": "f0", "token": session["files"]["f0"]}), iter([b"abc", b"de", b"f"]), encode_chunked=True)
    expect(line.getresponse().status == 200 and open(pc.downloads + "/chunks").read() == "abcdef", "a file in pieces without a length")
    line.close()

    # --- no
    expect(offer({"a": b"1"}, "no")[2][0] == 403 and asking() == {}, "a no is a no")
    note, _, thread = offer({"a": b"1"}, None)
    notes.dismiss(note)
    thread.join(5)
    expect(answers.pop()[0] == 403, "so is closing the question")
    raw = socket.create_connection(("127.0.0.1", port), 5)
    tls = ssl._create_unverified_context().wrap_socket(raw)
    text = json.dumps({"info": miriam.info(), "files": {"a": {"id": "a", "fileName": "gone", "size": 1, "fileType": "x"}}}).encode()
    tls.sendall(b"POST /api/localsend/v2/prepare-upload HTTP/1.1\r\nContent-Length: %d\r\n\r\n" % len(text) + text)
    until(lambda: notes.find("wants to send a file"))
    tls.close()
    expect(until(lambda: notes.find("wants to send a file") is None and asking() == {}), "whoever does not wait takes the question along")
    for body in ({}, {"info": {}, "files": {}}, {"files": {"a": {"fileName": "x", "size": -1}}}, {"files": {"a": {"fileName": "x"}}}, {"files": {"a": 3}}):
        expect(miriam.ask(port, "prepare-upload", body)[0] == 400, f"not a proper question: {body}")
    _, _, (status, _, _) = offer({"huge": {"data": b"", "size": 10**14}})
    expect(status == 500 and until(lambda: notes.find("That did not work")), f"too large for the disk ({status})")

    # --- a text
    note, shown, (status, _, _) = offer({"x.txt": {"data": b"https://example.org", "fileType": "text/plain", "preview": "https://example.org"}}, wait="sends a text")
    expect(status == 204 and note["body"].startswith("https://example.org") and shown["text"] and pc.noted("copy text/plain https://example.org"), "a text is shown, and copied if somebody wants it")
    expect(offer({"x.txt": {"data": b"no", "fileType": "text/plain", "preview": "no"}}, "no", "sends a text")[2][0] == 204 and not pc.noted("copy text/plain no", 0.2), "or only read")

    # --- it breaks off
    _, _, (_, session, _) = offer({"film": big, "b": b"1"})
    query = "upload?" + urllib.parse.urlencode({"sessionId": session["sessionId"], "fileId": "f0", "token": session["files"]["f0"]})

    def half():
        tls = ssl._create_unverified_context().wrap_socket(socket.create_connection(("127.0.0.1", port), 5))
        tls.sendall(f"POST /api/localsend/v2/{query} HTTP/1.1\r\nContent-Length: {len(big)}\r\n\r\n".encode() + big[:500_000])
        until(lambda: os.path.exists(pc.downloads + "/film.part"))
        return tls

    half().close()
    expect(until(lambda: not os.path.exists(pc.downloads + "/film.part")) and visits()[0]["state"] == "running", "half a file does not stay, but it may come again")
    line = half()
    expect(miriam.ask(port, "cancel?sessionId=wrong", {})[0] == 200 and visits()[0]["state"] == "running", "only the one who sends can stop it")
    miriam.ask(port, "cancel?" + urllib.parse.urlencode({"sessionId": session["sessionId"]}), b"", raw=True)
    expect(until(lambda: visits()[0]["state"] == "failed") and visits()[0]["detail"] == "Miriam has cancelled" and until(lambda: not os.path.exists(pc.downloads + "/film.part")), "which ends everything")
    line.close()
    _, _, (_, session, _) = offer({"film": big, "b": b"1"})
    query = "upload?" + urllib.parse.urlencode({"sessionId": session["sessionId"], "fileId": "f0", "token": session["files"]["f0"]})
    line = half()
    pc.call("localsend", "cancel", visits()[0]["key"])
    expect(until(lambda: visits()[0]["detail"] == "Cancelled") and until(lambda: not os.path.exists(pc.downloads + "/film.part")) and miriam.upload(port, session, "f1")[0] == 403, "the PC can stop it as well")
    line.close()

    # --- sending
    folder = os.path.join(pc.folder, "out")
    os.makedirs(folder + "/trip/day")
    for name, data in (("film.mp4", big), ("Grüße & more.txt", b"hello"), ("trip/a.txt", b"a"), ("trip/day/empty", b"")):
        with open(f"{folder}/{name}", "wb") as file:
            file.write(data)
    os.utime(folder + "/film.mp4", (1588587630, 1588587630))
    key = devices()["Miriam"]["key"]

    def send(*names, state="done", device="miriam"):
        before = len(visits())
        pc.command("localsend", device, *(f"{folder}/{name}" for name in names))
        until(lambda: len(visits()) > before)
        until(lambda: visits()[0]["state"] == state, 8)
        return visits()[0]

    last = send("film.mp4", "Grüße & more.txt", "trip")
    expect(last["state"] == "done" and last["detail"].replace("3,0", "3.0") == "To: Miriam, 3.0 MB", f"files go out: {last}")
    expect(miriam.received == {"film.mp4": big, "Grüße & more.txt": b"hello", "trip/a.txt": b"a", "trip/day/empty": b""}, f"complete, with their folders: {list(miriam.received)}")
    film = next(f for f in miriam.asked[-1]["files"].values() if f["fileName"] == "film.mp4")
    expect(film["size"] == len(big) and film["fileType"] == "video/mp4" and film["metadata"]["modified"] == long_ago and miriam.asked[-1]["info"]["fingerprint"] == theirs, f"with everything that is known about them: {film}")
    miriam.received.clear()
    miriam.leave_out = {"film.mp4"}
    expect(send("film.mp4", "trip")["state"] == "done" and set(miriam.received) == {"trip/a.txt", "trip/day/empty"}, "whoever takes them may leave some out")
    miriam.leave_out = set()
    for answer, words in ((403, "Miriam has declined"), (409, "Miriam is busy with another transfer"), (401, "PIN"), (500, "could not take it")):
        miriam.answer = answer
        expect(words in send("trip", state="failed")["detail"], f"{answer} is explained")
    miriam.answer = 204
    pc.call("localsend", "sendText", key, "A text\nwith two lines")
    expect(until(lambda: visits()[0]["name"] == "Text" and visits()[0]["state"] == "done"), "a text goes out")
    file = next(iter(miriam.asked[-1]["files"].values()))
    expect(file["preview"] == "A text\nwith two lines" and file["fileType"] == "text/plain", "in the way that the app shows it at once")
    miriam.answer = 200
    miriam.broken = True
    expect("was lost" in send("film.mp4", state="failed")["detail"] and until(lambda: miriam.cancelled), "a lost connection is noticed")
    miriam.broken = False
    miriam.hold.clear()
    count = len(miriam.cancelled)
    send("film.mp4", state="running")
    expect(until(lambda: visits()[0]["detail"] == "Waiting for Miriam"), "it waits for an answer")
    pc.call("localsend", "cancel", visits()[0]["key"])
    expect(until(lambda: visits()[0]["detail"] == "Cancelled"), "and can be cancelled meanwhile")
    miriam.hold.set()
    impostor = Device(port, "Miriam 2")
    impostor.announce(False, fingerprint="ab" * 32)
    until(lambda: "Miriam 2" in devices())
    expect("does not answer" in send("trip", state="failed", device="Miriam 2")["detail"] and impostor.asked == [], "one with another certificate gets nothing")
    expect(set(pc.command("localsend")[1].splitlines()) >= {"Miriam", "Miriam 2", "Open"} and pc.command("localsend", "nobody", "x")[0] == 1 and pc.command("localsend", "Miriam", "nothing there")[0] == 1, "the terminal knows them, too")

    # --- the page
    pc.command("test-shot", "share", pc.folder + "/share.png", "900", "900")
    expect(until(lambda: len(miriam.heard) > 1), "while somebody looks, it searches again")

    # --- once more, and the end
    pc.stop()
    pc.start()
    until(lambda: pc.read("localsend", "on"))
    expect(miriam.ask(port, "info", verb="GET")[2] == theirs, "after a new start it is still the same")

    def left_alone():
        try:
            miriam.offer(port, {"a": b"1"})
        except (OSError, http.client.HTTPException):
            pass

    threading.Thread(target=left_alone, daemon=True).start()
    until(lambda: notes.find("wants to send"))
    pc.call("localsend", "setOn", False)
    expect(closed() and not pc.read("localsend", "on") and pc.read("localsend", "devices") == [] and asking() == {}, "switched off, nobody finds it any more")
    for device in (miriam, ben, open_one, impostor):
        device.close()


def quick_share(pc, phone, desktop):
    from quickshare import Code, Device, Refused, short_key
    port = channel.PORT + 3
    notes = desktop.notifications
    devices = lambda: {d["name"]: d for d in pc.read("quickshare", "devices")}
    visits = lambda: pc.read("quickshare", "visits")
    asking = lambda: pc.read("quickshare", "asking")

    def closed():
        try:
            socket.create_connection(("127.0.0.1", port), 1).close()
            return False
        except OSError:
            return True

    def refused(what):
        try:
            what()
            return False
        except (Refused, OSError, EOFError):
            return True

    miriam = Device(port)
    miriam.search()
    time.sleep(0.4)
    expect(closed() and not pc.read("quickshare", "on") and miriam.found == {}, "at first nobody can find this PC")

    # --- finding each other
    pc.call("quickshare", "setOn", True)
    expect(until(lambda: miriam.found) and not closed(), "switched on, it says that it is there")
    where, about = next(iter(miriam.found.values()))
    expect(where == port and about[0] == 3 << 1 and about[17] == len(about) - 18 and about[18:].decode(), f"as a computer, with its name and its port: {about[18:]}")
    miriam.found.clear()
    miriam.search()
    expect(until(lambda: miriam.found), "whoever searches gets an answer")
    miriam.questions = 0
    time.sleep(0.4)
    expect(devices() == {} and miriam.questions == 0, "it does not search by itself")
    pc.call("quickshare", "watch", True)
    expect(until(lambda: miriam.questions > 1), "it does while the page is open")
    miriam.show(only_pointer=True)
    expect(until(lambda: "Miriam" in devices()), "a phone that shows itself appears, even if it only says its name at first")
    expect({k: devices()["Miriam"][k] for k in ("name", "detail", "icon", "small", "usable")} == {"name": "Miriam", "detail": "Phone", "icon": "phone", "small": True, "usable": True}, f"with what it says about itself: {devices()['Miriam']}")
    ben = Device(port, "Ben\n<b>" + "x" * 100, 3)
    ben.show()
    hidden = Device(port, None)
    hidden.show()
    expect(until(lambda: any(n.startswith("Ben <b>xxx") and len(n) == 60 for n in devices())) and len(devices()) == 2, "a long name is cut, and one that hides does not appear")
    for rubbish in (b"", b"\0" * 12, b"\0\0\x84\0\0\0\xff\xff\0\0\0\0", b"\0\0\x84\0\0\0\0\1\0\0\0\0\xc0\x0c", b"\0\0\x84\0\0\0\0\1\0\0\0\0\x3fabc", os.urandom(8000), b"\0\0\0\0\0\1\0\0\0\0\0\0\x05abc"):
        miriam.shout(rubbish)
    ben.show(False)
    expect(until(lambda: list(devices()) == ["Miriam"]), "one that goes says so, and rubbish does no harm")

    # --- somebody sends something
    def offer(device=miriam, answer="yes", **what):
        line = device.connect(port)
        ids = device.offer(line, **what)
        note = until(lambda: notes.find("wants to send"))
        shown = asking()
        if answer:
            notes.press(note, answer)
        return line, ids, note, shown

    def status(line):
        return line.until(2).part(3)[1]

    big = os.urandom(3_000_000)
    line, ids, note, shown = offer(files={"photo.jpg": big, "Grüße.txt": b"hello", "empty": b"", "trip/a.txt": b"4", "trip/day/b.txt": b"5"})
    expect(note["title"] == "Miriam wants to send 5 files" and "photo.jpg" in note["body"] and "3.0 MB" in note["body"].replace(",", "."), f"the PC asks first: {note['title']}, {note['body']}")
    expect(line.pin in note["body"] and shown["pin"] == f"The other device shows the PIN {line.pin}" and len(line.pin) == 4, f"with the same PIN: {shown['pin']}")
    expect(status(line) == 1 and asking() == {} and until(lambda: notes.find("wants to send") is None), "after a yes the question is gone")
    line.send(b"\x08\x01\x12\x06\x08\x05\x32\x02\x08\x00")
    line.file(ids["photo.jpg"], big[:0] + big)
    line.file(ids["empty"], b"")
    line.file(ids["Grüße.txt"], b"hello", together=True)
    line.payload(2, ids["trip/a.txt"], 1, 0, b"4", False), line.payload(2, ids["trip/day/b.txt"], 1, 0, b"5", False)
    line.payload(2, ids["trip/a.txt"], 1, 1, b"", True)
    expect(until(lambda: visits()[0]["progress"] > 0.99) and visits()[0]["state"] == "running" and not os.path.exists(pc.downloads + "/trip/day/b.txt"), "it is not over before the last one is")
    line.payload(2, ids["trip/day/b.txt"], 1, 1, b"", True)
    expect(until(lambda: visits()[0]["state"] == "done") and open(pc.downloads + "/photo.jpg", "rb").read() == big and open(pc.downloads + "/Grüße.txt", "rb").read() == b"hello" and os.path.getsize(pc.downloads + "/empty") == 0
           and open(pc.downloads + "/trip/a.txt").read() == "4" and open(pc.downloads + "/trip/day/b.txt").read() == "5", "files arrive, one after the other or mixed")
    expect(line.next() == ("bye",) and line.acks == 1, "the PC says goodbye, and that it is alive when it is asked")
    line.bye()
    done = until(lambda: notes.find("5 files"))
    expect(done and "From: Miriam" in done["body"], "and shows what has come")

    line, ids, *_ = offer(files={"../../evil.sh": b"1", "/etc/.hidden/x": b"3", "...": b"6", "trip/a.txt": b"7", "trip/day/c.txt": b"8", "photo.jpg": b"9", "C:\\x\\.bashrc": b"2"})
    status(line), [line.file(ids[n], d) for n, d in (("../../evil.sh", b"1"), ("/etc/.hidden/x", b"3"), ("...", b"6"), ("trip/a.txt", b"7"), ("trip/day/c.txt", b"8"), ("photo.jpg", b"9"), ("C:\\x\\.bashrc", b"2"))]
    line.next(), line.bye()
    everything = sorted(os.path.relpath(os.path.join(at, name), pc.downloads) for at, _, names in os.walk(pc.downloads) for name in names)
    expect(everything == sorted(["photo.jpg", "photo (2).jpg", "Grüße.txt", "empty", "evil.sh", "etc/hidden/x", "file", "trip/a.txt", "trip/day/b.txt", "trip (2)/a.txt", "trip (2)/day/c.txt", "C:/x/bashrc"]), f"names lead nowhere else, and nothing is overwritten: {everything}")

    line, ids, note, _ = offer(texts=[("Two\nlines", 1)])
    expect(note["title"] == "Miriam wants to send a text" and "Two" in note["body"] and labels(note)["yes"] == "Accept", "a text asks as well")
    status(line), line.bytes(ids["Two\nlines"], b"Two\nlines"), line.next(), line.bye()
    expect(pc.noted("copy text/plain Two") and until(lambda: notes.find("Text from Miriam")) and "It is on the clipboard" in notes.find("Text from Miriam")["body"] and visits()[0]["name"] == "Text", "and goes to the clipboard")
    link = "https://example.org/a?b=c"
    line, ids, note, _ = offer(texts=[(link, 2)])
    status(line), line.bytes(ids[link], link.encode()), line.next(), line.bye()
    shown = until(lambda: notes.find("Link from Miriam"))
    expect(note["title"] == "Miriam wants to send a link" and shown and shown["body"] == link and not pc.noted("open " + link, 0.3), "a link does not open by itself")
    notes.press(shown, "open")
    expect(pc.noted(link), "but with a click")
    line, ids, *_ = offer(texts=[("file:///etc/passwd", 2)])
    status(line), line.bytes(ids["file:///etc/passwd"], b"file:///etc/passwd"), line.next(), line.bye()
    expect(pc.noted("copy text/plain file:///etc/passwd") and notes.find("Link from") is None or "file:" not in str(notes.find("Link from")), "one that leads to a file is only a text")
    line, ids, note, _ = offer(wifi="Home")
    status(line), line.bytes(ids["Home"], b"\x0a\x06secret\x10\x00"), line.next(), line.bye()
    expect("Home" in note["body"] and until(lambda: notes.find("Password of the Wi-Fi Home")) and pc.noted("copy text/plain secret"), "the password of a Wi-Fi goes to the clipboard")
    expect("secret" not in str(notes.history) and "secret" not in str(visits()), "and is not shown")
    line, ids, note, _ = offer(app=("Maps", {"base.apk": b"12", "split_de.apk": b"345"}))
    status(line), line.file(ids["base.apk"], b"12"), line.file(ids["split_de.apk"], b"345"), line.next(), line.bye()
    expect(open(pc.downloads + "/Maps/base.apk").read() == "12" and open(pc.downloads + "/Maps/split_de.apk").read() == "345", "an app comes in one folder")

    # --- what must not happen
    before = len(visits())
    line, *_ = offer(files={"a": b"1"}, answer="no")
    expect(status(line) == 2 and len(visits()) == before, "a no is told")
    line, *_ = offer(files={"a": b"1"}, answer=None)
    second = miriam.connect(port)
    ben.offer(second, files={"b": b"1"})
    expect(status(second) == 2 and asking()["title"] == "Miriam wants to send a file", "one question after the other")
    line.sock.close()
    expect(until(lambda: asking() == {}) and until(lambda: notes.find("wants to send") is None), "whoever hangs up takes the question away")
    line, *_ = offer(files={"a": b"1"}, answer=None)
    line.setup(6)
    expect(until(lambda: asking() == {}), "so does the one who cancels")
    for wrong, alert in (("version", 100), ("random", 101), ("cipher", 102), ("next", 103)):
        expect(miriam.connect(port, wrong).alert == alert, f"wrong {wrong}: the exchange of keys ends")
    expect(miriam.connect(port, "promise").gone() and miriam.connect(port, "no").gone(), "another key than the one that was promised ends it as well")
    for files in ({"a": 1 << 60}, {}, {str(i): b"" for i in range(5001)}):
        line = miriam.connect(port)
        miriam.offer(line, files)
        expect(files == {} and line.gone(0.5) is False and line.sock.close() is None or files and status(line) == 4, f"{len(files)} files are not possible")
    for how in ("damage", "skip"):
        line, ids, *_ = offer(files={"wrong": b"123"})
        status(line)
        line.payload(2, ids["wrong"], 3, 0, b"12", False)
        line.send(b"\x08\x01\x12\x06\x08\x05\x32\x02\x08\x00", **{how: True})
        expect(line.gone() and until(lambda: visits()[0]["detail"] == "The connection to Miriam was lost") and until(lambda: not os.path.exists(pc.downloads + "/wrong.part")), f"{how}: what somebody else has changed ends it")
    for at, data, last in ((1, b"1", False), (0, b"1234", False), (0, b"12", True)):
        line, ids, *_ = offer(files={"wrong": b"123"})
        status(line)
        line.payload(2, ids["wrong"], 3, at, data, last)
        expect(refused(line.next) or line.gone(), "what does not fit together ends it")
        line.sock.close()
        expect(until(lambda: visits()[0]["detail"] == "Miriam has not sent all of it") and not any(n.startswith("wrong") for n in os.listdir(pc.downloads)), "and does not stay")
    line, ids, *_ = offer(files={"film": big, "b": b"1"})
    status(line), line.payload(2, ids["film"], len(big), 0, big[:400_000], False)
    expect(until(lambda: os.path.exists(pc.downloads + "/film.part")), "a film comes")
    line.setup(6)
    expect(until(lambda: visits()[0]["detail"] == "Miriam has cancelled") and until(lambda: not os.path.exists(pc.downloads + "/film.part")), "until it is cancelled there")
    line, ids, *_ = offer(files={"film": big, "b": b"1"})
    status(line), line.payload(2, ids["film"], len(big), 0, big[:400_000], False)
    until(lambda: os.path.exists(pc.downloads + "/film.part"))
    pc.call("quickshare", "cancel", visits()[0]["key"])
    expect(line.next()[:2] == ("setup", 6) and line.next() == ("bye",) and visits()[0]["detail"] == "Cancelled" and not os.path.exists(pc.downloads + "/film.part"), "or here, which is told")
    line.bye()
    line = socket.create_connection(("127.0.0.1", port), 5)
    line.sendall(b"\xff\xff\xff\xff" + b"x" * 1000)
    line.close()
    line = socket.create_connection(("127.0.0.1", port), 5)
    line.sendall(b"\0\0\0\x05\x08\x01\x12\xff\x01")
    line.settimeout(5)
    expect(line.recv(10) == b"", "rubbish is hung up on")

    # --- sending
    folder = os.path.join(pc.folder, "out")
    os.makedirs(folder + "/trip/day")
    for name, data in (("film.mp4", big), ("Grüße & more.txt", b"hello"), ("trip/a.txt", b"a"), ("trip/day/empty", b"")):
        with open(f"{folder}/{name}", "wb") as file:
            file.write(data)
    key = devices()["Miriam"]["key"]

    def send(*names, state="done", device="miriam"):
        before = visits()[0]["key"]
        pc.command("quickshare", device, *(f"{folder}/{name}" for name in names))
        until(lambda: visits()[0]["key"] > before and visits()[0]["state"] == state, 8)
        return visits()[0]

    miriam.hold.clear()
    waiting = send("film.mp4", "Grüße & more.txt", "trip", state="running")
    expect(until(lambda: miriam.pins) and until(lambda: visits()[0]["detail"] == f"Waiting for Miriam, which shows the PIN {miriam.pins[-1]}"), f"it waits for an answer, and shows the same PIN: {waiting['detail']}")
    miriam.hold.set()
    expect(until(lambda: visits()[0]["state"] == "done") and visits()[0]["detail"].replace("3,0", "3.0") == "To: Miriam, 3.0 MB", f"files go out: {visits()[0]}")
    expect(miriam.received == {"film.mp4": big, "Grüße & more.txt": b"hello", "trip/a.txt": b"a", "trip/day/empty": b""}, f"complete, with their folders: {list(miriam.received)}")
    expect(until(lambda: miriam.ended == ["done acked"]), f"with a clean end: {miriam.ended}")
    who = miriam.who[-1]
    expect(who[1] == who[2][18:].decode() == about[18:].decode(), f"and with the name of the PC: {who}")
    film = next(f for f in map(lambda f: type(miriam.asked[-1])(f), miriam.asked[-1].all(1)) if f[1] == b"film.mp4")
    expect((film[2], film[4], film[5]) == (2, len(big), b"video/mp4"), "with what is known about them")
    for answer, words in ((2, "Miriam has declined"), (3, "There is not enough space on Miriam"), (4, "Miriam cannot take this kind of file"), (5, "Nobody has answered on Miriam")):
        miriam.answer = answer
        expect(send("trip", state="failed")["detail"] == words, f"{answer} is explained")
    miriam.answer = 1
    pc.call("quickshare", "sendText", key, "A text\nwith two lines")
    expect(until(lambda: miriam.received.get("text") == "A text\nwith two lines") and type(film)(miriam.asked[-1].all(2)[0])[3] == 1, "a text goes out")
    pc.call("quickshare", "sendText", key, link)
    expect(until(lambda: miriam.received.get("text") == link) and type(film)(miriam.asked[-1].all(2)[0])[3] == 2, "a link as one")
    miriam.make_key = short_key
    until(lambda: visits()[0]["state"] == "done")
    expect(send("trip")["state"] == "done", "a key with a short number does no harm")
    line, ids, note, _ = offer(files={"short": b"1"})
    expect(line.pin in note["body"] and status(line) == 1, "in the other direction neither")
    line.file(ids["short"], b"1"), line.next(), line.bye()
    miriam.hang_up_after = 1_000_000
    expect(send("film.mp4", state="failed")["detail"] == "The connection to Miriam was lost", "a lost connection is noticed")
    miriam.hang_up_after, miriam.wrong = None, "cancel"
    expect(send("film.mp4", state="failed")["detail"] == "Miriam has cancelled", "somebody may change their mind there")
    miriam.wrong = "alert"
    expect(send("trip", state="failed")["detail"] == "Miriam does not answer", "without a common way nothing goes out")
    miriam.wrong = None
    miriam.hold.clear()
    miriam.ended.clear()
    send("film.mp4", state="running")
    until(lambda: "PIN" in visits()[0]["detail"])
    pc.call("quickshare", "cancel", visits()[0]["key"])
    expect(until(lambda: visits()[0]["detail"] == "Cancelled"), "it can be cancelled meanwhile")
    miriam.hold.set()
    expect(until(lambda: miriam.ended == ["cancel"]), f"and the phone gets to know it: {miriam.ended}")
    expect(pc.command("quickshare")[1].splitlines() == ["Miriam"] and pc.command("quickshare", "nobody", "x")[0] == 1, "the terminal knows them, too")

    # --- a code for a phone that does not appear
    miriam.received.clear(), miriam.signatures.clear()
    pc.call("quickshare", "showCode", [f"{folder}/trip/a.txt"], "")
    code = Code(pc.read("quickshare", "code"))
    ben.tlv = code.visible()[:-1] + b"\0"
    ben.show()
    until(lambda: len(devices()) == 2)
    expect(pc.read("quickshare", "code") and ben.asked == [], "a code of somebody else does not count")
    miriam.tlv = code.visible()
    miriam.show()
    expect(until(lambda: miriam.received == {"a.txt": b"a"}) and pc.read("quickshare", "code") == "", "whoever has scanned it gets the files at once")
    expect(code.signed(*miriam.signatures[-1]), "with a signature that shows whose code it was")
    pc.call("quickshare", "showCode", [], "For you")
    secret = Code(pc.read("quickshare", "code"))
    expect(secret.data != code.data, "each code is good for once")
    hidden.tlv = secret.hidden("Hidden phone")
    hidden.show()
    expect(until(lambda: hidden.received.get("text") == "For you") and visits()[0]["detail"].startswith("To: Hidden phone") and secret.signed(*hidden.signatures[-1]), "a phone that hides tells its name only here")
    pc.call("quickshare", "showCode", [], "")
    expect(pc.read("quickshare", "code") == "", "without anything there is no code")

    # --- calling the phones close by
    bluez = Bluez()
    pc.call("quickshare", "call", True)
    expect(until(lambda: bluez.said), "while there is something to share, it says so over Bluetooth")
    kind, data = bluez.said
    expect(kind == "broadcast" and list(data) == ["0000fe2c-0000-1000-8000-00805f9b34fb"] and bytes(data["0000fe2c-0000-1000-8000-00805f9b34fb"]).hex().startswith("fc128e0142" + "00" * 9) and len(data["0000fe2c-0000-1000-8000-00805f9b34fb"]) == 24, f"in the way that phones know: {data}")
    pc.call("quickshare", "watch", False)
    expect(until(lambda: bluez.said is None) and devices() == {}, "and no longer than the page is open")
    bluez.leave()
    pc.command("test-shot", "share", pc.folder + "/share.png", "900", "900")

    # --- once more, and the end
    pc.stop()
    expect(until(lambda: miriam.gone), "whoever ends the program does not stay in the network")
    miriam.found.clear()
    pc.start()
    expect(until(lambda: miriam.found) and pc.read("quickshare", "on"), "after a new start it is there again")
    line = miriam.connect(port)
    miriam.offer(line, files={"a": b"1"})
    until(lambda: notes.find("wants to send"))
    miriam.gone.clear()
    pc.call("quickshare", "setOn", False)
    expect(closed() and until(lambda: asking() == {}) and line.gone() and until(lambda: miriam.gone), "switched off, nobody finds it any more")
    pc.call("quickshare", "watch", True)
    miriam.show()
    until(lambda: "Miriam" in devices())
    miriam.received.clear()
    pc.command("quickshare", "Miriam", folder + "/trip/a.txt")
    expect(until(lambda: miriam.received == {"a.txt": b"a"}), "but it can still send")
    for device in (miriam, ben, hidden):
        device.close()


def copies(pc, phone, desktop):
    state = lambda: pc.read("copies", "state")
    phone.say("can", contacts="yes", sms="yes", calls="permission")
    expect(state() == {"contacts": "", "messages": "", "calls": ""} and pc.read("copies", "making") == "", "nothing has been saved yet")
    pc.call("copies", "make", "rubbish")
    pc.call("copies", "make", "contacts")
    pc.call("copies", "make", "messages")
    expect(phone.wait("make-copy", what="contacts")[0] and pc.read("copies", "making") == "contacts" and not phone.wait("make-copy", 0.4)[0], "one after the other, and only what there is")
    phone.say("copy-made", what="messages", error="")
    expect(pc.read("copies", "making") == "contacts", "an answer to something else does not count")
    phone.say("copy-made", what="contacts", error="")
    expect(until(lambda: state()["contacts"].startswith("Last saved: ")) and pc.read("copies", "making") == "", "saved, and when")
    for error, text in [("empty", "There is nothing to save on the phone"), ("off", "Switched off on the phone"), ("permission", "The phone has to allow it first"), ("what", "The phone could not make the file")]:
        pc.call("copies", "make", "contacts")
        phone.say("copy-made", what="contacts", error=error)
        expect(until(lambda: state()["contacts"] == text), f"why not: {error}")
    pc.call("copies", "make", "messages")
    expect(phone.wait("make-copy", what="messages")[0], "the next one")
    phone.socket.shutdown(socket.SHUT_RDWR)
    expect(until(lambda: state()["messages"] == "The connection was lost") and pc.read("copies", "making") == "", "the phone goes away meanwhile")
    pc.call("copies", "make", "calls")
    expect(pc.read("copies", "making") == "", "without a phone, nothing begins")


def call_log(pc, phone, desktop):
    now = int(datetime.datetime.now().replace(hour=12, minute=0).timestamp() * 1000)

    def call(number, at, kind="in", name="Anna", seconds=0, who="+49301234567"):
        return {"id": number, "number": who, "name": name, "kind": kind, "time": now - at * 60_000, "seconds": seconds}

    pc.call("calls", "watch", True)
    expect(phone.wait("call-log")[0], "the page asks for the calls")
    phone.say("call-log", older=False, more=True, calls=[call(9, 0, seconds=254), call(8, 5, "missed"), call(7, 9, "missed"), call(6, 12, "out", "", 3900, "0171"), call(5, 14, "blocked", "", 0, "")])
    log = until(lambda: pc.read("calls", "log"))
    expect([(c["name"], c["count"]) for c in log] == [("Anna", 1), ("Anna", 2), ("0171", 1), ("Unknown number", 1)], "calls of the same kind are one entry")
    expect(log[0]["length"] == "4 min" and log[2]["length"] == "1 h 5 min" and log[1]["length"] == "" and log[0]["day"] == "Today", "how long and when")
    pc.call("calls", "loadOlder")
    pc.call("calls", "loadOlder")
    asked = phone.wait("call-log")[0]
    expect(asked and asked["before"] == now - 14 * 60_000 and not phone.wait("call-log", 0.4)[0], "scrolling asks for older ones, once")
    phone.say("call-log", older=True, more=False, calls=[call(4, 3000)])
    expect(until(lambda: len(pc.read("calls", "log")) == 5) and not pc.read("calls", "more"), "they come behind")
    phone.say("calls-changed")
    expect(phone.wait("call-log")[0], "a new call is fetched")
    phone.say("call-log", older=False, more=False, calls=[])
    expect(until(lambda: pc.read("calls", "log") == []), "an empty list")

    pc.call("calls", "wantFace", "0171")
    pc.call("calls", "wantFace", "0171")
    expect(phone.wait("face", number="0171")[0] and not phone.wait("face", 0.4)[0], "a face is asked for once")
    phone.say("face", PNG, number="0171")
    expect(until(lambda: (pc.read("calls", "faces") or {}).get("0171", "").startswith("data:image/png")), "and shown")
    for how, text in [("calling", "The phone calls Ben"), ("ready", "The number is ready on the phone"), ("failed", "The phone cannot make this call")]:
        pc.call("calls", "dial", " 0171 ", "Ben")
        expect(phone.wait("dial", number="0171")[0], f"a call from here: {how}")
        phone.say("dialled", how=how)
        expect(until(lambda: pc.read("calls", "news") == text), text)
    pc.call("calls", "dial", "  ", "")
    expect(not phone.wait("dial", 0.4)[0], "nothing is not called")
    pc.call("calls", "watch", False)
    phone.say("calls-changed")
    expect(not phone.wait("call-log", 0.5)[0], "nobody looks, nothing is asked")


def pages(pc, phone, desktop):
    """Every page, wide and narrow, light and dark. Whatever QML complains about is found at the end of every group."""
    now = int(time.time() * 1000)
    expect(pc.read("app", "page") == "welcome", "the first phone is greeted")
    phone.say("can", **{what: "yes" for what in ("notifications", "calls", "messages", "files", "apps", "screen", "camera")})
    phone.say("notification", PNG, key="1", package="x", app="Chat", time=now, title="Anna", text="Hello", clearable=True, reply="Reply", replyLabel="Reply", actions=[{"index": 0, "label": "Read"}])
    phone.say("notification", PNG, key="2", package="x", app="Chat", time=now, title="Ben", text="Hello", clearable=True)
    phone.say("notification-gone", key="2")
    phone.say("live", PNG, key="a", app="Pizza", title="On the way", text="10 min", progress=0.25)
    phone.say("battery", level=80, charging=False)
    main = open(os.path.join(os.path.dirname(KDE), "../qml/Main.qml")).read()
    names = re.findall(r"(\w+):", re.search(r"pages: \(\{(.*?)\}\)", main, re.S)[1])
    names += ["settings/" + name for name in ("look", "sharing", "notices", "rights", "phones", "connection", "program")]
    names += ["commands/rules", "notifications/earlier", "photos/copy", "files/sync"]
    phone.say("phone-media", PNG, app="Podcasts", title="Episode 4", artist="Somebody", album="Show", length=600_000, position=60_000, playing=True, next=True, previous=False, seek=True, volume=40)
    phone.say("controls", state={"ringer": "normal", "dnd": False, "torch": False, "music": 40}, can={"ringer": "yes", "dnd": "policy", "torch": "yes", "music": "yes"})
    expect(len(names) > 14, f"{len(names)} pages")
    picture = os.path.join(pc.folder, "page.png")
    for look, width, height in (("light", 1080, 720), ("dark", 600, 640)):
        pc.command("test-set", "appearance", look)
        for name in names:
            code, text = pc.command("test-shot", name, picture, str(width), str(height))
            expect(code == 0 and os.path.getsize(picture) > 5000, f"{name} {text}".strip())
            os.remove(picture)

    # --- the strip at the top moves the window, but every button in it still has to work
    def click(from_right):
        for what in ("press", "release"):
            pc.command("test-mouse", what, str(pc.read("main", "width") - from_right), "29")

    pc.command("test-shot", "clipboard", picture, "1080", "720")
    state = lambda: pc.read("main", "visibility")
    click(67)
    expect(until(lambda: state() == "Maximized"), "the button for the size of the screen")
    click(67)
    expect(until(lambda: state() == "Windowed"), "and back")
    click(105)
    expect(until(lambda: state() == "Minimized"), "the button that puts the window away")
    pc.call("app", "fetchWindow")
    expect(until(lambda: state() == "Windowed"), "and it comes back")
    width = pc.read("main", "width")
    for what, x in (("press", width - 29), ("move", width - 60), ("move", width - 90), ("release", width - 90)):
        pc.command("test-mouse", what, str(x), "29")
    expect(pc.read("main", "visible"), "whoever moves the window with a button in the hand does not press it")
    click(29)
    expect(until(lambda: not pc.read("main", "visible")), "the button that closes it")
    # the small panel of the tray, with a phone and without one
    for there in (True, False):
        code, text = pc.command("test-shot", "panel", picture, "0", "0")
        expect(code == 0 and os.path.getsize(picture) > 5000, f"panel {text}".strip())
        expect(pc.command("panel")[0] == 0 and pc.command("test-shot", "panel", picture, "0", "0")[0] == 0 and pc.command("panel")[0] == 0, "it opens and closes")
        if there:
            phone.close()
            until(lambda: not pc.read("phone", "connected"))


def history(pc, phone, desktop):
    notes = desktop.notifications
    now = int(time.time() * 1000)

    def note(key, app="Chat", title="Hello", ago=0, **more):
        phone.say("notification", PNG, key=key, package="x", app=app, time=now - ago * 1000, title=title, text="Some words", clearable=True, **more)

    earlier = lambda: [n["title"] for n in pc.read("notifications", "earlier")]
    note("1", title="First", ago=20)
    note("2", title="Second", ago=10)
    note("3", app="Mail", title="Third")
    expect(until(lambda: len(pc.read("notifications", "list")) == 3) and earlier() == [], "nothing earlier yet")
    phone.say("notification-gone", key="2")
    pc.call("notifications", "dismiss", "1")
    expect(until(lambda: earlier() == ["Second", "First"]), "what is gone can be read later, the latest first")
    entry = pc.read("notifications", "earlier")[0]
    expect(entry["day"] == "Today" and entry["app"] == "Chat" and entry["icon"].startswith("data:"), "with everything about it")

    # --- a lost connection
    phone.close()
    expect(until(lambda: earlier() == ["Third", "Second", "First"]), "a lost connection keeps them, too")
    phone = Phone(phone.identity)
    phone.say("notifications", keys=["3"])
    note("3", app="Mail", title="Third", known=True)
    expect(until(lambda: len(pc.read("notifications", "list")) == 1 and earlier() == ["Second", "First"]), "what is still there comes back from there")

    # --- which apps
    pc.call("settings", "setListed", "hiddenApps", "Mail", True)
    note("4", app="Mail", title="Hidden")
    note("5", title="Shown")
    expect(until(lambda: notes.find("Shown")) and not notes.find("Hidden") and [n["title"] for n in pc.read("notifications", "list")] == ["Shown"], "an app that is not shown here")
    pc.call("settings", "setListed", "hiddenApps", "Mail", False)
    expect(len(pc.read("notifications", "list")) == 3, "and is again")

    # --- a pause
    expect(not pc.read("quiet", "on"), "pop-ups come")
    pc.call("quiet", "pause", 30)
    note("6", title="Silently")
    expect(until(lambda: "Silently" in [n["title"] for n in pc.read("notifications", "list")]) and not notes.find("Silently"), "during a pause they do not")
    expect(re.match(r"until (tomorrow, )?\d", pc.read("quiet", "text")) is not None, f"which has an end: {pc.read('quiet', 'text')}")
    pc.call("quiet", "pause", 0)
    expect(pc.read("quiet", "text") == "until you end it", "or none")
    pc.call("quiet", "pauseUntilMorning")
    expect(pc.read("quiet", "on") and "7" in pc.read("quiet", "text"), "or in the morning")
    pc.call("quiet", "resume")
    note("7", title="Loudly")
    expect(until(lambda: notes.find("Loudly")), "afterwards they come again")
    pc.call("settings", "set", "quietUntil", int(time.time() * 1000) + 700)
    expect(pc.read("quiet", "on") and until(lambda: not pc.read("quiet", "on")), "it ends by itself")

    # --- what runs
    live = lambda: pc.read("notifications", "live")
    phone.say("live", PNG, key="a", app="Pizza", title="On the way", text="10 min", progress=0.25)
    phone.say("live", key="b", app="Store", title="Download", text="", running=True)
    expect(until(lambda: len(live()) == 2) and live()[0]["progress"] == 0.25 and live()[1]["progress"] == -1, "things that run")
    phone.say("live", key="a", app="Pizza", title="Nearly there", text="2 min", progress=0.9)
    expect(until(lambda: live()[0]["title"] == "Nearly there") and live()[0]["icon"].startswith("data:"), "keep their picture")
    phone.say("live", key="b", gone=True)
    expect(until(lambda: len(live()) == 1), "until they are over")

    # --- battery
    pc.call("settings", "set", "lowBatteryAt", 30)
    phone.say("battery", level=28, charging=False)
    expect(until(lambda: notes.find("needs charging")), "low is what the user says it is")
    pc.call("settings", "set", "fullBattery", True)
    phone.say("battery", level=79, charging=True)
    expect(not until(lambda: notes.find("is charged"), 0.4), "not full yet")
    phone.say("battery", level=80, charging=True)
    expect(until(lambda: notes.find("is charged")) and not notes.find("needs charging"), "charged enough")
    phone.say("battery", level=81, charging=False)
    expect(until(lambda: not notes.find("is charged")), "unplugged")
    pc.call("notifications", "forget")
    expect(earlier() == [], "the past can be forgotten")
    phone.close()


def apps(pc, phone, desktop):
    notes = desktop.notifications
    listed = [{"id": "b/.B", "name": "Zebra", "own": True}, {"id": "a/.A", "name": "Älpler", "own": False}, {"id": "c/.C", "name": "banana", "own": True}, {"id": "a/.A#10", "name": "Älpler", "own": False}]
    names = lambda: [a["name"] for a in pc.read("apps", "list")]
    pc.call("apps", "need")
    expect(not phone.wait("apps", 0.4)[0], "without a pinned one, nothing is asked at the start")
    pc.call("apps", "watch", True)
    expect(phone.wait("apps")[0], "the page asks for the apps")
    phone.say("apps", apps=listed)
    expect(until(lambda: pc.read("apps", "loaded")) and names() == ["Älpler", "Älpler", "banana", "Zebra"], "sorted as people do")
    asked = phone.wait("app-icons")[0]
    expect(asked and len(asked["ids"]) == 4, "their pictures are asked for")
    for id_ in asked["ids"]:
        phone.say("app-icon", PNG, id=id_)
    expect(until(lambda: len(pc.read("apps", "icons")) == 4), "and arrive")
    pc.call("apps", "pin", "b/.B", True)
    expect(until(lambda: names()[0] == "Zebra") and [a["name"] for a in pc.read("apps", "pinned")] == ["Zebra"], "a pinned one comes first")
    pc.call("apps", "start", "c/.C")
    expect(phone.wait("app-start", id="c/.C")[0], "one is started")
    for how, text in [("open", "banana is open on the phone"), ("waiting", "banana waits in the notifications of the phone"), ("failed", "The phone could not open banana")]:
        phone.say("app-started", id="c/.C", how=how)
        expect(until(lambda: pc.read("apps", "news") == text), text)
    pc.call("apps", "show", "c/.C")
    expect(phone.wait("app-start", id="c/.C")[0], "or shown here")
    pc.call("apps", "act", "c/.C", "remove")
    expect(phone.wait("app-page", id="c/.C", what="remove")[0], "uninstalling is a question of the phone")
    pc.call("apps", "watch", False)
    expect(list(pc.read("apps", "icons")) == ["b/.B"], "only the pinned one keeps its picture")

    # --- new ones
    app = os.path.join(pc.folder, "new app.APK")
    with open(app, "wb") as file:
        file.write(b"app")
    got = []
    phone.streams.append(lambda stream: got.append(stream.receive()[0]))
    pc.call("apps", "install", [app, "/etc/hostname"])
    expect(until(lambda: got) and [f["name"] for f in got[0]["files"]] == ["new app.APK"], "only apps are sent")
    pc.call("apps", "install", ["/etc/hostname"])
    expect(until(lambda: notes.find("Nothing was installed")), "anything else is not an app")
    phone.say("apps-changed")
    expect(phone.wait("apps")[0], "the pinned ones stay fresh")


def messages(pc, phone, desktop):
    now = int(time.time() * 1000)
    threads = [{"id": 7, "time": now, "text": "See you", "unread": 2, "name": "Anna", "to": ["+49 30 1234567"]},
               {"id": 8, "time": now - 90_000_000, "text": "Thanks", "unread": 0, "name": "Ben, Cem", "to": ["1", "2"]}]
    pc.call("messages", "watch", True)
    expect(phone.wait("sms-threads")[0], "the page asks for the conversations")
    phone.say("sms-threads", threads=threads)
    shown = until(lambda: pc.read("messages", "threads"))
    expect(shown and shown[0]["name"] == "Anna" and shown[1]["time"] == "Yesterday" or shown[1]["time"], f"they are shown: {[t['time'] for t in shown or []]}")
    pc.call("messages", "open", 7)
    expect(phone.wait("sms-messages", thread=7)[0], "opening one asks for its messages")

    def message(number, at, **more):
        return {"id": number, "text": f"message {number}", "mine": number % 2 == 0, "failed": False, "from": "", "time": at, "pictures": [], "others": [], **more}

    phone.say("sms-messages", thread=7, older=False, more=True, messages=[message(3, now - 2000, pictures=[31]), message(4, now - 1000)])
    listed = until(lambda: pc.read("messages", "messages"))
    expect(listed and [m["id"] for m in listed] == [4, 3], "the newest comes first")
    pc.call("messages", "wantPicture", 31)
    expect(phone.wait("sms-picture", part=31)[0], "a picture is asked for")
    phone.say("sms-picture", PNG, part=31)
    expect(until(lambda: (pc.read("messages", "pictures") or {}).get("31", "").startswith("data:image/png")), "and shown")
    pc.call("messages", "loadOlder")
    asked = phone.wait("sms-messages", thread=7)[0]
    expect(asked and asked["before"] == now - 2000, "scrolling up asks for older ones")
    phone.say("sms-messages", thread=7, older=True, more=False, messages=[message(1, now - 9000), message(2, now - 8000)])
    expect(until(lambda: [m["id"] for m in pc.read("messages", "messages")] == [4, 3, 2, 1]), "they come behind")
    phone.say("sms-messages", thread=7, older=False, more=True, messages=[message(3, now - 2000, pictures=[31]), message(4, now - 1000), message(5, now)])
    expect(until(lambda: [m["id"] for m in pc.read("messages", "messages")] == [5, 4, 3, 2, 1]), "a fresh page keeps the older ones")
    expect(pc.read("messages", "more") is False, "and knows that there is nothing before them")

    pc.call("messages", "sendText", "Hello Anna")
    sent = phone.wait("sms-send")[0]
    expect(sent and sent["to"] == ["+49 30 1234567"] and sent["text"] == "Hello Anna" and pc.read("messages", "sending"), "a message is sent")
    pc.call("messages", "setDraft", "And another thing")
    phone.say("sms-sent", ok=False, error="No signal")
    expect(until(lambda: pc.read("messages", "error") == "No signal") and not pc.read("messages", "sending"), "a problem is shown")
    expect(pc.read("messages", "draft") == "Hello Anna\nAnd another thing", "what did not go out comes back, before what has been typed since")
    pc.call("messages", "sendText", "Hello again")
    pc.call("messages", "setDraft", "typed while sending")
    phone.say("sms-sent", ok=True, error="")
    expect(until(lambda: pc.read("messages", "sending") is False) and pc.read("messages", "draft") == "typed while sending", "what is typed while sending stays")
    pc.call("messages", "open", 8)
    expect(pc.read("messages", "draft") == "", "another conversation has a draft of its own")
    pc.call("messages", "open", 7)
    expect(pc.read("messages", "draft") == "typed while sending", "and the first one keeps it")

    # --- two SIM cards
    expect(sent["sim"] == -1, "without a choice, the phone takes the usual SIM card")
    phone.say("sims", sims=[{"id": 1, "name": "Work"}, {"id": 4, "name": "Home"}], sms=1, call=4)
    expect(until(lambda: pc.read("messages", "sim") == 1), "the usual one is chosen")
    phone.say("sms-messages", thread=7, older=False, more=False, messages=[message(3, now - 2000, sim=1), message(4, now - 1000, sim=4), message(5, now, sim=9)])
    expect(until(lambda: pc.read("messages", "sim") == 4), "or the one that was used last in this conversation, if it is still there")
    pc.call("messages", "sendText", "From home")
    expect(phone.wait("sms-send", text="From home")[0]["sim"] == 4, "it writes")
    phone.say("sms-sent", ok=True, error="")
    until(lambda: not pc.read("messages", "sending"))
    pc.call("messages", "setSim", 1)
    pc.call("messages", "open", 8)
    pc.call("messages", "open", 7)
    expect(pc.read("messages", "sim") == 1, "another one can be chosen, and stays chosen here")
    pc.call("calls", "dial", "0171", "", 1)
    expect(phone.wait("dial")[0]["sim"] == 1, "the same for a call")

    pc.call("messages", "searchContacts", "da")
    expect(phone.wait("contacts", query="da")[0], "looking for somebody")
    phone.say("contacts", query="da", contacts=[{"name": "Dana", "number": "+49 171 5551234", "kind": "Mobile"}])
    expect(until(lambda: pc.read("messages", "contacts")), "finds contacts")
    pc.call("messages", "write", "0301234567", "Anna")
    expect(until(lambda: pc.read("messages", "thread") == 7), "a known number opens its conversation, whatever way it is written")
    pc.call("messages", "write", "+49 171 5551234", "Dana")
    expect(pc.read("messages", "thread") == -1 and pc.read("messages", "name") == "Dana", "a new number begins one")
    pc.call("messages", "sendText", "Hi Dana")
    expect(phone.wait("sms-send", text="Hi Dana")[0], "the first message goes out")
    phone.say("sms-sent", ok=True, error="")
    phone.arrived.clear()
    phone.say("sms-changed")
    expect(phone.wait("sms-threads")[0], "a change on the phone asks again")
    phone.say("sms-threads", threads=[{"id": 9, "time": now, "text": "Hi Dana", "unread": 0, "name": "Dana", "to": ["+491715551234"]}, *threads])
    expect(until(lambda: pc.read("messages", "thread") == 9), "and the new conversation has its number")

    # --- pictures and groups
    folder = tempfile.mkdtemp()
    def file(name, data):
        with open(f"{folder}/{name}", "wb") as out:
            out.write(data)
        return f"{folder}/{name}"
    pc.call("messages", "attach", [file("Holiday.png", PNG), file("song.ogg", b"OggS" + bytes(50)), file("tool.sh", b"#!/bin/sh\n")])
    there = pc.read("messages", "attached")
    expect([(a["name"], a["kind"]) for a in there] == [("Holiday.jpg", "image/jpeg"), ("song.ogg", "audio/ogg")] and there[0]["thumb"].startswith("data:image/png"), f"a picture and a song go into a message: {there}")
    expect("tool.sh" in pc.read("messages", "error") and pc.read("messages", "mms"), "a program does not")
    pc.call("messages", "attach", [file("long.ogg", b"OggS" + bytes(400_000))])
    expect("too large" in pc.read("messages", "error") and len(pc.read("messages", "attached")) == 2, "nor does something large")
    pc.call("messages", "sendText", "Look")
    parts = [phone.wait("sms-part") for _ in range(2)]
    sent = phone.wait("sms-send")[0]
    expect(parts[0][1][:2] == b"\xff\xd8" and parts[1][1] == b"OggS" + bytes(50) and sent["parts"] == [p[0]["id"] for p in parts] and sent["text"] == "Look", "the files go first, then the message")
    expect(pc.read("messages", "attached") == [], "the field is empty again")
    phone.say("sms-sent", ok=False, error="No mobile data")
    expect(until(lambda: len(pc.read("messages", "attached")) == 2) and pc.read("messages", "draft") == "Look", "what did not go out comes back with its files")
    pc.call("messages", "detach", pc.read("messages", "attached")[1]["id"])
    pc.call("messages", "setDraft", "")
    pc.call("messages", "sendText", "")
    phone.arrived.clear() if not phone.wait("sms-send", 1, text="")[0] else None
    phone.say("sms-sent", ok=True, error="")
    expect(until(lambda: not pc.read("messages", "sending")) and pc.read("messages", "attached") == [], "a picture needs no words")

    pc.call("messages", "addPerson", "+491715551234", "Dana again")
    expect(pc.read("messages", "thread") == 9, "nobody is in a conversation twice")
    pc.call("messages", "addPerson", "+49 30 1234567", "Anna")
    expect(pc.read("messages", "thread") == -1 and pc.read("messages", "name") == "Dana, Anna" and not pc.read("messages", "mms"), "one more makes a group")
    pc.call("messages", "sendText", "To each")
    expect(phone.wait("sms-send", text="To each")[0]["group"] is False, "which gets an SMS for each, as long as nobody wants anything else")
    phone.say("sms-sent", ok=True, error="")
    until(lambda: not pc.read("messages", "sending"))
    pc.call("messages", "setTogether", True)
    pc.call("messages", "sendText", "To all")
    sent = phone.wait("sms-send", text="To all")[0]
    expect(sent["group"] is True and sent["to"] == ["+491715551234", "+49 30 1234567"] and sent["parts"] == [], "or one message for all of them")
    phone.say("sms-threads", threads=[{"id": 11, "time": now, "text": "To all", "unread": 0, "name": "Anna, Dana", "to": ["030 1234567", "0171 5551234"]}, *threads])
    expect(until(lambda: pc.read("messages", "thread") == 11) and pc.read("messages", "mms"), "the phone knows the group, in whatever order")
    phone.say("sms-sent", ok=True, error="")
    pc.call("messages", "open", 8)
    phone.say("sms-messages", thread=8, older=False, more=False, messages=[{**message(6, now, others=[{"part": 55, "kind": "audio/amr", "name": "memo.amr"}]), "id": "m6"}])
    expect(until(lambda: pc.read("messages", "messages")) and pc.read("messages", "mms"), "a group goes on the way it was")
    pc.call("messages", "save", 55)
    expect(phone.wait("sms-save", part=55)[0], "what came with a message can be saved")
    phone.say("sims", sims=[], sms=-1, call=-1, mms=0)
    until(lambda: pc.read("messages", "sim") == -1)
    pc.call("messages", "attach", [f"{folder}/Holiday.png"])
    expect(pc.read("messages", "attached") == [] and "cannot send" in pc.read("messages", "error"), "a phone without MMS says so")
    shutil.rmtree(folder)
    pc.call("messages", "watch", False)
    phone.arrived.clear()
    phone.say("sms-changed")
    expect(not phone.wait("sms-threads", 0.4)[0], "without the page nothing is asked")


@functools.cache
def bus():
    # kept for good: a connection that nobody holds closes before its signals are out
    return Gio.bus_get_sync(Gio.BusType.SESSION, None)


def mpris(name, method=None, arguments=None, property=None):
    service, path = "org.mpris.MediaPlayer2." + name, "/org/mpris/MediaPlayer2"
    if method:
        return bus().call_sync(service, path, "org.mpris.MediaPlayer2.Player", method, arguments, None, 0, 2000, None)
    return bus().call_sync(service, path, "org.freedesktop.DBus.Properties", "Get", GLib.Variant("(ss)", ("org.mpris.MediaPlayer2.Player", property)), None, 0, 2000, None).unpack()[0]


def phone_media(pc, phone, desktop):
    def names():
        return [n for n in bus().call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "ListNames", None, None, 0, 2000, None).unpack()[0]
                if n.startswith("org.mpris.MediaPlayer2.symbolon")]

    phone.say("phone-media", PNG, app="Podcasts", title="Episode 4", artist="Somebody", album="Show", length=600_000, position=60_000, playing=True, next=True, previous=False, seek=True, volume=40)
    found = until(names)
    expect(found and len(found) == 1, "what the phone plays is a player of this PC")
    name = found[0].removeprefix("org.mpris.MediaPlayer2.")
    data = mpris(name, property="Metadata")
    expect(data["xesam:title"] == "Episode 4" and data["xesam:artist"] == ["Somebody"] and data["mpris:length"] == 600_000_000, "with title, artist and length")
    expect(open(data["mpris:artUrl"].removeprefix("file://"), "rb").read() == PNG, "and its cover")
    expect(mpris(name, property="PlaybackStatus") == "Playing" and mpris(name, property="CanGoNext") and not mpris(name, property="CanGoPrevious"), "it knows what is possible")
    expect(60_000_000 <= mpris(name, property="Position") < 63_000_000, "and where it is")
    for method, action in [("PlayPause", "play-pause"), ("Next", "next"), ("Pause", "pause")]:
        mpris(name, method)
        expect(phone.wait("phone-media-action", action=action)[0], f"{method} reaches the phone")
    mpris(name, "SetPosition", GLib.Variant("(ox)", (data["mpris:trackid"], 120_000_000)))
    expect(phone.wait("phone-media-action", action="position", value=120_000)[0], "jumping to another place")
    # two in a row, before the phone has answered
    mpris(name, "Seek", GLib.Variant("(x)", (10_000_000,)))
    mpris(name, "Seek", GLib.Variant("(x)", (10_000_000,)))
    jumps = [(phone.wait("phone-media-action", action="position")[0] or {}).get("value", 0) for _ in range(2)]
    expect(130_000 <= jumps[0] < 133_000 and 140_000 <= jumps[1] < 145_000, f"several jumps add up {jumps}")
    mpris(name, "Seek", GLib.Variant("(x)", (-900_000_000,)))
    expect(phone.wait("phone-media-action", action="position", value=0)[0], "but never go beyond the beginning")
    expect(not any(p["name"] == "Test phone" for p in ((phone.wait("players", 0.5)[0] or {}).get("players") or [])), "the phone does not get itself as a player")
    phone.say("phone-media")
    expect(until(lambda: not names()), "nothing playing, no player")
    phone.say("phone-media", app="Podcasts", title="Episode 5", artist="", album="", length=0, position=0, playing=False, next=False, previous=False, seek=False)
    expect(until(names), "the next one comes back")

    # --- nothing flickers ---
    def say(playing, picture=PNG, title="Episode 6"):
        phone.say("phone-media", picture, app="Podcasts", title=title, artist="", album="", length=600_000, position=0, playing=playing, next=False, previous=False, seek=False)

    art = lambda: mpris(name, property="Metadata").get("mpris:artUrl")
    plays = lambda: mpris(name, property="PlaybackStatus") == "Playing"
    say(True)
    before = until(art)
    mpris(name, "PlayPause")
    expect(until(lambda: not plays(), 0.5), "a press on pause is seen at once")
    states = set()
    for playing in (True, False, True, False):
        say(playing)
        time.sleep(0.1)
        states.add(plays())
    expect(states == {False}, "whatever the app says until it has settled")
    time.sleep(1.2)
    say(True)
    expect(until(plays), "and afterwards it counts again")
    say(True, b"")
    phone.say("phone-media")
    time.sleep(0.3)
    expect(before and art() == before and os.path.exists(before.removeprefix("file://")), "neither the cover nor the player goes away for a moment")
    say(True, b"", "Episode 7")
    expect(until(lambda: art() is None), "the next piece does not keep the cover")
    pc.command("test-set", "phoneMedia", "false")
    expect(until(lambda: not names()), "switched off in the settings")


def players(pc, phone, desktop):
    def listed(condition):
        """The list of players once it looks like this; every change sends a new one."""
        def look():
            body = phone.wait("players", 0.2)[0]
            return body and condition(body["players"]) and body["players"]
        return until(look, 4)

    cover = os.path.join(pc.folder, "cover.png")
    open(cover, "wb").write(PNG)
    music = Player("music", "Music", title="Song", artist=["A", "B"], art="file://" + cover, length=200_000_000)
    found = listed(lambda p: len(p) == 1 and p[0]["title"] == "Song")
    expect(found and found[0]["artist"] == "A, B" and found[0]["length"] == 200_000 and found[0]["playing"] and found[0]["name"] == "Music", "a player of the PC appears on the phone")
    body, blob = phone.wait("cover")
    expect(found and body and body["art"] == found[0].get("art") and blob[:2] == b"\xff\xd8", "with its cover, as a small JPEG")

    video = Player("video", "Video", title="Film", playing=False)
    found = listed(lambda p: len(p) == 2)
    expect(found and [p["title"] for p in found] == ["Song", "Film"], "the one that plays comes first")
    phone.say("player", id="music", action="play-pause")
    phone.say("player", id="music", action="next")
    expect(until(lambda: music.calls == ["PlayPause", "Next"]), "buttons of the phone")
    phone.say("player", id="music", action="position", value=90_000)
    expect(until(lambda: music.calls[-1] == ("SetPosition", "/track/1", 90_000_000)), "and jumping")
    phone.say("player", id="music", action="skip", value=-10_000)
    phone.say("player", id="music", action="skip", value=10_000)
    expect(found[0]["skip"] and until(lambda: music.calls[-2:] == [("Seek", -10_000_000), ("Seek", 10_000_000)]), f"10 seconds back and forward {music.calls}")
    phone.say("player", id="nothing", action="next")
    music.change(PlaybackStatus="Paused")
    video.change(PlaybackStatus="Playing")
    expect(listed(lambda p: len(p) == 2 and p[0]["title"] == "Film" and p[0]["playing"] and not p[1]["playing"]), "changes arrive")
    video.leave()
    expect(listed(lambda p: len(p) == 1), "a player that ends disappears")
    film = Player("film", "Film", title="", artist=[], url="http://127.0.0.1:4000/secret/Movies/On%20the%20beach.mp4")
    found = listed(lambda p: len(p) == 2)
    expect(found and found[0]["title"] == "On the beach" and "url" not in found[0], "a video without a title has the name of its file, and an address of this PC stays here")
    film.leave()
    listed(lambda p: len(p) == 1)

    # --- nothing flickers ---
    def heard(seconds, name="Music"):
        """All that the phone gets about a player in this time: whether it plays, whether it waits, its cover, and the covers that come."""
        end, said = time.time() + seconds, []
        while time.time() < end:
            body = phone.wait("players", max(0.01, end - time.time()))[0]
            said += [(p["playing"], p.get("waiting", False), p.get("art")) for p in (body or {}).get("players", []) if p["name"] == name]
        return said

    music.change(PlaybackStatus="Playing")
    heard(1.2)
    music.change(PlaybackStatus="Paused")
    time.sleep(0.12)
    music.change(PlaybackStatus="Playing")
    said = heard(0.8)
    expect(said and all(plays for plays, *_ in said), f"a pause that is over at once is none {said}")
    music.change(PlaybackStatus="Paused")
    said = heard(0.8)
    expect(said and not said[-1][0], f"a real one arrives {said}")
    phone.say("player", id="music", action="play-pause")
    time.sleep(0.1)
    for status in ("Playing", "Paused", "Playing"):
        music.change(PlaybackStatus=status)
        time.sleep(0.1)
    said = heard(1.2)
    expect(said and all(plays for plays, *_ in said), f"after a press on play it plays {said}")
    phone.say("player", id="music", action="play-pause")
    time.sleep(0.1)
    for status in ("Paused", "Playing", "Paused"):
        music.change(PlaybackStatus=status)
        time.sleep(0.1)
    said = heard(1.2)
    expect(said and not any(plays for plays, *_ in said), f"and after a press on pause it does not {said}")
    phone.say("player", id="music", action="play-pause")
    said = heard(1.6)
    expect(said and said[0][:2] == (True, True) and not said[-1][0], f"a player that does nothing is shown as it is {said}")

    art = said[-1][2]
    while phone.wait("cover", 0.05)[0]:
        pass
    again = os.path.join(pc.folder, "cover-2.png")
    open(again, "wb").write(PNG)
    music.tell(art="file://" + again)
    time.sleep(0.2)
    music.tell(art=None)
    time.sleep(0.2)
    music.tell(art="file://" + again)
    said = heard(0.6)
    expect(said and {entry[2] for entry in said} == {art} and not phone.wait("cover", 0.1)[0], "the same cover stays, whatever its name is")
    subprocess.run(["magick", "-size", "40x40", "xc:red", again], check=True)
    music.tell(art="file://" + again)
    body, _ = phone.wait("cover")
    said = heard(0.6)
    expect(body and said and said[-1][2] == body["art"] != art, "another one in the same file is seen")
    music.tell(art=None, title="Without a cover")
    expect(heard(0.6)[-1][2] is None, "and none if the next piece has none")
    music.tell(art="file://" + cover, title="Song")

    # the integration of KDE calls it a pause when a film waits for the network
    page = "https://example.org/film"
    browser = Player("firefox.instance_1", "Mozilla Firefox", title="Film", url=page)
    double = Player("plasma-browser-integration", "Firefox", title="Film", url=page)
    double.tell(browser=os.getpid())
    said = heard(0.8, "Firefox")
    expect(said and said[-1][:2] == (True, False) and not heard(0.3, "Mozilla Firefox"), "a browser is there once")
    double.change(PlaybackStatus="Paused")
    said = heard(1.5, "Firefox")
    expect(said and all(entry[:2] == (True, True) for entry in said), f"a film that waits for the network still plays {said}")
    double.change(PlaybackStatus="Playing")
    said = heard(0.5, "Firefox")
    expect(said and all(entry[:2] == (True, False) for entry in said), f"and goes on {said}")
    double.change(PlaybackStatus="Paused")
    time.sleep(0.1)
    browser.change(PlaybackStatus="Paused")
    said = heard(0.8, "Firefox")
    expect(said and not said[-1][0], f"paused in the browser {said}")
    double.leave()
    browser.leave()
    listed(lambda p: len(p) == 1)

    late = Phone(phone.identity)
    body = late.wait("players")[0]
    expect(body and body["players"][0]["title"] == "Song" and late.wait("cover")[0], "a phone that comes later gets everything")


class Storage:
    """The storage of the phone, in a folder of the test. Speaks the protocol of the browse stream."""

    def __init__(self, folder):
        self.folder = folder
        self.questions = []
        self.trashed = []
        self.page = 1000     # as many photos are sent at once
        self.broken = set()  # paths that cannot be read
        self.slow = 0
        self.lies = []       # entries of a tree that a phone would never name
        self.blind = []      # folders it cannot look into
        self.keeps_time = True
        self.meddle = None   # called while a file is on its way

    def photos(self):
        """The latest first."""
        found = []
        for album in ("DCIM", "DCIM/Camera", "Pictures/Screenshots"):
            for name in os.listdir(f"{self.folder}/{album}") if os.path.isdir(f"{self.folder}/{album}") else []:
                if name.endswith((".png", ".jpg", ".mp4")):
                    video = name.endswith(".mp4")
                    found.append(self.entry(f"/storage/emulated/0/{album}/{name}") | {"video": video, "length": 65_400 if video else 0, "width": 40, "height": 30})
        return sorted(found, key=lambda e: -e["time"])

    def real(self, path):
        assert path.startswith("/storage/emulated/0")
        return self.folder + path.removeprefix("/storage/emulated/0")

    def entry(self, path):
        info = os.stat(self.real(path))
        folder = os.path.isdir(self.real(path))
        return {"name": os.path.basename(path), "path": path, "folder": folder, "size": 0 if folder else info.st_size, "time": int(info.st_mtime * 1000)}

    def serve(self, stream):
        body, _ = stream.receive()
        assert body["kind"] == "browse"
        stream.send({"ok": True})
        stream.socket.settimeout(60)
        try:
            while True:
                question, _ = stream.receive()
                self.questions.append(question["op"])
                self.answer(stream, question)
        except (ConnectionError, OSError):
            pass

    def answer(self, stream, q):
        path = q.get("path", "")
        try:
            if q["op"] == "roots":
                stream.send({"ok": True, "entries": [{"name": "Phone", "path": "/storage/emulated/0", "folder": True, "size": 0, "time": 0, "free": 5_000_000_000, "total": 9_000_000_000}]})
            elif q["op"] == "recent":
                stream.send({"ok": True, "entries": self.photos()[:q["count"]]})
            elif q["op"] == "albums":
                albums = {}
                for photo in self.photos():
                    name = photo["path"].split("/")[-2]
                    albums.setdefault(name, {"id": name, "name": name, "count": 0, "cover": photo["path"]})["count"] += 1
                stream.send({"ok": True, "entries": list(albums.values())})
            elif q["op"] == "photos":
                photos = [p for p in self.photos() if not q.get("album") or p["path"].split("/")[-2] == q["album"]]
                end = q["from"] + min(q["count"], self.page)
                stream.send({"ok": True, "entries": photos[q["from"]:end], "next": end, "more": end < len(photos), "count": len(photos)})
            elif q["op"] == "trash":
                self.trashed += q["paths"]
                for path in q["paths"]:
                    os.unlink(self.real(path))
                stream.send({"ok": True})
            elif q["op"] == "list":
                stream.send({"ok": True, "entries": [self.entry(f"{path}/{n}") for n in os.listdir(self.real(path)) if q.get("hidden") or not n.startswith(".")]})
            elif q["op"] == "stat":
                stream.send({"ok": True, "entry": self.entry(path)})
            elif q["op"] == "read":
                time.sleep(self.slow)
                if path in self.broken:
                    return stream.send({"ok": False, "error": "This file cannot be read"})
                data = open(self.real(path), "rb").read()
                part = data[q["offset"]:q["offset"] + q["length"]] if "length" in q else data[q["offset"]:]
                stream.send({"ok": True, "size": len(data), "length": len(part)})
                for at in range(0, len(part), 256 * 1024):
                    stream.write(part[at:at + 256 * 1024])
            elif q["op"] == "write":
                left, data = q["size"], b""
                while left:
                    piece = stream.read()
                    data, left = data + piece, left - len(piece)
                if self.meddle:
                    self.meddle()
                    self.meddle = None
                if "was" in q:
                    there = os.path.exists(self.real(path)) and self.entry(path)
                    if (q["was"]["size"] < 0) == bool(there) or there and (there["size"], there["time"]) != (q["was"]["size"], q["was"]["time"]):
                        return stream.send({"ok": False, "error": "The file has changed", "changed": True})
                if path in self.broken:
                    return stream.send({"ok": False, "error": "This file could not be saved"})
                open(self.real(path), "wb").write(data)
                if q.get("time") and self.keeps_time:
                    os.utime(self.real(path), (q["time"] / 1000,) * 2)
                stream.send({"ok": True, "time": self.entry(path)["time"]})
            elif q["op"] == "mkdir":
                os.makedirs(self.real(path), exist_ok=True) if q.get("parents") else os.mkdir(self.real(path))
                stream.send({"ok": True})
            elif q["op"] == "tree":
                top, found = self.real(path), []
                if not os.path.isdir(top):
                    return stream.send({"ok": False, "missing": True, "error": "Not found"})
                for folder, _, names in os.walk(top):
                    for name in names:
                        info = os.stat(os.path.join(folder, name))
                        if q["hidden"] or not name.startswith("."):
                            found.append({"name": os.path.relpath(os.path.join(folder, name), top), "size": info.st_size, "time": int(info.st_mtime * 1000)})
                found = sorted(found, key=lambda e: e["name"]) + self.lies
                end = q["from"] + min(q["count"], self.page)
                stream.send({"ok": True, "entries": found[q["from"]:end], "blind": self.blind, "next": end, "more": end < len(found)})
            elif q["op"] == "sum":
                stream.send({"ok": True, "sum": hashlib.sha256(open(self.real(path), "rb").read()).hexdigest()})
            elif q["op"] == "discard":
                if self.entry(path)["size"] != q["size"] or self.entry(path)["time"] != q["time"]:
                    return stream.send({"ok": False, "error": "The file has changed", "changed": True})
                self.trashed.append(path)
                os.unlink(self.real(path))
                stream.send({"ok": True})
            elif q["op"] == "delete":
                subprocess.run(["rm", "-r", self.real(path)], check=True)
                stream.send({"ok": True})
            elif q["op"] == "move":
                os.rename(self.real(path), self.real(q["to"]))
                stream.send({"ok": True})
            elif q["op"] == "copy":
                subprocess.run(["cp", "-r", self.real(path), self.real(q["to"])], check=True)
                stream.send({"ok": True})
            elif q["op"] == "thumb":
                stream.send({"ok": True}, PNG)
        except OSError as error:
            stream.send({"ok": False, "error": error.strerror})


def storage(pc, phone):
    folder = os.path.join(pc.folder, "phone")
    os.makedirs(folder + "/DCIM")
    os.makedirs(folder + "/Music/Album 10")
    os.makedirs(folder + "/Music/Album 9")
    open(folder + "/DCIM/one.png", "wb").write(PNG)
    open(folder + "/Music/Album 9/song.ogg", "wb").write(b"song" * 200_000)
    open(folder + "/list.txt", "w").write("milk")
    open(folder + "/.hidden", "w").write("x")
    disk = Storage(folder)
    phone.streams.extend([disk.serve] * 40)
    return disk, folder


def phone_files(pc, phone, desktop):
    root = "/storage/emulated/0"
    disk, folder = storage(pc, phone)

    def names():
        return [e["name"] for e in pc.read("files", "entries") or []]

    pc.call("files", "begin")
    expect(until(lambda: names() == ["DCIM", "Music", "list.txt"]), f"the storage of the phone, folders first: {names()}")
    expect(pc.read("files", "places")[0]["free"].endswith("free"), "with the space that is left")
    pc.call("files", "open", root + "/Music")
    expect(until(lambda: names() == ["Album 9", "Album 10"]), "numbers are sorted as numbers")
    expect([t["name"] for t in pc.read("files", "trail")] == ["Phone", "Music"], "the way back")
    pc.call("files", "open", root + "/DCIM")
    expect(until(lambda: names() == ["one.png"]) and pc.read("files", "entries")[0]["thumb"].startswith("image://phone/"), "photos have small pictures")
    pc.call("files", "open", root + "/Gone")
    expect(until(lambda: pc.read("files", "error")), "a folder that does not exist says so")

    pc.call("files", "open", root)
    until(names)

    # --- a right click: on an entry its own menu, and everywhere else the one of the place. DCIM and Music stand above list.txt
    picture = os.path.join(pc.folder, "files.png")

    def clicked(x, y):
        pc.command("test-shot", "files", picture, "1080", "720")  # also closes what is still open
        until(lambda: pc.read("page", "menuOf") == "")
        pc.command("test-mouse", "right", str(x), str(y))
        return until(lambda: pc.read("page", "menuOf"), 1)

    found = [clicked(330, y) for y in (140, 208, 260, 320, 380, 440, 500, 560, 620, 680)]
    expect(found[:2] == [root + "/DCIM", root + "/list.txt"], f"the menu of an entry: {found[:2]}")
    expect(found[2:] == [root] * 8, f"and the one of the place below them: {found[2:]}")
    pc.command("window")

    pc.call("files", "newFolder", "New")
    expect(until(lambda: "New" in names()) and os.path.isdir(folder + "/New"), "a new folder")
    pc.call("files", "rename", root + "/New", "Newer")
    expect(until(lambda: "Newer" in names() and "New" not in names()), "gets another name")
    pc.call("files", "remove", [root + "/Newer"])
    expect(until(lambda: "Newer" not in names()) and not os.path.exists(folder + "/Newer"), "and is deleted")

    pc.call("files", "fetch", [root + "/Music", root + "/list.txt"])
    expect(until(lambda: os.path.exists(pc.downloads + "/list.txt"), 6), "a folder and a file are fetched")
    song = pc.downloads + "/Music/Album 9/song.ogg"
    expect(os.path.exists(song) and open(song, "rb").read() == b"song" * 200_000, "with everything below")
    expect(until(lambda: desktop.notifications.find("2 files received")), "and announced like files the phone has sent")
    pc.call("files", "openFile", root + "/list.txt")
    expect(pc.noted("open file://") and any("list.txt" in line for line in pc.lines()), "a file opens in its program")

    os.makedirs(pc.folder + "/up/deep")
    open(pc.folder + "/up/deep/x.txt", "w").write("X")
    open(pc.folder + "/list.txt", "w").write("another")
    pc.call("files", "open", root)
    until(lambda: "list.txt" in names())
    pc.call("files", "upload", [pc.folder + "/up", pc.folder + "/list.txt"])
    expect(until(lambda: os.path.exists(folder + "/list (2).txt"), 6), "nothing on the phone is overwritten")
    expect(open(folder + "/list.txt").read() == "milk" and open(folder + "/up/deep/x.txt").read() == "X", "folders are uploaded")
    expect(until(lambda: "up" in names()), "the page shows them")
    expect(disk.questions.count("roots") == 1, "the storage is only asked for once")


def library(folder, name, when, content=PNG):
    """A picture in the storage of the phone, taken at some time like "2025-03-09 12:00"."""
    path = f"{folder}/{name}"
    os.makedirs(os.path.dirname(path), exist_ok=True)
    open(path, "wb").write(content)
    os.utime(path, (time.mktime(time.strptime(when, "%Y-%m-%d %H:%M")),) * 2)
    return "/storage/emulated/0/" + name


def photos(pc, phone, desktop):
    disk, folder = storage(pc, phone)
    subprocess.run(["rm", "-r", folder + "/DCIM"], check=True)
    disk.page = 4
    taken = [library(folder, f"DCIM/Camera/a{i}.jpg", f"2025-03-{i + 10} 12:00", PNG + bytes([i])) for i in range(6)]
    film = library(folder, "DCIM/Camera/film.mp4", "2025-04-01 08:30", b"film" * 50_000)
    shot = library(folder, "Pictures/Screenshots/s.png", "2025-04-02 09:00")

    def shown():
        return [p["name"] for p in pc.read("photos", "photos") or []]

    pc.call("photos", "watch", True)
    expect(until(lambda: shown() == ["s.png", "film.mp4", "a5.jpg", "a4.jpg"]), f"the latest photos first: {shown()}")
    albums = pc.read("photos", "albums")
    expect([(a["name"], a["count"]) for a in albums] == [("All", 8), ("Screenshots", 1), ("Camera", 7)], "all of them, and the albums")
    one = pc.read("photos", "photos")[1]
    expect(one["video"] and one["length"] == "1:05" and one["day"] and one["thumb"].startswith("image://phone/"), "a video says how long it is")
    expect(pc.read("photos", "more") is True, "there are more")
    pc.call("photos", "loadMore")
    pc.call("photos", "loadMore")
    expect(until(lambda: len(shown()) == 8) and pc.read("photos", "more") is False and len(set(shown())) == 8, "which are loaded once")
    pc.call("photos", "choose", "Screenshots")
    expect(until(lambda: shown() == ["s.png"]), "one album")

    pc.call("photos", "copy", shot)
    expect(pc.noted("copy image/png "), "a picture goes to the clipboard")
    expect(any("copy text/uri-list file://" in line and "s.png" in line for line in pc.lines()), "also as a file")
    pc.call("photos", "choose", "")
    until(lambda: "a0.jpg" in shown() or pc.call("photos", "loadMore"))
    pc.call("photos", "move", [taken[0]])
    expect(until(lambda: disk.trashed == [taken[0]], 6) and open(pc.downloads + "/a0.jpg", "rb").read() == PNG + b"\0", "moved here, and into the trash there")
    disk.broken.add(taken[1])
    pc.call("photos", "move", [taken[1]])
    time.sleep(1)
    expect(taken[1] not in disk.trashed and os.path.exists(folder + "/DCIM/Camera/a1.jpg"), "but not if it did not arrive")
    disk.broken.clear()
    pc.call("photos", "remove", [taken[1]])
    expect(until(lambda: taken[1] in disk.trashed) and until(lambda: "a1.jpg" not in shown()), "deleted ones go into the trash")

    # a new one
    pc.command("test-set", "showNewPhotos", "true")
    new = library(folder, "Pictures/Screenshots/new.png", time.strftime("%Y-%m-%d %H:%M"))
    phone.say("photos-changed", new=[p for p in disk.photos() if p["path"] == new][0] | {"screenshot": True})
    expect(until(lambda: desktop.notifications.find("New screenshot")), "a new screenshot is announced")
    expect(until(lambda: shown()[:1] == ["new.png"]), "and on the page")
    expect(pc.read("photos", "photos")[0]["day"] == "Today", "among those of today")
    desktop.notifications.press(desktop.notifications.find("New screenshot"), "save")
    expect(until(lambda: os.path.exists(pc.downloads + "/new.png")), "its button saves it")
    pc.command("test-set", "showNewPhotos", "false")
    pc.command("test-set", "copyScreenshots", "true")
    phone.say("photos-changed", new=[p for p in disk.photos() if p["path"] == new][0] | {"screenshot": True})
    expect(until(lambda: any("copy text/uri-list" in line and "new.png" in line for line in pc.lines())), "or it is on the clipboard at once")
    time.sleep(0.5)
    expect(sum("New screenshot" in n["title"] for n in desktop.notifications.history) == 1, "without a pop-up if nobody wants one")


def notes(pc, phone, desktop):
    now = int(time.time() * 1000)

    def told(to=phone, seconds=2):
        """What the PC says about its notes, in one go."""
        body = to.wait("notes", seconds)[0]
        return {n["id"]: n for n in body["notes"]} if body else {}

    def texts():
        return [n["text"] for n in pc.read("notes", "list")]

    pc.call("notes", "add", "Bread", "amber")
    there = told()
    expect(len(there) == 1 and list(there.values())[0]["text"] == "Bread" and list(there.values())[0]["hue"] == "amber", "a new note reaches the phone")
    key = next(iter(there))
    expect(pc.call("notes", "add", "  \n ", "amber") and texts() == ["Bread"], "an empty one is not kept")
    phone.say("notes", notes=[{"id": "p1", "text": "Trip\n- [ ] Tent\n- [x] Map", "hue": "moss", "pinned": True, "made": now - 5000, "time": now - 4000}, {"id": "p2", "text": "Later", "hue": "blue", "made": now + 200, "time": now + 200}])
    until(lambda: len(texts()) == 3)
    list_ = pc.read("notes", "list")
    expect([n["id"] for n in list_] == ["p1", "p2", key], "the pinned one first, then the latest")
    expect([(l["text"], l["check"], l["done"]) for l in list_[0]["lines"]] == [("Trip", False, False), ("Tent", True, False), ("Map", True, True)], "lines to tick off")
    expect(told(seconds=0.3) == {}, "nobody hears what he has said himself")
    pc.call("notes", "tick", "p1", 1)
    expect(told().get("p1", {}).get("text") == "Trip\n- [x] Tent\n- [x] Map", "a tick on the PC reaches the phone")
    pc.call("notes", "tick", "p1", 0)
    pc.call("notes", "tick", "p1", 9)
    expect(told(seconds=0.3) == {}, "an ordinary line has no box")
    phone.say("notes", notes=[{"id": "p1", "text": "Old", "made": now - 5000, "time": now - 1000}])
    phone.say("notes", notes=[{"id": key, "text": "Bread and butter", "hue": "amber", "made": now, "time": now + 30_000}])
    expect(until(lambda: "Bread and butter" in texts()) and "Old" not in texts(), "the last change wins")
    pc.call("notes", "write", key, "Bread and honey")
    changed = told().get(key)
    expect(changed and changed["text"] == "Bread and honey" and changed["time"] > now + 30_000, "a change after that wins, even with a clock that is behind")

    # without a connection
    phone.close()
    until(lambda: not pc.read("phone", "connected"))
    pc.call("notes", "remove", "p2")
    pc.call("notes", "paint", "p1", "rose")
    expect(len(texts()) == 2, "a deleted one is gone")
    expect(pc.stop() == 0 and oct(os.stat(pc.folder + "/notes.json").st_mode)[-3:] == "600", "only the user can read them")
    pc.start()
    until(lambda: pc.read("notes", "list"), 5)
    phone = Phone(phone.identity)
    all_ = told(phone)
    expect(set(all_) == {"p1", "p2", key} and all_["p2"].get("gone") and "text" not in all_["p2"] and all_["p1"]["hue"] == "rose", "with the connection, the phone hears everything")
    phone.say("notes", notes=[{"id": "p2", "text": "Later", "hue": "blue", "made": now, "time": now + 100}])
    expect(not until(lambda: "Later" in texts(), 0.4), "what was deleted stays deleted")

    # two phones
    pc.command("test-shot", "notes", os.path.join(pc.folder, "x.png"), "900", "600")
    pc.call("app", "openPairing")
    other = Phone(pair())
    expect(pc.read("app", "page") == "notes", "only the first phone is greeted")
    expect(set(told(other)) >= {"p1", key}, "another phone gets all of them")
    until(lambda: len(pc.read("notes", "list")) == 2)
    other.say("notes", notes=[{"id": "q", "text": "From the other phone", "hue": "violet", "made": now, "time": now}])
    expect(told(phone).get("q", {}).get("text") == "From the other phone", "what one phone writes reaches the other one")
    many = [{"id": f"m{i}", "text": f"Note {i}", "hue": "blue", "made": now - i, "time": now - i} for i in range(1200)]
    for i in range(0, 1200, 100):
        other.say("notes", notes=many[i:i + 100])
    expect(until(lambda: len(texts()) >= 990, 4) and len(texts()) <= 1000, f"at most a thousand: {len(texts())}")
    other.say("notes", notes=[None, 5, {"id": 7}, {"id": "", "text": "x", "time": 5}, {"id": "z" * 100, "time": 5}, {"id": "bad"}])
    other.say("notes", notes="none")
    other.say("notes")
    pc.call("notes", "remove", "q")
    pc.call("notes", "restore")
    expect("From the other phone" in texts(), "Undo brings the last one back")
    other.close()


def rules(pc, phone, desktop):
    notes = desktop.notifications

    def happened(what):
        return sum(what in line for line in pc.lines())

    def rule(when, act, **more):
        pc.call("rules", "save", "", {"when": when, "act": act, **more})
        return pc.read("rules", "list")[-1]["id"]

    phone.say("controls", state={"ringer": "normal", "dnd": False}, can={"ringer": "yes", "dnd": "yes"})
    away = rule("away", "lock", amount=3)
    # a minute lasts a tenth of a second here
    phone.close()
    until(lambda: not pc.read("phone", "connected"))
    time.sleep(0.1)
    expect(happened("power lock") == 0, "not at once")
    phone = Phone(phone.identity)
    expect(not until(lambda: happened("power lock"), 0.6), "whoever comes back in time is not locked out")
    phone.close()
    expect(until(lambda: happened("power lock") == 1), "the PC is locked when the phone is away")
    phone = Phone(phone.identity)
    phone.wait("hello")
    expect(pc.read("rules", "list")[0].get("last"), "and the page says when")
    pc.call("rules", "turn", away, False)
    phone.close()
    until(lambda: not pc.read("phone", "connected"))
    expect(not until(lambda: happened("power lock") == 2, 0.6), "not when the rule is switched off")
    phone = Phone(phone.identity)
    phone.wait("hello")
    phone.say("controls", state={"ringer": "normal", "dnd": False}, can={"ringer": "yes", "dnd": "yes"})
    pc.call("rules", "remove", away)

    # the battery
    rule("battery", "message", amount=20, value="Charge the phone")
    rule("full", "mute", amount=80)
    rule("plugged", "ringer", value="silent")
    for level, charging in ((22, False), (20, False), (19, False), (21, False), (20, False)):
        phone.say("battery", level=level, charging=charging)
    expect(until(lambda: notes.find("Charge the phone")), "a message when the battery is low")
    time.sleep(0.2)
    expect(sum(n["title"] == "Charge the phone" for n in notes.history) == 1, "only once")
    phone.say("battery", level=20, charging=True)
    message = phone.wait("control")[0]
    expect(message and message["what"] == "ringer" and message["value"] == "silent", "the ringer of the phone")
    for level in (79, 80, 81, 100):
        phone.say("battery", level=level, charging=True)
    phone.say("battery", level=99, charging=False)
    phone.say("battery", level=19, charging=False)
    expect(until(lambda: sum(n["title"] == "Charge the phone" for n in notes.history) == 2) and happened("mute") == 1, "after charging, everything counts anew")
    phone.say("battery", level=-1, charging=False)

    # calls and notifications
    music = Player("one", "One", playing=True)
    until(lambda: phone.wait("players", 0.3)[0], 3)
    pc.command("test-set", "pauseOnCall", "false")
    pc.call("commands", "save", "", {"name": "Mark", "command": "touch " + pc.folder + "/mark", "ask": False})
    mark = pc.read("settings", "commands")[0]["id"]
    rule("notification", "command", app="Doorbell", words="ring", value=mark)
    rule("notification", "pause", words="dinner")
    say = lambda key, app, title, text="", **more: phone.say("notification", key=key, package="x", app=app, time=1, title=title, text=text, **more)
    say("1", "Doorbell", "Somebody rings", known=True)
    say("2", "Doorbell", "Battery low")
    say("3", "Chat", "Anna", "It rings")
    expect(not until(lambda: os.path.exists(pc.folder + "/mark"), 0.5), "only the right app with the right words, and nothing from before")
    say("4", "doorbell", "Front door", "Somebody RINGS")
    expect(until(lambda: os.path.exists(pc.folder + "/mark")), "a command runs")
    until(lambda: not (pc.read("commands", "here") or {}).get(mark, {}).get("running"))
    os.remove(pc.folder + "/mark")
    say("4", "doorbell", "Front door", "Somebody RINGS")
    expect(not until(lambda: os.path.exists(pc.folder + "/mark"), 0.4), "an update that says the same is not a new one")
    say("5", "Chat", "Anna", "Dinner is ready")
    expect(until(lambda: "Pause" in music.calls), "the music pauses")
    rule("call", "screen-off")
    phone.say("call", state="ringing", number="1", name="Anna")
    phone.say("call", state="talking", number="1", name="Anna")
    phone.say("call", state="over", number="1", name="Anna")
    expect(until(lambda: happened("power screen-off") == 1), "a call turns off the screen")

    # the other way round
    rule("locked", "ringer", value="normal")
    rule("unlocked", "dnd", value="on")
    phone.arrived.clear()
    for locked in (True, False):
        bus().emit_signal(None, "/ScreenSaver", "org.freedesktop.ScreenSaver", "ActiveChanged", GLib.Variant("(b)", (locked,)))
    expect(phone.wait("control", what="ringer", value="normal")[0], "locking the PC turns on the sound of the phone")
    expect(phone.wait("control", what="dnd", value=True)[0], "and unlocking it do not disturb")

    # nothing that is not offered can be done, whatever is in the file
    for act in ("unlock", "shutdown", "restart", "format", ""):
        rule("unplugged", act)
    rule("unplugged", "command", value="gone")
    rule("unplugged", "sleep")
    phone.say("battery", level=50, charging=True)
    phone.say("battery", level=50, charging=False)
    expect(until(lambda: happened("power sleep") == 1), "sleep")
    expect(not any(happened("power " + act) for act in ("unlock", "shutdown", "restart", "format")), "but nothing that could open or end the PC")
    pc.command("test-shot", "commands/rules", pc.folder + "/rules.png", "900", "700")


def asked_pictures(pc, phone, desktop):
    def news():
        return pc.read("transfers", "news")

    def copied():
        return sum("copy image/png " in line for line in pc.lines())

    # nobody has asked: a phone cannot put pictures on the clipboard by itself
    upload(phone, [("Photo_0.png", PNG)], asked=True)
    until(lambda: desktop.notifications.find("Photo_0.png"))
    time.sleep(0.5)
    expect(copied() == 0, "a photo nobody has asked for stays off the clipboard")

    pc.call("transfers", "ask", "photo")
    expect(phone.wait("ask-picture", what="photo")[0], "the phone is asked for a photo")
    phone.say("picture-asked", how="open")
    expect(until(lambda: "camera is open" in news()), "the page says that the camera is open")
    phone.say("picture-asked", how="waiting")
    expect(until(lambda: "Tap the notification" in news()), "or that the phone waits for a tap")
    upload(phone, [("Photo_1.png", PNG)], asked=True)
    expect(until(lambda: copied() == 1), "the photo goes to the clipboard")
    expect(os.path.exists(os.path.join(pc.downloads, "Photo_1.png")) and until(lambda: "on the clipboard" in news()), "and lies in the folder for downloads as always")
    upload(phone, [("Photo_2.png", PNG)], asked=True)
    until(lambda: desktop.notifications.find("Photo_2.png"))
    time.sleep(0.5)
    expect(copied() == 1, "the question was only for one photo")

    pc.call("transfers", "ask", "scan")
    expect(phone.wait("ask-picture", what="scan")[0], "the phone is asked for a scan")
    upload(phone, [("something else.png", PNG)])
    until(lambda: desktop.notifications.find("something else.png"))
    upload(phone, [("Scan_1.pdf", b"%PDF-1.4")], asked=True)
    expect(until(lambda: desktop.notifications.find("Scan_1.pdf")), "a document arrives like every file")
    time.sleep(0.5)
    expect(copied() == 1, "neither this nor what came in between goes to the clipboard")

    phone.say("picture-asked", how="off")
    expect(until(lambda: "switched off" in news()), "a phone that does not allow it says so")


def waiting(pc, phone, desktop):
    arrived = []

    def take(stream, cut=0):
        """What the phone does with files. With `cut` the connection breaks after so many bytes."""
        request, got = stream.receive()[0], {}
        if request["kind"] != "files":
            # the first page wants to show the latest photos
            again.streams.insert(0, functools.partial(take, cut=cut))
            return stream.send({"ok": False, "error": "Not now"})
        for file in request["files"]:
            data = b""
            while len(data) < file["size"]:
                data += stream.read()
                if cut and len(data) >= cut:
                    stream.close()
                    arrived.append((request["again"], None))
                    return
            got[file["name"]] = data
        arrived.append((request["again"], got))
        stream.send({"ok": True})

    def states():
        return [(t["title"], t["state"], t["detail"]) for t in pc.read("transfers", "list")]

    os.makedirs(pc.folder + "/trip")
    for name, size in (("one.txt", 10), ("trip/a.bin", 700_000), ("trip/b.txt", 3)):
        with open(f"{pc.folder}/{name}", "wb") as file:
            file.write(os.urandom(size))
    phone.close()
    until(lambda: not pc.read("phone", "connected"))
    expect(pc.command("send", "one.txt")[0] == 0 and pc.command("send", "trip")[0] == 0 and pc.command("open", "https://example.org/a/b")[0] == 0 and pc.command("text", "hello", "you")[0] == 0, "everything can be sent while the phone is away")
    expect(states() == [(name, "waiting", "Waits for Test phone") for name in ("hello you", "https://example.org/a/b", "trip", "one.txt")], f"and waits: {states()}")
    note = desktop.notifications.find("Test phone is not there")
    expect(note and "hello you is sent as soon as it is back" in note["body"], "a notification says so")
    desktop.notifications.press(note, "cancel")
    expect(until(lambda: len(states()) == 3), "from there it can be called back")
    expect(pc.command("ring")[0] == 1, "ringing cannot wait")
    pc.stop()
    kept = glob.glob(pc.folder + "/waiting-*.json")
    expect(len(kept) == 1 and os.stat(kept[0]).st_mode & 0o777 == 0o600, "what waits is written down")
    pc.start()
    until(lambda: pc.read("app", "page") is not None, 5)
    expect([s[1] for s in states()] == ["waiting"] * 3, "and still there after a restart")
    pc.command("test-shot", "overview", pc.folder + "/away.png", "900", "800")

    again = Phone(phone.identity)
    again.streams += [take, take]
    expect(until(lambda: len(arrived) == 2, 6), "when the phone is back, it all comes")
    expect(len(arrived[0][1]["one.txt"]) == 10 and sorted(arrived[1][1]) == ["trip/a.bin", "trip/b.txt"] and again.wait("link")[0]["url"] == "https://example.org/a/b", "in the right order")
    expect(until(lambda: [s[1] for s in states()] == ["done"] * 3) and not glob.glob(pc.folder + "/waiting-*.json"), f"and nothing waits any more: {states()}")

    # lost in the middle
    arrived.clear()
    again.streams += [functools.partial(take, cut=300_000), take]
    pc.command("send", "trip")
    expect(until(lambda: len(arrived) == 2, 9) and arrived[0] == (False, None) and arrived[1][0] is True and len(arrived[1][1]["trip/a.bin"]) == 700_000, "a file that was cut off is sent once more")
    expect(until(lambda: states()[0][1] == "done"), "and then it is there")
    again.streams += [lambda stream: (stream.receive(), stream.send({"ok": False, "error": "The phone is full"}))]
    pc.command("send", "one.txt")
    expect(until(lambda: states()[0][1:] == ("failed", "The phone is full")), "if the phone says no, it is not asked again")

    # the other way round: what has arrived already does not get a second copy
    files = [("trip/x.txt", b"xx"), ("trip/y.txt", b"yy"), ("single.txt", b"s")]
    upload(again, files)
    upload(again, files, again=True)
    expect(sorted(os.listdir(pc.downloads)) == ["single.txt", "trip"] and sorted(os.listdir(pc.downloads + "/trip")) == ["x.txt", "y.txt"], f"the same files once more after a lost connection: {os.listdir(pc.downloads)}")
    upload(again, [("trip/x.txt", b"other"), ("single.txt", b"S")], again=True)
    expect(sorted(os.listdir(pc.downloads)) == ["single (2).txt", "single.txt", "trip"] and sorted(os.listdir(pc.downloads + "/trip")) == ["x (2).txt", "x.txt", "y.txt"], "but what is different stays")
    upload(again, files)
    expect(sorted(os.listdir(pc.downloads)) == ["single (2).txt", "single (3).txt", "single.txt", "trip", "trip (2)"], "and what is sent twice on purpose is there twice")

    # the network is away for a while: the phone comes back, but its old connections say nothing any more
    half = Connection(phone.identity)
    half.send({"kind": "files", "files": [{"name": "half.bin", "size": 20, "time": 0}]})
    half.write(b"0123456789")
    expect(until(lambda: os.path.exists(pc.downloads + "/half.bin.part")), "half a file")
    stalled = []
    again.streams += [lambda stream: (stream.receive(), stalled.append(stream)), take]
    with open(pc.folder + "/large.bin", "wb") as file:
        file.truncate(30_000_000)
    arrived.clear()
    pc.command("send", "large.bin")
    time.sleep(4.5)
    expect(len(stalled) == 1 and not arrived, "and one that nobody takes")
    before, again = again, Phone(phone.identity)
    again.streams += [take, take]
    expect(until(lambda: not os.path.exists(pc.downloads + "/half.bin.part")), "what is stuck ends as soon as the phone is back")
    halves = lambda: [s[1] for s in states() if s[0] == "half.bin"]
    expect(until(lambda: halves() == ["failed"]) and until(lambda: desktop.notifications.find("half.bin was not transferred")), "it is said that the file is not there")
    upload(again, [("half.bin", bytes(20))], again=True)
    expect(until(lambda: halves() == ["done"]) and until(lambda: not desktop.notifications.find("half.bin was not transferred")), "and no longer once it is")
    expect(os.path.getsize(pc.downloads + "/half.bin") == 20 and not glob.glob(pc.downloads + "/half (*"), "and the file gets the name it should have")
    expect(until(lambda: len(arrived) == 1, 9) and arrived[0][0] is True and len(arrived[0][1]["large.bin"]) == 30_000_000, "the other one is sent once more at once")
    before.close()

    # too late, or not wanted at all
    again.close()
    until(lambda: not pc.read("phone", "connected"))
    pc.command("text", "late")
    kept = glob.glob(pc.folder + "/waiting-*.json")[0]
    pc.stop()
    with open(kept) as file:
        old = json.load(file)
    old[0]["since"] -= 25 * 3_600_000
    with open(kept, "w") as file:
        json.dump(old, file)
    pc.start()
    until(lambda: pc.read("app", "page") is not None, 5)
    waits = lambda: [s for s in states() if s[1] == "waiting"]
    expect(until(lambda: waits() == [], 4) and desktop.notifications.find("late was not sent"), "after a day it is given up, and that is said")
    # what has come and gone is still listed after a restart, but no text and no link
    listed = states()
    expect(listed and all(s[1] == "done" for s in listed) and any(s[0] == "one.txt" and s[2].startswith("Sent, 10 bytes, ") for s in listed) and any(s[2].startswith("Received") for s in listed), f"the list survives a restart: {listed}")
    written = glob.glob(pc.folder + "/transfers-*.json")
    expect(len(written) == 1 and os.stat(written[0]).st_mode & 0o777 == 0o600 and "example.org" not in open(written[0]).read(), "it is written down for this user only, without texts and links")
    pc.command("test-set", "waitFor", "0")
    code, text = pc.command("text", "never")
    expect(code == 1 and "not connected" in text and waits() == [], "it can be switched off")
    pc.command("test-set", "waitFor", "24")
    pc.command("text", "for nobody")
    pc.call("app", "forget", pc.read("phone", "id"))
    expect(not glob.glob(pc.folder + "/waiting-*.json") and not glob.glob(pc.folder + "/transfers-*.json"), "a phone that was removed leaves nothing behind")


def web_share(pc, phone, desktop):
    folder = os.path.join(pc.folder, "things")
    os.makedirs(folder + "/trip/day one")
    big = os.urandom(3_000_000)
    odd = "Grüße \"x\" & <b>.txt"
    for name, data in (("photo.png", PNG), ("film.mp4", big), (odd, b"hello"), ("trip/a.txt", b"A" * 1000), ("trip/day one/ß.txt", b""), ("trip/large.bin", os.urandom(9_000_000))):
        with open(f"{folder}/{name}", "wb") as file:
            file.write(data)

    def ask(verb, path, body=None, **headers):
        line = http.client.HTTPConnection("127.0.0.1", channel.PORT, timeout=20)
        line.request(verb, path, body, {k.replace("_", "-"): v for k, v in headers.items()})
        answer = line.getresponse()
        data = answer.read()
        line.close()
        return answer.status, data, answer.headers

    expect(ask("GET", "/")[0] == 404, "without sharing there is nothing")
    code, _ = pc.command("share", f"{folder}/photo.png", f"{folder}/film.mp4", f"{folder}/{odd}", f"{folder}/trip")
    expect(code == 0 and pc.read("web", "on") and pc.read("app", "page") == "share", "the command line shares files and shows the code")
    link = pc.read("web", "link")
    root = "/" + link.split("/", 3)[3]
    expect(link.startswith("http://") and len(root) == 24 and root.endswith("/"), f"the link has a long secret: {len(root)}")
    expect(pc.command("share", "nothing.txt")[0] == 1, "a file that does not exist is refused")

    status, body, headers = ask("GET", root)
    text = body.decode()
    expect(status == 200 and "photo.png" in text and "&lt;b&gt;.txt" in text and "<b>.txt" not in text and "default-src 'none'" in headers["Content-Security-Policy"], "the page shows the files, and names cannot do any harm")
    expect("{{" not in text and "Download everything" in text and "Choose files" not in text, "and is complete")
    for wrong in ("/", "/x/", root[:-2] + "x/", root[:12] + "/", root + "file/99/x", root + "file/1x/../../etc/passwd", root + "../../etc/passwd", root + "font/1"):
        expect(ask("GET", wrong)[0] == 404, f"nothing at …{wrong[-14:]}")
    expect(ask("GET", root[:-1])[0] == 301, "the slash at the end is not needed")
    links = {m[1]: m[0] for m in re.findall(r'href="(file/\d+/([^"]+))"', text)}
    status, data, headers = ask("GET", root + links["film.mp4"])
    expect(status == 200 and data == big and headers["Content-Type"] == "video/mp4" and headers["Content-Disposition"].startswith("attachment"), "a file arrives as it is")
    status, data, headers = ask("GET", root + links["film.mp4"], Range="bytes=1000000-")
    expect(status == 206 and data == big[1000000:] and headers["Content-Range"] == "bytes 1000000-2999999/3000000", "an interrupted download goes on")
    expect(ask("GET", root + links["film.mp4"], Range="bytes=-10")[1] == big[-10:] and ask("GET", root + links["film.mp4"], Range="bytes=5-9")[1] == big[5:10] and ask("GET", root + links["film.mp4"], Range="bytes=3000000-")[0] == 416, "in every way")
    expect(ask("HEAD", root + links["film.mp4"])[1] == b"" and ask("HEAD", root + links["film.mp4"])[2]["Content-Length"] == "3000000", "or only its length")
    name = next(k for k in links if k.startswith("Gr"))
    status, data, headers = ask("GET", root + links[name])
    expect(status == 200 and data == b"hello" and "filename*=UTF-8''Gr%C3%BC%C3%9Fe" in headers["Content-Disposition"], "umlauts in names")
    small = ask("GET", root + "small/1")
    expect(small[0] == 200 and small[1][:2] == b"\xff\xd8", "pictures have a small picture")

    def unpack(data):
        import io
        import zipfile
        with zipfile.ZipFile(io.BytesIO(data)) as packed:
            return packed.testzip(), {i.filename: packed.read(i) for i in packed.infolist()}
    status, data, headers = ask("GET", root + links["trip.zip"])
    broken, inside = unpack(data)
    expect(status == 200 and len(data) == int(headers["Content-Length"]) and broken is None and sorted(inside) == ["trip/a.txt", "trip/day one/ß.txt", "trip/large.bin"] and len(inside["trip/large.bin"]) == 9_000_000, f"a folder comes as a ZIP: {sorted(inside)}")
    broken, inside = unpack(ask("GET", root + "all")[1])
    expect(broken is None and len(inside) == 6 and inside["film.mp4"] == big and odd in inside, "and everything at once as well")
    with open(pc.folder + "/x.zip", "wb") as file:
        file.write(ask("GET", root + "all")[1])
    tested = subprocess.run(["bsdtar", "-tf", pc.folder + "/x.zip"], capture_output=True, text=True)
    expect(tested.returncode == 0 and "trip/large.bin" in tested.stdout, "another program can read it too")
    visits = pc.read("web", "visits")
    expect(any(v["name"] == "film.mp4" and v["state"] == "done" and "Another device" in v["detail"] for v in visits), "the PC shows what was taken")

    # sending
    expect(ask("POST", root + "up?name=a.txt", b"x")[0] == 403 and not os.path.exists(pc.downloads + "/a.txt"), "nobody can send anything that was not allowed")
    before = json.loads(ask("GET", root + "state")[1])["version"]
    pc.call("web", "setReceive", True)
    expect(json.loads(ask("GET", root + "state")[1])["version"] > before and "Choose files" in ask("GET", root)[1].decode(), "the open page notices that it may send now")
    agent = {"User_Agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X)"}
    expect(ask("POST", root + "up?name=IMG%201.jpg", big, **agent)[0] == 200 and open(pc.downloads + "/IMG 1.jpg", "rb").read() == big, "a file comes from a browser")
    expect(until(lambda: "From: iPhone" in (desktop.notifications.find("IMG 1.jpg") or {}).get("body", "")), "a notification says from where")
    expect(ask("POST", root + "up?name=IMG%201.jpg", b"other", **agent)[0] == 200 and open(pc.downloads + "/IMG 1 (2).jpg", "rb").read() == b"other", "nothing is overwritten")
    ask("POST", root + "up?name=..%2F..%2Fevil.sh", b"1"), ask("POST", root + "up?name=%2Fetc%2Fevil2", b"1"), ask("POST", root + "up?name=..%5C.bashrc", b"1"), ask("POST", root + "up?name=", b"1")
    expect(sorted(os.listdir(pc.downloads)) == ["IMG 1 (2).jpg", "IMG 1.jpg", "bashrc", "evil.sh", "evil2", "file"], f"names lead nowhere else: {sorted(os.listdir(pc.downloads))}")
    expect(ask("POST", root + "up?name=empty", b"")[0] == 200 and os.path.getsize(pc.downloads + "/empty") == 0, "also an empty one")
    expect(ask("POST", root + "up?name=huge", b"", Content_Length=str(10**16))[0] == 507, "too large for the disk")
    half = socket.create_connection(("127.0.0.1", channel.PORT), 5)
    half.sendall(f"POST {root}up?name=half HTTP/1.1\r\nContent-Length: 1000\r\n\r\n".encode() + b"x" * 500)
    until(lambda: os.path.exists(pc.downloads + "/half.part"))
    half.close()
    expect(until(lambda: not os.path.exists(pc.downloads + "/half.part")) and not os.path.exists(pc.downloads + "/half"), "half a file does not stay")
    for rubbish in (b"GET \r\n\r\n", b"GET / HTTP/1.1\r\n" + b"x" * 20000, b"POST / HTTP/1.1\r\nContent-Length: -5\r\n\r\n", b"GET " + root.encode() + b"%00%ff HTTP/1.1\r\n\r\n"):
        line = socket.create_connection(("127.0.0.1", channel.PORT), 5)
        line.sendall(rubbish)
        line.recv(100)
        line.close()
    expect(pc.read("web", "on"), "rubbish does no harm")
    pc.command("test-shot", "share", pc.folder + "/share.png", "900", "700")

    # text, and the end
    pc.call("web", "setText", "the password is <script>alert(1)</script>")
    page = ask("GET", root)[1].decode()
    expect("&lt;script&gt;alert(1)" in page and "<script>alert" not in page, "a text is shown as it is")
    slow = socket.create_connection(("127.0.0.1", channel.PORT), 5)
    slow.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
    slow.sendall(f"GET {root}all HTTP/1.1\r\n\r\n".encode())
    slow.recv(100)
    expect(until(lambda: any(v["state"] == "running" for v in pc.read("web", "visits"))), "a download is under way")
    pc.call("web", "stop")
    expect(not pc.read("web", "on") and ask("GET", root)[0] == 404 and ask("POST", root + "up?name=late", b"x")[0] == 404, "when it is over, the link is dead")
    # what is still on its way would trickle through the small buffer for minutes
    slow.close()
    expect(until(lambda: not any(v["state"] == "running" for v in pc.read("web", "visits"))), "and what was under way stops")
    pc.call("web", "start")
    expect(pc.read("web", "link") != link and len(pc.read("web", "items")) == 4 and ask("GET", root)[0] == 404, "sharing again makes a new link")
    pc.call("web", "clear")
    expect(not pc.read("web", "on") and pc.read("web", "items") == [], "everything can be thrown away")
    pc.call("web", "add", [f"{folder}/photo.png"])
    expect(not pc.read("web", "on") and len(pc.read("web", "items")) == 1, "what is only chosen is not open for anybody yet")
    phone.say("ping")
    expect(pc.read("phone", "connected"), "the phone has not noticed anything")


def folder_sync(pc, phone, desktop):
    """Folders that are the same on both sides. Above all: nothing may ever get lost."""
    disk, folder = storage(pc, phone)
    phone.streams.extend([disk.serve] * 100)
    top = "/storage/emulated/0"
    here, there = pc.folder + "/Notes", folder + "/Notes"

    def put(path, text, age=100):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        open(path, "w").write(text)
        os.utime(path, (time.time() - age,) * 2)

    def look(at):
        while True:
            try:
                return {os.path.relpath(os.path.join(f, n), at): open(os.path.join(f, n)).read() for f, _, names in os.walk(at) for n in names if not n.startswith(".symbolon")}
            except FileNotFoundError:
                pass  # one that is just being deleted

    def rule(i=0):
        return pc.read("sync", "list")[i]

    def settle(i=0):
        """One more round, from beginning to end."""
        pc.call("sync", "syncNow", rule(i)["id"])
        time.sleep(0.15)
        until(lambda: not rule(i)["running"], 10)
        time.sleep(0.05)

    def save(**more):
        pc.call("sync", "save", {"local": here, "remote": top + "/Notes", "way": "both", "remove": False, "hidden": False, "leave": "", "every": 0} | more)
        time.sleep(0.3)
        until(lambda: not rule()["running"], 10)

    # --- the first meeting
    put(here + "/a.txt", "only here")
    put(here + "/deep/er/b.txt", "only here, further down")
    put(there + "/c.txt", "only there")
    put(there + "/Ordner/ü.txt", "only there, further down")
    put(here + "/same.txt", "the same", 100)
    put(there + "/same.txt", "the same", 5000)
    put(here + "/clash.txt", "older, from here", 500)
    put(there + "/clash.txt", "newer, from there", 50)
    put(there + "/.nomedia", "")
    put(there + "/film.mp4.part", "half")
    def refused(**what):
        count = len(pc.read("sync", "list"))
        pc.call("sync", "save", {"way": "both", "every": 0} | what)
        return len(pc.read("sync", "list")) == count

    expect(refused(local="/", remote=top + "/Notes") and refused(local=os.path.expanduser("~"), remote=top + "/Notes") and refused(local=here, remote=top), "not the whole disk")
    save()
    both = {"a.txt": "only here", "deep/er/b.txt": "only here, further down", "c.txt": "only there", "Ordner/ü.txt": "only there, further down", "same.txt": "the same", "clash.txt": "newer, from there"}
    until(lambda: len(look(there)) >= 9)
    kept = [n for n in look(here) if n.startswith("clash (kept 2")]
    expect(len(kept) == 1 and look(here) == both | {kept[0]: "older, from here"}, f"what only one side had is on both, and a file that differs is kept twice: {look(here)}")
    expect(until(lambda: look(there) == look(here) | {".nomedia": "", "film.mp4.part": "half"}), "the phone has the same, without what is hidden or half")
    expect(abs(os.path.getmtime(here + "/c.txt") - os.path.getmtime(there + "/c.txt")) < 0.01 and abs(os.path.getmtime(here + "/a.txt") - os.path.getmtime(there + "/a.txt")) < 0.01, "with the time it was changed")
    expect(disk.questions.count("sum") == 1 and desktop.notifications.find("Both versions of clash.txt were kept") is not None, "only what may be the same is compared in full, and a clash is said")
    expect(rule()["text"].startswith("Up to date") and not rule()["wrong"], f"it is done: {rule()['text']}")
    disk.questions.clear()
    settle()
    expect(set(disk.questions) == {"tree"}, f"another round copies nothing: {disk.questions}")

    # --- changes on one side, on the other, on both
    put(here + "/a.txt", "changed here", 40)
    put(there + "/c.txt", "changed there", 40)
    put(here + "/same.txt", "changed here later", 10)
    put(there + "/same.txt", "changed there", 30)
    settle()
    expect(look(there)["a.txt"] == "changed here" and look(here)["c.txt"] == "changed there", "a change goes to the other side")
    settle()
    kept = [n for n in look(here) if n.startswith("same (kept")]
    expect(look(here)["same.txt"] == look(there)["same.txt"] == "changed here later" and len(kept) == 1 and look(here)[kept[0]] == look(there)[kept[0]] == "changed there", "two changes at once: the newer one keeps the name, the other one is there as well")
    put(there + "/c.txt", "smaller", 9000)
    settle()
    expect(look(here)["c.txt"] == "smaller", "also a change that brings back an older file")

    # --- deleting
    os.unlink(here + "/a.txt")
    os.unlink(there + "/c.txt")
    settle()
    expect("a.txt" in look(there) and "a.txt" not in look(here) and "c.txt" in look(here) and "c.txt" not in look(there), "what is deleted stays on the other side, and does not come back")
    put(there + "/a.txt", "changed again", 5)
    settle()
    expect(look(here)["a.txt"] == "changed again", "unless it is changed there")
    save(id=rule()["id"], remove=True)
    expect(until(lambda: "c.txt" not in look(here)) and pc.noted(f"trash {here}/c.txt"), "if that is wished, it goes into the trash")
    os.unlink(here + "/deep/er/b.txt")
    settle()
    expect("deep/er/b.txt" not in look(there) and disk.trashed == [top + "/Notes/deep/er/b.txt"], "also on the phone")
    subprocess.run(["rm", "-r", there + "/Ordner"], check=True)
    settle()
    expect(not os.path.exists(here + "/Ordner"), "folders that are empty after it go as well")

    # --- everything gone: is that meant?
    for i in range(8):
        put(here + f"/many/{i}.txt", str(i))
    settle()
    before = look(there)
    shutil.move(here, here + " away")
    settle()
    expect(rule()["text"] == "The folder on this PC is not there" and rule()["wrong"] and look(there) == before, "a folder that is not there deletes nothing")
    os.mkdir(here)
    settle()
    expect(rule()["gone"] == "pc" and "gone" in rule()["text"] and look(there) == before, f"an empty one asks first: {rule()['text']}")
    pc.call("sync", "bringBack", rule()["id"])
    expect(until(lambda: look(here) == {k: v for k, v in before.items() if not k.startswith(".") and not k.endswith(".part")}), "everything can be brought back")
    until(lambda: not rule()["running"])
    subprocess.run(["rm", "-r", here], check=True)
    os.mkdir(here)
    settle()
    pc.call("sync", "deleteToo", rule()["id"])
    expect(until(lambda: look(there) == {".nomedia": "", "film.mp4.part": "half"}) and rule()["gone"] == "", "or deleted there as well")
    subprocess.run(["rm", "-r", here + " away"], check=True)

    # --- what goes wrong
    put(here + "/x.txt", "x")
    settle()
    disk.meddle = lambda: put(there + "/x.txt", "changed at the last moment", 1)
    put(here + "/x.txt", "x, once more", 20)
    settle()
    expect(look(there)["x.txt"] == "changed at the last moment", "a file that changes while its new version is on the way is not overwritten")
    settle()
    settle()
    expect(sorted(v for k, v in look(there).items() if k.startswith("x")) == ["changed at the last moment", "x, once more"], "both are kept then")
    disk.broken = {top + "/Notes/bad.txt"}
    put(there + "/bad.txt", "cannot be read")
    put(there + "/good.txt", "can be read")
    settle()
    expect(look(here).get("good.txt") and rule()["wrong"] and rule()["text"] == "One file could not be copied" and rule()["trouble"].startswith("bad.txt: "), f"one bad file does not stop the others: {rule()['trouble']}")
    disk.broken = set()
    settle()
    expect(look(here).get("bad.txt") and not rule()["wrong"], "and is tried again")
    put(here + "/Case.txt", "one")
    settle()
    os.rename(here + "/Case.txt", here + "/case.txt")
    settle()
    expect("Case.txt" in look(there) and "case.txt" in look(here) and "case.txt" not in look(there), "another case is the same file")
    put(here + "/CASE.txt", "two")
    settle()
    expect(rule()["wrong"] and "upper" not in rule()["text"] and look(there)["Case.txt"] in ("one", "two"), f"two such files here are a problem that is said: {rule()['trouble']}")
    os.unlink(here + "/CASE.txt")
    disk.lies = [{"name": "../../out.txt", "size": 1, "time": 1}, {"name": "/etc/out.txt", "size": 1, "time": 1}]
    settle()
    expect(not os.path.exists(pc.folder + "/out.txt") and not rule()["wrong"], "a phone cannot name anything outside of the folder")
    disk.lies = []
    put(there + "/closed/in.txt", "in")
    settle()
    disk.blind = ["closed"]
    shutil.move(there + "/closed", folder + "/closed")
    settle()
    expect(os.path.exists(here + "/closed/in.txt"), "a folder the phone cannot look into is not an empty one")
    shutil.move(folder + "/closed", there + "/closed")
    disk.blind = []
    os.symlink("/etc/hostname", here + "/link.txt")
    settle()
    expect("link.txt" not in look(there), "links are not followed")
    os.unlink(here + "/link.txt")
    disk.keeps_time = False
    put(here + "/time.txt", "a phone that forgets the time")
    settle()
    disk.questions.clear()
    settle()
    settle()
    expect(set(disk.questions) == {"tree"}, "a phone that does not keep the time is no reason to copy again and again")
    disk.keeps_time = True
    disk.page = 3
    settle()
    expect(not rule()["wrong"] and disk.questions.count("tree") > 3, "a long list comes in pieces")
    disk.page = 1000

    # --- what is left out
    put(here + "/.secret", "s")
    put(here + "/node_modules/x/y.js", "y")
    put(here + "/log/keep.txt", "k")
    put(here + "/log/a.log", "l")
    put(here + "/sub/build/out.o", "o")
    save(id=rule()["id"], remove=True, hidden=True, leave="# mine\nnode_modules/\n*.log\n/sub/**/out.*\n*.txt\n!keep.txt")
    until(lambda: ".secret" in look(there))
    names = look(there)
    expect(".secret" in names and "log/keep.txt" in names and not [n for n in names if "node_modules" in n or n.endswith((".log", ".o"))], f"patterns, exceptions and hidden files: {sorted(names)}")
    expect("good.txt" in names and "good.txt" in look(here), "what is left out later stays where it is on both sides")
    save(id=rule()["id"], remove=True)
    expect("good.txt" in look(there) and "good.txt" in look(here), "and when it is not left out any more")

    # --- one direction only
    subprocess.run(["rm", "-r", here, there], check=True)
    pc.call("sync", "remove", rule()["id"])
    expect(until(lambda: not glob.glob(pc.folder + "/**/sync-*.json", recursive=True)), "nothing is remembered of one that was removed")
    put(there + "/p.txt", "from the phone")
    put(here + "/q.txt", "from here")
    save(way="pc", remove=True)
    expect(look(here) == {"p.txt": "from the phone", "q.txt": "from here"} and look(there) == {"p.txt": "from the phone"}, "only to the PC")
    put(here + "/p.txt", "changed here", 1)
    settle()
    expect(look(there)["p.txt"] == "from the phone" and look(here)["p.txt"] == "changed here", "a change here does not go to the phone")
    put(there + "/p.txt", "changed there as well", 0)
    settle()
    expect(look(here)["p.txt"] == "changed there as well" and "changed here" in look(here).values(), "and is kept when there is a new version")
    os.unlink(there + "/p.txt")
    settle()
    expect("p.txt" not in look(here) and "q.txt" in look(here), "deleting works in this direction as well, for what came from there")
    subprocess.run(["rm", "-r", here], check=True)
    pc.call("sync", "remove", rule()["id"])
    put(here + "/q.txt", "from here")
    put(there + "/r.txt", "from the phone")
    save(way="phone", remove=True)
    expect(look(here) == {"q.txt": "from here"} and look(there) == {"q.txt": "from here", "r.txt": "from the phone"}, "only to the phone")
    os.unlink(here + "/q.txt")
    settle()
    expect(look(there) == {"r.txt": "from the phone"}, "deleted there as well")

    # --- by itself
    expect(refused(local=here + "/in", remote=top + "/Other") and refused(local=pc.folder + "/other", remote="/sdcard/notes/in"), "folders in folders that are synced already are refused")
    save(id=rule()["id"], way="both", every=1)
    put(there + "/later.txt", "later")
    expect(until(lambda: "later.txt" in look(here), 4), "changes on the phone come by themselves")
    save(id=rule()["id"], way="both", every=900)
    put(here + "/soon.txt", "soon")
    expect(until(lambda: "soon.txt" in look(there), 3), "changes here at once, whatever the time")
    pc.call("sync", "setOn", rule()["id"], False)
    put(here + "/paused.txt", "p")
    time.sleep(0.6)
    expect("paused.txt" not in look(there) and rule()["text"] == "Paused", "it can be paused")
    # cut in the middle
    for i in range(30):
        put(there + f"/big/{i:02}.txt", str(i) * 100)
    disk.slow = 0.05
    pc.call("sync", "setOn", rule()["id"], True)
    expect(until(lambda: len(look(here)) > 8), "a lot to do")
    expect(until(lambda: " of 3" in rule()["text"], 3), f"it says how far it is: {rule()['text']}")
    phone.close()
    expect(until(lambda: not rule()["running"]) and len(look(here)) < 32 and "Waits for the phone" in rule()["text"], f"the phone is gone in the middle: {rule()['text']}")
    disk.slow = 0
    phone = Phone(phone.identity)
    phone.streams.extend([disk.serve] * 40)
    phone.say("hello", name="Test phone", model="Model", version="1")
    expect(until(lambda: look(here) == look(there), 8) and not [n for n in os.listdir(here + "/big") if n.startswith(".")], "it goes on when the phone is back")
    expect(pc.stop() == 0, "the program ends cleanly")
    os.unlink(there + "/big/00.txt")
    put(here + "/offline.txt", "while nobody was looking")
    pc.start()
    until(lambda: pc.read("app", "page") is not None, 5)
    phone = Phone(phone.identity)
    phone.streams.extend([disk.serve] * 40)
    phone.say("hello", name="Test phone", model="Model", version="1")
    expect(until(lambda: look(there).get("offline.txt"), 8) and "big/00.txt" in look(here), "also over a restart, and what was deleted there does not come back")
    settle()
    expect("big/00.txt" not in look(there), "not even later")
    pc.call("sync", "lookAt", "/sdcard")
    expect(until(lambda: [f["name"] for f in pc.read("sync", "look")["folders"]][:2] == ["DCIM", "Music"]) and pc.read("sync", "look")["trail"][0]["name"] == "Phone", "the folders of the phone can be looked through")
    pc.call("sync", "newFolder", "New one")
    expect(until(lambda: pc.read("sync", "look")["path"] == top + "/New one") and os.path.isdir(folder + "/New one"), "and new ones made")


def photo_backup(pc, phone, desktop):
    disk, folder = storage(pc, phone)
    subprocess.run(["rm", "-r", folder + "/DCIM"], check=True)
    copies = pc.folder + "/copies"
    for i in range(6):
        library(folder, f"DCIM/Camera/a{i}.jpg", f"2025-0{i + 1}-10 12:00", PNG + bytes([i]))
    library(folder, "DCIM/Camera/film.mp4", "2025-04-01 08:30", b"film" * 50_000)

    def saved():
        return sorted(os.path.relpath(os.path.join(at, name), copies) for at, _, names in os.walk(copies) for name in names)

    def state():
        return pc.read("photos", "backup")

    expect(state()["on"] is False and state()["folder"].endswith("/Test phone"), "off at first, with a folder for this phone")
    pc.call("photos", "setBackup", "folder", copies)
    pc.call("photos", "setBackup", "videos", False)
    time.sleep(0.6)
    expect(saved() == [], "nothing is copied by itself")
    disk.slow = 0.15
    pc.call("photos", "setBackup", "on", True)
    expect(until(lambda: len(saved()) >= 2), "photos are copied")
    expect(saved()[0] == "2025/01/a0.jpg" and state()["running"], "the oldest first, by year and month")
    expect(until(lambda: " of 6 saved" in state()["text"]), f"it says how far it is: {state()['text']}")

    # the phone is gone in the middle of it
    phone.close()
    expect(until(lambda: not state()["running"]), "without the phone, it stops")
    some = len([n for n in saved() if not n.endswith(".part")])
    expect(some < 6, f"in the middle, after {some}")
    disk.slow = 0
    disk.questions.clear()
    phone = Phone(phone.identity)
    phone.streams.extend([disk.serve] * 20)
    phone.say("hello", name="Test phone", model="Model", version="1")
    expect(until(lambda: len(saved()) == 6 and not state()["running"], 8), f"it goes on by itself: {saved()}")
    expect(disk.questions.count("read") <= 7 - some, f"where it stopped, with {disk.questions.count('read')} of them")
    expect(not [n for n in saved() if n.endswith(".part")], "nothing half is left behind")
    expect(open(copies + "/2025/03/a2.jpg", "rb").read() == PNG + b"\2" and abs(os.path.getmtime(copies + "/2025/03/a2.jpg") - os.path.getmtime(folder + "/DCIM/Camera/a2.jpg")) < 2, "each as it was, with its time")
    expect("Everything is saved" in state()["text"], "and it says so")

    # what is new, and what was deleted on the phone
    os.unlink(folder + "/DCIM/Camera/a0.jpg")
    disk.questions.clear()
    library(folder, "DCIM/Camera/b.jpg", "2025-06-10 12:00", PNG + b"b")
    phone.say("photos-changed")
    expect(until(lambda: "2025/06/b.jpg" in saved()) and disk.questions.count("read") == 1, "a new one is copied, and only that")
    expect("2025/01/a0.jpg" in saved(), "what is deleted on the phone stays here")
    # another picture with the same name
    library(folder, "Pictures/Screenshots/b.jpg", "2025-06-11 12:00", PNG + b"another")
    pc.call("photos", "backUpNow")
    expect(until(lambda: "2025/06/b (2).jpg" in saved()) and open(copies + "/2025/06/b.jpg", "rb").read() == PNG + b"b", "a second one with the same name stands next to it")
    pc.call("photos", "setBackup", "videos", True)
    expect(until(lambda: "2025/04/film.mp4" in saved()), "videos, if they are wanted")

    # looking at all of them again does not copy anything twice
    until(lambda: not state()["running"])
    disk.questions.clear()
    count = len(saved())
    pc.call("photos", "forgetBackup")
    until(lambda: "photos" in disk.questions, 4)
    until(lambda: not state()["running"])
    time.sleep(0.3)
    expect(len(saved()) - count <= 1 and disk.questions.count("read") <= 1, f"what is there already counts: {disk.questions.count('read')} read again")
    # one that cannot be read does not stop the others
    disk.broken.add(library(folder, "DCIM/Camera/c0.jpg", "2025-07-01 12:00", PNG + b"c0"))
    library(folder, "DCIM/Camera/c1.jpg", "2025-07-02 12:00", PNG + b"c1")
    pc.call("photos", "backUpNow")
    expect(until(lambda: "2025/07/c1.jpg" in saved()), "one that cannot be read does not hold up the others")
    pc.call("photos", "setBackup", "on", False)
    library(folder, "DCIM/Camera/d.jpg", "2025-08-02 12:00", PNG + b"d")
    phone.say("photos-changed")
    time.sleep(1)
    expect("2025/08/d.jpg" not in saved(), "switched off, nothing is copied")


def file_manager(pc, phone, desktop):
    """The storage of the phone as a WebDAV folder."""
    disk, folder = storage(pc, phone)
    pc.call("files", "begin")
    until(lambda: pc.read("files", "entries"))
    pc.call("files", "open", "/storage/emulated/0/Music")
    pc.call("files", "showInFileManager")
    expect(pc.noted("folder "), "the file manager opens")
    shown = urllib.parse.urlsplit([line for line in pc.lines() if "folder " in line][-1].split("folder ")[1])
    expect(shown.scheme in ("dav", "webdav", "symbolon") and shown.path.rstrip("/").endswith("/Phone/Music"), f"where the window is: {shown.scheme}://…{shown.path[-20:]}")
    name = "net.devemperor.Symbolon"
    served = Gio.bus_get_sync(Gio.BusType.SESSION).call_sync(name, "/", name, "storage", GLib.Variant("(s)", ("phone-" + phone.identity.id.hex(),)), None, 0, 3000)
    address = urllib.parse.urlsplit(served.unpack()[0])
    expect(address.scheme in ("dav", "webdav") and address.hostname == "127.0.0.1" and served.unpack()[1:] == ("Test phone", ""), "and the address for other programs")
    secret = "/" + address.path.split("/")[1]
    line = http.client.HTTPConnection("127.0.0.1", address.port, timeout=10)

    def ask(method, path, body=None, secret=secret, **headers):
        line.request(method, secret + urllib.parse.quote(path), body, {k.replace("_", "-"): v for k, v in headers.items()})
        answer = line.getresponse()
        return answer.status, answer.read(), answer

    def names(path):
        code, text, _ = ask("PROPFIND", path, Depth="1")
        return code, [e.text for e in xml.etree.ElementTree.fromstring(text).iter("{DAV:}displayname")] if code == 207 else []

    expect(names("/") == (207, ["Phone", "Phone"]), "the storage is listed")
    code, below = names("/Phone/")
    expect(code == 207 and sorted(below[1:]) == [".hidden", "DCIM", "Music", "list.txt"], "a folder with everything in it")
    expect(ask("PROPFIND", "/Phone/", Depth="0")[1].count(b"<D:response>") == 1, "or only the folder itself")
    expect(b"quota-available-bytes>5000000000<" in ask("PROPFIND", "/Phone", Depth="0")[1], "with the space that is left")
    code, text, answer = ask("GET", "/Phone/Music/Album 9/song.ogg")
    expect(code == 200 and text == b"song" * 200_000 and answer.headers["Content-Type"] == "audio/ogg", "a file is read")
    code, text, answer = ask("GET", "/Phone/list.txt", Range="bytes=1-2")
    expect(code == 206 and text == b"il" and answer.headers["Content-Range"] == "bytes 1-2/4", "or a part of it")
    expect(ask("GET", "/Phone/list.txt", Range="bytes=-2")[1] == b"lk", "or its end")
    expect(ask("GET", "/Phone/list.txt", Range="bytes=9-")[0] == 416, "but nothing behind it")
    code, text, answer = ask("HEAD", "/Phone/list.txt")
    expect(code == 200 and text == b"" and answer.headers["Content-Length"] == "4", "how large it is")

    big = os.urandom(3_000_000)
    expect(ask("PUT", "/Phone/Ä & #1 <new>.bin", big)[0] == 201 and open(folder + "/Ä & #1 <new>.bin", "rb").read() == big, "a file with a difficult name is written")
    expect(names("/Phone/")[1].count("Ä & #1 <new>.bin") == 1, "and listed")
    expect(ask("PUT", "/Phone/list.txt", b"bread")[0] == 204 and open(folder + "/list.txt").read() == "bread", "a file is replaced")
    expect(ask("PUT", "/Phone/empty", b"")[0] == 201 and os.path.getsize(folder + "/empty") == 0, "an empty file")
    pieces = iter([b"one ", b"two"])
    expect(ask("PUT", "/Phone/pieces", pieces)[0] == 201 and open(folder + "/pieces").read() == "one two", "a file whose size is not known in advance")
    expect(ask("MKCOL", "/Phone/New")[0] == 201 and os.path.isdir(folder + "/New") and ask("MKCOL", "/Phone/New")[0] == 405, "a new folder, but only once")

    def to(path):
        return f"webdav://127.0.0.1:{address.port}{secret}{urllib.parse.quote(path)}"

    expect(ask("MOVE", "/Phone/empty", Destination=to("/Phone/New/nothing"))[0] == 201 and os.path.exists(folder + "/New/nothing"), "a file moves")
    expect(ask("COPY", "/Phone/New", Destination=to("/Phone/Copy"))[0] == 201 and os.path.exists(folder + "/Copy/nothing") and os.path.exists(folder + "/New"), "a folder is copied")
    expect(ask("MOVE", "/Phone/pieces", Destination=to("/Phone/list.txt"), Overwrite="F")[0] == 412, "nothing is replaced unasked")
    expect(ask("MOVE", "/Phone/pieces", Destination=to("/Phone/list.txt"))[0] == 204 and open(folder + "/list.txt").read() == "one two", "but if it is wanted")
    expect(ask("MOVE", "/Phone/list.txt", Destination=to("/Phone/Music"))[0] == 412 and os.path.isdir(folder + "/Music/Album 9"), "a folder is never replaced by a file")
    expect(ask("DELETE", "/Phone/Copy")[0] == 204 and not os.path.exists(folder + "/Copy"), "a folder is deleted")
    expect(ask("DELETE", "/Phone")[0] == 403 and ask("DELETE", "/")[0] == 403 and os.path.exists(folder), "but not the storage")

    expect(ask("PROPFIND", "/Phone/", secret="/" + "0" * 32)[0] == 404 and ask("GET", "/Phone/list.txt", secret="")[0] == 404, "without the secret there is nothing")
    for path in ["/Phone/../x", "/Phone/%2e%2e/x", "/Phone/Gone", "/Other/list.txt"]:
        line.request("GET", secret + path)
        answer = line.getresponse()
        answer.read()
        expect(answer.status == 404, f"not found: {path}")
    listening = subprocess.run(["ss", "-ltnH", f"sport = :{address.port}"], capture_output=True, text=True).stdout.split()
    expect("127.0.0.1:%d" % address.port in listening and len(listening) < 8, "only this PC can reach it")
    phone.socket.close()
    code = ask("PROPFIND", "/Phone/Music", Depth="1")[0]
    expect(code in (207, 404, 503), f"the end of the connection to the phone does no harm ({code})")


PLACES = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE xbel>
<xbel xmlns:bookmark="http://www.freedesktop.org/standards/desktop-bookmarks">
 <bookmark href="trash:/">
  <title>Müll &amp; mehr</title>
  <info>
   <metadata owner="http://www.kde.org">
    <ID>1/0</ID>
    <IsHidden>true</IsHidden>
   </metadata>
  </info>
 </bookmark>
</xbel>
"""


def dolphin(pc, phone, desktop):
    """symbolon:/ in KDE programs, and the phone in their sidebar. Needs the plugins from desktop/kde."""
    if not os.path.exists(os.path.join(KDE, "kf6/kio/symbolon.so")):
        print("skipped, the plugins for KDE are not built")
        return
    places = os.path.join(pc.folder, "user-places.xbel")
    read = lambda: open(places).read()
    open(places, "w").write(PLACES)
    disk, folder = storage(pc, phone)
    host = "phone-" + phone.identity.id.hex()

    phone.say("can", files="permission")
    time.sleep(0.3)
    expect(read() == PLACES, "without access to the files nothing is shown")
    phone.say("can", files="yes")
    expect(until(lambda: f'href="symbolon://{host}/"' in read()) and "<title>Test phone</title>" in read(), "the phone is in the sidebar")
    ours = read().split("</bookmark>")[1]
    expect("smartphone" in ours and "<IsHidden>false</IsHidden>" in ours and read().replace(ours + "</bookmark>", "") == PLACES, "and everything else as it was")
    names = [node.get("href") for node in xml.etree.ElementTree.fromstring(read()).iter("bookmark")]
    expect(names == ["trash:/", f"symbolon://{host}/"], "in a file that KDE can read")

    def kio(*arguments, **more):
        done = subprocess.run(["kioclient", "--noninteractive", *arguments], env=pc.env, capture_output=True, text=True, timeout=15, **more)
        return done.returncode, done.stdout, done.stderr

    top = f"symbolon://{host}/"
    code, text, error = kio("ls", "symbolon:/")
    expect(code == 0 and host in text, f"symbolon:/ lists the phones: {text} {error}")
    text = kio("ls", top)[1]
    expect(text.split() == [".", "Phone"], f"the storage of the phone: {text}")
    text = kio("ls", top + "Phone")[1]
    expect(sorted(text.split()) == [".", ".hidden", "DCIM", "Music", "list.txt"], f"its folders: {text}")
    expect(kio("cat", top + "Phone/list.txt")[1] == "milk", "a file is read")
    here = os.path.join(pc.folder, "Ä new & #1.txt")
    open(here, "w").write("bread" * 100_000)
    code, _, error = kio("copy", here, top + "Phone/Music/")
    expect(code == 0 and os.path.getsize(folder + "/Music/Ä new & #1.txt") == 500_000, f"a file is copied to the phone: {error}")
    code, _, error = kio("copy", top + "Phone/Music", pc.folder + "/copy")
    expect(code == 0 and os.path.exists(pc.folder + "/copy/Album 9/song.ogg"), f"a folder with everything in it comes back: {error}")
    code, _, error = kio("move", top + "Phone/list.txt", top + "Phone/DCIM/shopping.txt")
    expect(code == 0 and os.path.exists(folder + "/DCIM/shopping.txt") and not os.path.exists(folder + "/list.txt"), f"a file is moved on the phone: {error}")
    expect(kio("mkdir", top + "Phone/New")[0] == 0 and os.path.isdir(folder + "/New"), "a new folder")
    expect(kio("remove", top + "Phone/New")[0] == 0 and not os.path.exists(folder + "/New"), "is deleted")
    expect(kio("ls", "symbolon://phone-00/")[0] != 0, "a phone that does not exist is an error")

    renamed = read().replace("Test phone", "My phone")
    open(places, "w").write(renamed)
    phone.socket.shutdown(socket.SHUT_RDWR)
    expect(until(lambda: "<IsHidden>false</IsHidden>" not in read(), 4) and "My phone" in read(), "it hides while the phone is away, and keeps its name")
    code, _, error = kio("ls", top)
    expect(code != 0 and "not connected" in error, f"and says why it cannot be opened: {error.strip()}")
    phone = Phone(phone.identity)
    phone.say("can", files="yes")
    expect(until(lambda: "<IsHidden>false</IsHidden>" in read()), "it comes back with the phone")
    open(places, "w").write(PLACES)
    phone.socket.shutdown(socket.SHUT_RDWR)
    time.sleep(1.3)
    phone = Phone(phone.identity)
    phone.say("can", files="yes")
    time.sleep(0.4)
    expect(read() == PLACES, "whoever has removed it does not get it back")
    pc.command("test-set", "showInDolphin", "false")
    pc.command("test-set", "showInDolphin", "true")
    expect(until(lambda: host in read()), "until it is switched on again")
    pc.command("test-set", "showInDolphin", "false")
    expect(until(lambda: read() == PLACES), "switched off, it is gone completely")


def dolphin_alone(pc, phone, desktop):
    """The sidebar without the plugins, as with the AppImage: the phone is then a WebDAV folder on this PC."""
    places = os.path.join(pc.folder, "user-places.xbel")
    read = lambda: open(places).read()
    open(places, "w").write(PLACES)
    storage(pc, phone)
    phone.say("can", files="yes")
    link = until(lambda: re.search(r'href="(webdav://127\.0\.0\.1:\d+/[^"]+)"', read()))
    expect(link and "<title>Test phone</title>" in read(), "the phone is in the sidebar")
    names = [node.get("href") for node in xml.etree.ElementTree.fromstring(read()).iter("bookmark")]
    expect(names == ["trash:/", link[1]], "in a file that KDE can read")
    if shutil.which("kioclient"):
        text = subprocess.run(["kioclient", "--noninteractive", "ls", link[1]], env=pc.env, capture_output=True, text=True, timeout=15).stdout
        expect("Phone" in text, f"and opens: {text}")
    phone.socket.shutdown(socket.SHUT_RDWR)
    expect(until(lambda: "<IsHidden>false</IsHidden>" not in read(), 4) and "Test phone" in read(), "it hides while the phone is away")
    phone = Phone(phone.identity)
    phone.say("can", files="yes")
    expect(until(lambda: "<IsHidden>false</IsHidden>" in read()) and read().count("<bookmark ") == 2, "and comes back, once")
    phone.say("hello", name="Pocket & co")
    expect(until(lambda: "<title>Pocket &amp; co</title>" in read()) and "Test phone" not in read(), "it follows when the phone gets another name")
    named = read().replace("Pocket &amp; co", "My phone")
    open(places, "w").write(named)
    phone.say("hello", name="Test phone")
    time.sleep(0.4)
    expect("<title>My phone</title>" in read(), "but not when somebody has given it a name in there")
    pc.command("test-set", "showInDolphin", "false")
    expect(until(lambda: read() == PLACES), "switched off, it is gone completely")


def pc_files(pc, phone, desktop):
    home = os.path.join(pc.folder, "home")
    os.makedirs(home + "/Documents")
    open(home + "/Documents/letter.txt", "w").write("Dear")
    open(home + "/.secret", "w").write("x")
    os.symlink("/etc", home + "/outside")

    def ask(stream, path):
        stream.send({"op": "list", "path": path})
        return stream.receive()[0]

    stream = Connection(phone.identity)
    stream.send({"kind": "browse"})
    expect(stream.receive()[0]["ok"], "the phone may look")
    top = ask(stream, "")
    expect(top["ok"] and top["path"] == top["root"] == home and "Documents" in [e["name"] for e in top["entries"]], "it begins in the home folder")
    expect(".secret" not in [e["name"] for e in top["entries"]], "without hidden files")
    below = ask(stream, home + "/Documents")
    expect(below["entries"][0]["name"] == "letter.txt" and below["entries"][0]["size"] == 4, "a folder below")
    for path in ["/etc", home + "/../..", home + "/outside", "/", pc.folder]:
        expect(not ask(stream, path)["ok"], f"not allowed: {path.replace(pc.folder, '…')}")
    result = []

    def take(connection):
        header, _ = connection.receive()
        result.append(header["files"][0]["name"])
        result.append(connection.read())
        connection.send({"ok": True})

    phone.streams.append(take)
    phone.say("want-file", path=home + "/Documents/letter.txt")
    expect(until(lambda: result == ["letter.txt", b"Dear"]), "a file is fetched")
    phone.say("want-file", path="/etc/hostname")
    time.sleep(0.4)
    expect(not any(b["type"] == "stream" and i for i, (b, _) in enumerate(phone.arrived) if False) and len(result) == 2, "but nothing outside")
    status = phone.wait("pc-status", files=True)[0]
    expect(status, "the phone knows that it may")
    pc.command("test-set", "allowBrowsing", "false")
    expect(phone.wait("pc-status", files=False)[0], "and learns that it may not any more")
    stream = Connection(phone.identity)
    stream.send({"kind": "browse"})
    expect(not stream.receive()[0]["ok"], "then it is refused")


def commands(pc, phone, desktop):
    expect(phone.wait("commands", commands=[])[0], "no commands at first")
    pc.call("commands", "save", "", {"name": "Say hello", "command": "echo hello; echo problem >&2; exit 3", "ask": False})
    listed = phone.wait("commands")[0]["commands"]
    expect([c["name"] for c in listed] == ["Say hello"] and "command" not in listed[0], "the phone learns the name, not the command")
    hello = listed[0]["id"]

    def output(number):
        text = ""
        while True:
            body = phone.wait("command-output", 4, id=number)[0]
            if not body:
                return text, None
            text += body["text"]
            if body["over"]:
                return text, body["code"]

    phone.say("run-command", id=hello)
    expect(output(hello) == ("hello\nproblem\n", 3), "it runs, and its output arrives")
    pc.call("commands", "save", "", {"name": "Wait", "command": "echo begin; sleep 30 & wait", "ask": True})
    wait = phone.wait("commands")[0]["commands"][1]
    expect(wait["ask"], "one that wants to be asked for")
    phone.say("run-command", id=wait["id"])
    expect((phone.wait("command-output", id=wait["id"])[0] or {}).get("text") == "begin\n", "a long one tells what it has so far")
    phone.say("stop-command", id=wait["id"])
    expect(output(wait["id"])[1] not in (None, 0), "and can be stopped")
    pc.call("commands", "save", "", {"name": "Much", "command": "seq 1 200000", "ask": False})
    much = phone.wait("commands")[0]["commands"][2]["id"]
    phone.say("run-command", id=much)
    text, code = output(much)
    expect(code == 0 and text.endswith("200000\n"), f"a lot of output does not stop it ({len(text)} characters arrive)")
    pc.call("commands", "put", wait["id"], "", hello)
    expect([c["name"] for c in phone.wait("commands")[0]["commands"]] == ["Wait", "Say hello", "Much"], "another order")
    pc.call("commands", "save", hello, {"name": "Say hi", "command": "echo hi", "ask": False})
    expect([c["name"] for c in phone.wait("commands")[0]["commands"]] == ["Wait", "Say hi", "Much"], "another name")
    pc.call("commands", "remove", much)
    expect(len(phone.wait("commands")[0]["commands"]) == 2, "one less")
    phone.say("run-command", id="rm -rf /")
    expect(not phone.wait("command-output", 0.5)[0], "anything else is not run")
    left = os.path.join(pc.folder, "left")
    pc.call("commands", "save", "", {"name": "Behind", "command": f"(sleep 0.5; echo later; echo again; touch {left}) & echo now", "ask": False})
    behind = phone.wait("commands")[0]["commands"][-1]["id"]
    phone.say("run-command", id=behind)
    expect(output(behind) == ("now\n", 0), "a command that leaves something running is over at once")
    expect(until(lambda: os.path.exists(left)), "and what it has left may go on talking")


def power(pc, phone, desktop):
    status = phone.wait("pc-status")[0]
    expect(status["power"].split() == ["sleep", "restart", "shutdown", "screen-off"], f"the phone knows what is possible: {status['power']}")
    for action in ["lock", "sleep", "restart", "shutdown", "screen-off"]:
        phone.say("pc-power", action=action)
        expect(pc.noted(f"power {action}"), action)
    phone.say("pc-power", action="unlock")
    phone.say("pc-power", action="format")
    time.sleep(0.3)
    expect(not pc.noted("power unlock", 0) and not pc.noted("power format", 0), "unlocking has to be allowed first")
    pc.command("test-set", "allowUnlock", "true")
    expect(until(lambda: "unlock" in (phone.wait("pc-status", 0.3)[0] or {}).get("power", "")), "the phone learns that it may")
    phone.say("pc-power", action="unlock")
    expect(pc.noted("power unlock"), "unlock")
    pc.command("test-set", "allowPower", "false")
    expect(until(lambda: (phone.wait("pc-status", 0.3)[0] or {}).get("power") == "unlock"), "everything else can be switched off")
    count = len(pc.lines())
    phone.say("pc-power", action="shutdown")
    phone.say("pc-power", action="lock")
    expect(until(lambda: len(pc.lines()) > count) and "power lock" in pc.lines()[-1], "only locking always works")

    phone.say("laser", on=True, dx=0, dy=0)
    phone.say("laser", on=True, dx=100, dy=-50)
    expect(pc.noted("laser on") and until(lambda: sum("laser " in line for line in pc.lines()) >= 3), "the light spot moves")
    spots = [line.split()[-2:] for line in pc.lines() if "laser " in line and "on" not in line]
    expect(int(spots[1][0]) > int(spots[0][0]) and int(spots[1][1]) < int(spots[0][1]), f"to the right and up: {spots}")
    phone.say("laser", on=True, dx=99999, dy=0)
    phone.say("laser", on=False)
    expect(pc.noted("laser off"), "and goes out")
    phone.say("slide", next=True)
    phone.say("slide", next=False)
    keys = lambda: [line.split()[2:] for line in pc.lines() if " key " in line]
    expect(until(lambda: len(keys()) == 4) and keys() == [["109", "1"], ["109", "0"], ["104", "1"], ["104", "0"]], f"the phone turns the slides without steering: {keys()}")
    hello = phone.wait("hello")[0]
    expect(all(len(m) == 17 for m in hello["macs"].split()), f"numbers of the network cards: {len(hello['macs'].split())}")


def pen(pc, phone, desktop):
    identity = phone.identity
    expect(identity.connect(), "the drawing tablet uses the fast connection")
    for x, y, pressure, state in [(100, 200, 0, 1), (110, 210, 30000, 3), (120, 220, 65535, 3), (120, 220, 0, 0)]:
        identity.event(6, struct.pack(">HHHB", x, y, pressure, state))
        identity.deliver()
    expect(pc.noted("pen 120 220 0 0"), "all of it arrives")
    lines = [line.split()[2:] for line in pc.lines() if " pen " in line]
    expect(lines == [["100", "200", "0", "1"], ["110", "210", "30000", "3"], ["120", "220", "65535", "3"], ["120", "220", "0", "0"]], f"in order: {lines}")


def pad_state(buttons=0, left=(0, 0), right=(0, 0), triggers=(0, 0)):
    return struct.pack(">H4h2B", buttons, *left, *right, *triggers)


def pad(pc, phone, desktop):
    """The phone as a game controller."""
    identity = phone.identity
    expect(identity.connect(), "it uses the fast connection")

    def say(payload):
        identity.event(7, payload)
        identity.deliver()

    seen = lambda: [line.split(" ", 1)[1] for line in pc.lines() if " pad" in line]
    for state in (pad_state(), pad_state(), pad_state(1), pad_state(0b100000000001, (-32768, 32767), (100, -100), (255, 0))):
        say(state)
    expect(until(lambda: len(seen()) == 3), "what does not change is not repeated")
    expect(seen() == ["pad 0 0 0 0 0 0 0", "pad 1 0 0 0 0 0 0", "pad 2049 -32768 32767 100 -100 255 0"], f"in order: {seen()}")
    time.sleep(1.8)
    expect(seen()[-1] == "pad 0 0 0 0 0 0 0", "everything is let go when the phone falls silent")
    expect(until(lambda: seen()[-1] == "unplug pad"), "and the controller goes away after a while")
    expect(identity.connect(), "again")
    say(pad_state(2))
    expect(until(lambda: seen()[-1] == "pad 2 0 0 0 0 0 0"), "it comes back")
    say(b"")
    expect(until(lambda: seen()[-1] == "unplug pad"), "and can be put away")
    say(b"")
    say(b"\x00\x01")
    say(b"\xff" * 40)
    expect(pc.command("status")[0] == 0, "nonsense does no harm")


def deck(pc, phone, desktop):
    """Buttons that do more than run a command, their pages, and which of them are lit."""
    phone.wait("commands")

    def add(name, kind, value="", page="", **more):
        pc.call("commands", "save", "", {"name": name, "kind": kind, "command": value, "page": page, **more})
        return phone.wait("commands")[0]["commands"][-1]

    def press(button):
        count = len(pc.lines())
        phone.say("run-command", id=button["id"])
        until(lambda: len(pc.lines()) > count, 1.5)
        time.sleep(0.15)
        return [line.split(" ", 1)[1] for line in pc.lines()[count:]]

    save = add("Save", "keys", "29+31 Ctrl+S", icon="file", hue="blue")
    expect(save["kind"] == "keys" and "command" not in save and "steps" not in save and save["hue"] == "blue", "the phone learns what kind it is, not what it does")
    expect(press(save) == ["key 29 1", "key 31 1", "key 31 0", "key 29 0"], "keys are pressed together")
    expect(press(add("Hey", "text", "Hi ")) == ["key 42 1", "key 35 1", "key 35 0", "key 42 0", "key 23 1", "key 23 0", "key 57 1", "key 57 0"], "a text is typed, with its space")
    expect(press(add("Louder", "do", "louder")) == ["key 115 1", "key 115 0"], "louder")
    expect(press(add("Desktop", "do", "show-desktop")) == ["action 4"], "a function of the desktop")
    expect(press(add("Lock", "do", "lock")) == ["power lock"], "lock")
    expect(press(add("Odd", "do", "format")) == [], "anything else does nothing")
    expect(press(add("Page", "open", "https://example.org/a?b=1")) == ["open https://example.org/a?b=1"], "an address opens")
    expect(press(add("Short", "open", "example.org")) == ["open http://example.org"], "also when it is typed in short")
    expect(press(add("File", "open", pc.folder)) == ["open file://" + pc.folder], "a folder opens")
    expect(press(add("Program", "open", "app:sub-test.desktop")) == [f"program {pc.folder}/a program --new 100%"], "a program starts, without the places for files")
    expect(press(add("Gone", "open", "app:gone.desktop")) == [] and until(lambda: any("gone" in n["title"] for n in desktop.notifications.history)), "one that is gone says so")
    mark = os.path.join(pc.folder, "mark")

    # several things in a row
    row = add("Row", "several", steps=[{"kind": "keys", "command": "30 A", "wait": 400}, {"kind": "command", "command": f"touch {mark}", "wait": 0}, {"kind": "do", "command": "lock", "wait": 0}])
    phone.say("run-command", id=row["id"])
    expect(phone.wait("lit", 1, on=[row["id"]])[0], "it is lit while it goes on")
    expect(pc.noted("key 30 0") and not os.path.exists(mark), "the pause is kept")
    before = sum("power lock" in line for line in pc.lines())
    expect(until(lambda: os.path.exists(mark)) and until(lambda: sum("power lock" in line for line in pc.lines()) == before + 1), "and everything is done")
    expect(phone.wait("lit", 1, on=[])[0], "then it goes out")
    os.remove(mark)
    phone.say("run-command", id=row["id"])
    phone.wait("lit", 1, on=[row["id"]])
    phone.say("run-command", id=row["id"])
    phone.wait("lit", 1, on=[])
    time.sleep(0.6)
    expect(not os.path.exists(mark), "pressed again, it stops")
    long = add("Long", "several", steps=[{"kind": "do", "command": "lock", "wait": 999999}] * 50)
    kept = next(c for c in pc.read("settings", "commands") if c["id"] == long["id"])["steps"]
    expect(len(kept) == 20 and kept[0]["wait"] == 10000, "neither endless rows nor endless pauses")

    # a switch
    switch = add("Light", "switch", steps=[{"kind": "keys", "command": "30 A"}, {"kind": "keys", "command": "48 B"}])
    expect(press(switch) == ["key 30 1", "key 30 0"] and phone.wait("lit", 1, on=[switch["id"]])[0], "a switch goes on")
    pc.stop()
    pc.start()
    time.sleep(0.3)
    again = Phone(phone.identity)
    expect((again.wait("lit")[0] or {}).get("on") == [switch["id"]], "and still knows it after a restart")
    phone = again
    phone.wait("commands")
    os.remove(pc.log)  # it begins again with the first key
    told = press(switch)
    expect(told == ["key 48 1", "key 48 0"] and phone.wait("lit", 1, on=[])[0], f"then it goes off: {told}")

    # what goes on lights up
    mute = add("Mute", "do", "mute")
    phone.say("set-volume", id="speakers", muted=True)
    expect(phone.wait("lit", 2, on=[mute["id"]])[0], "silence lights the button for it")
    music = Player("music", "Music", title="Song", artist=["A"], length=1_000_000)
    play = add("Play", "do", "play-pause")
    expect(until(lambda: set(pc.read("commands", "lit")) == {mute["id"], play["id"]}), "music too")
    press(play)
    expect(until(lambda: music.calls == ["PlayPause"]), "and the button reaches the player")

    # pages
    expect(pc.read("settings", "deckPages") == [{"id": "main", "name": "Main"}], "one page at first")
    pc.call("commands", "savePage", "", "Video")
    body = phone.wait("commands")[0]
    while len(body["pages"]) < 2:
        body = phone.wait("commands")[0]
    video = body["pages"][1]["id"]
    expect([p["name"] for p in body["pages"]] == ["Main", "Video"] and video, "another one")
    cut = add("Cut", "keys", "29+45 Ctrl+X", page=video)
    expect(cut["page"] == video, "with a button of its own")
    pc.call("commands", "put", save["id"], video, cut["id"])
    names = [c["name"] for c in phone.wait("commands")[0]["commands"] if c["page"] == video]
    expect(names == ["Save", "Cut"], "one moves there, in front of it")
    pc.call("commands", "removePage", video)
    while len(body["pages"]) > 1 or any(c["page"] == video for c in body["commands"]):
        body = phone.wait("commands", 2)[0]
    expect(len([c for c in body["commands"] if c["name"] in ("Save", "Cut")]) == 2, "a page goes, its buttons stay")
    pc.call("commands", "removePage", "main")
    expect(len(pc.read("settings", "deckPages")) == 1, "there is always one")
    count = len(pc.read("settings", "commands"))
    pc.call("commands", "addUsual", "main")
    expect(len(pc.read("settings", "commands")) == count + 11, "the usual ones at once")


def device_pad(pc, phone, desktop):
    """The real device of the kernel, with a game that lets it shake. tests/vm.sh python3 tests/features.py build/symbolon device_pad"""
    if socket.gethostname() != "(none)" and os.path.exists("/home"):
        sys.exit("This one runs in tests/vm.sh")
    identity = phone.identity
    expect(identity.connect(), "connected")

    def say(payload):
        identity.event(7, payload)
        identity.deliver()

    say(pad_state())
    find = lambda: next((path for path in glob.glob("/sys/class/input/event*/device/name") if open(path).read().strip() == "Symbolon Controller"), None)
    path = until(find)
    expect(path, "there is a controller")
    ids = [open(os.path.join(os.path.dirname(path), "id", part)).read().strip() for part in ("vendor", "product")]
    expect(ids == ["045e", "028e"], f"that games know: {ids}")
    game = os.open("/dev/input/" + path.split("/")[4], os.O_RDWR | os.O_NONBLOCK)

    def events():
        found = []
        while True:
            try:
                data = os.read(game, 24 * 64)
            except BlockingIOError:
                return found
            found += [struct.unpack("llHHi", data[i:i + 24])[2:] for i in range(0, len(data), 24)]

    say(pad_state(0b0100000000000001, (-32768, 32767), (12000, -12000), (255, 7)))
    time.sleep(0.2)
    got = set(events())
    for what in ((1, 0x130, 1), (3, 0, -32768), (3, 1, 32767), (3, 3, 12000), (3, 4, -12000), (3, 2, 255), (3, 5, 7), (3, 16, 1)):
        expect(what in got, f"the game sees {what}")
    say(pad_state(0b0000100000000000))
    time.sleep(0.2)
    got = set(events())
    expect((3, 17, -1) in got and (3, 16, 0) in got and (1, 0x130, 0) in got and (3, 0, 0) in got, "the cross and letting go")

    # struct ff_effect: type, id, direction, trigger (button, interval), replay (length, delay), then the union at 16
    effect = bytearray(struct.pack("HhHHHHH", 0x50, -1, 0, 0, 0, 400, 0).ljust(48, b"\0"))
    struct.pack_into("HH", effect, 16, 0xc000, 0x4000)
    began = time.monotonic()
    fcntl.ioctl(game, 0x40304580, effect, True)
    number = struct.unpack_from("h", effect, 2)[0]
    expect(number >= 0 and time.monotonic() - began < 1, "a game prepares an effect without waiting")

    def shaken():
        identity.send()
        identity.receive(0.05)
        return [struct.unpack(">HHH", payload) for kind, payload in identity.received if kind == 2]

    os.write(game, struct.pack("llHHi", 0, 0, 0x15, number, 1))
    told = until(shaken, 2)
    expect(told and told[-1] == (0xc000, 0x4000, 400), f"the phone shakes: {told}")
    os.write(game, struct.pack("llHHi", 0, 0, 0x15, number, 0))
    told = until(lambda: len(r := shaken()) > 1 and r, 2)
    expect(told and told[-1] == (0, 0, 0), "and stops")
    fcntl.ioctl(game, 0x40044581, number)
    os.close(game)
    say(b"")
    expect(until(lambda: not find()), "it can be put away")


def pc_notifications(pc, phone, desktop):
    def show(app, title, text, hints=None, replaces=0):
        # as any other program would do it
        return bus().call_sync("org.freedesktop.Notifications", "/org/freedesktop/Notifications", "org.freedesktop.Notifications", "Notify",
                               GLib.Variant("(susssasa{sv}i)", (app, replaces, "", title, text, [], hints or {}, -1)), None, 0, 2000, None).unpack()[0]

    show("Mail", "Not yet", "")
    expect(not phone.wait("pc-notification", 0.6)[0], "nothing is sent unless it is wanted")
    pc.command("test-set", "notificationsOnlyLocked", "false")
    pc.command("test-set", "notificationsToPhone", "true")
    time.sleep(0.5)
    pixels = bytes([255, 0, 0, 255] * 16)
    show("Mail", "New message", "From <b>Anna</b> &amp; Ben", {"image-data": GLib.Variant("(iiibiiay)", (4, 4, 16, True, 8, 4, pixels))})
    body, blob = phone.wait("pc-notification")
    expect(body and body["app"] == "Mail" and body["title"] == "New message" and body["text"] == "From Anna & Ben", f"a notification goes to the phone: {body}")
    expect(blob and blob[:4] == b"\x89PNG", "with its picture")
    show("Mail", "New message", "From <b>Anna</b> &amp; Ben")
    show("Music", "Next song", "")
    expect(phone.wait("pc-notification")[0]["app"] == "Music", "the same one twice is sent once")
    number = show("Copy", "10 %", "")
    show("Copy", "20 %", "", replaces=number)
    show("Copy", "30 %", "", replaces=number)
    numbers = {(phone.wait("pc-notification", app="Copy")[0] or {}).get("id") for _ in range(3)}
    expect(len(numbers) == 1 and None not in numbers, f"one that changes stays one: {numbers}")
    show("Timer", "Time is up", "")
    phone.wait("pc-notification", app="Timer")
    time.sleep(3.2)
    show("Timer", "Time is up", "")
    expect(phone.wait("pc-notification", app="Timer")[0], "the same words later are a new one")
    phone.say("notification", key="9", app="Chat", package="c", time=0, clearable=True, title="From the phone", text="")
    until(lambda: desktop.notifications.find("From the phone"))
    expect(not phone.wait("pc-notification", 0.6)[0], "what comes from the phone does not go back")
    pc.command("test-set", "notificationsOnlyLocked", "true")
    show("Mail", "While unlocked", "")
    expect(not phone.wait("pc-notification", 0.6)[0], "only while the screen is locked")
    bus().emit_signal(None, "/ScreenSaver", "org.freedesktop.ScreenSaver", "ActiveChanged", GLib.Variant("(b)", (True,)))
    expect(phone.wait("pc-status", locked=True)[0], "the phone learns about the lock")
    show("Mail", "While locked", "")
    came = phone.wait("pc-notification")[0]
    expect(came and came["title"] == "While locked", f"then it comes: {came}")
    pc.command("test-set", "notificationsToPhone", "false")
    time.sleep(0.6)
    show("Mail", "Off again", "")
    expect(not phone.wait("pc-notification", 0.6)[0], "and off again")


def volume(pc, phone, desktop):
    body = phone.wait("volume")[0]
    expect(body and [o["name"] for o in body["outputs"]] == ["Built-in speakers", "Headphones"] and body["outputs"][0]["default"] and body["microphoneMuted"] is False, "loudspeakers and microphone")
    phone.say("set-volume", id="speakers", volume=65)
    expect(phone.wait("volume")[0]["outputs"][0]["volume"] == 65, "louder")
    phone.say("set-volume", id="speakers", muted=True)
    expect(phone.wait("volume")[0]["outputs"][0] == {"id": "speakers", "name": "Built-in speakers", "volume": 65, "muted": True, "default": True}, "silent")
    phone.say("set-volume", id="headphones", default=True)
    expect([o["default"] for o in phone.wait("volume")[0]["outputs"]] == [False, True], "the other output")
    phone.say("set-microphone", muted=True)
    body = phone.wait("volume")[0]
    expect(body["microphoneMuted"], "the microphone")
    expect([(p["name"], p["volume"], p["muted"]) for p in body["programs"]] == [("Firefox", 100, False), ("Spotify", 60, False)], "the programs that play something")
    phone.say("set-volume", program="spotify", volume=25)
    phone.say("set-volume", program="Firefox", muted=True)
    phone.wait("volume")
    expect([(p["volume"], p["muted"]) for p in phone.wait("volume")[0]["programs"]] == [(100, True), (25, False)], "each has a volume of its own")
    phone.say("set-volume", program="gone", volume=25)
    expect(phone.wait("volume", 0.4)[0] is None, "one that is gone changes nothing")


def terminal_commands(pc, phone, desktop):
    """What can be typed into a terminal of the PC."""
    expect(pc.command("status") == (0, "Test phone: connected\n"), "status")
    expect(pc.command("notify", "Backup", "All", "done")[0] == 0, "notify")
    first = phone.wait("pc-notification")[0]
    expect(first["title"] == "Backup" and first["text"] == "All done", "a notification for the phone")
    code, text = pc.command("run", "sh", "-c", "echo out; echo err >&2; exit 3")
    told = phone.wait("pc-notification")[0]
    expect(code == 3 and text == "out\nerr\n", "a command keeps what it says and how it ends")
    expect(told["title"] == "Failed: sh -c echo out; echo err >&2; exit 3" and told["text"] == "After 0 s, with code 3" and told["id"] != first["id"], "and the phone hears that it failed")
    code, text = pc.command("run", "--", "test", "-d", "--help")
    expect(code == 1 and phone.wait("pc-notification")[0]["title"] == "Failed: test -d --help", "options belong to the command")
    expect(pc.command("run", "true")[0] == 0 and phone.wait("pc-notification")[0]["title"] == "Finished: true", "or that it is finished")
    code, text = pc.command("run", "no-such-program")
    expect(code == 127 and "No such file" in text and not phone.wait("pc-notification", 0.3)[0], "nothing about a typing mistake")
    expect(pc.command("run")[0] == 2 and "Which command" in pc.command("run")[1], "run alone explains itself")
    # whoever runs these checks in the background has a shell that ignores Ctrl+C, and that is inherited
    process = subprocess.Popen([pc.program, "run", "sleep", "20"], env=pc.env, start_new_session=True, preexec_fn=lambda: signal.signal(signal.SIGINT, signal.SIG_DFL))
    time.sleep(0.5)
    os.killpg(process.pid, signal.SIGINT)
    expect(process.wait(3) == 130 and not phone.wait("pc-notification", 0.3)[0], "Ctrl+C ends it quietly")
    expect(pc.command("note", "Buy", "milk")[0] == 0 and pc.read("notes", "list")[0]["text"] == "Buy milk", "a note")
    expect(pc.command("nonsense")[0] == 2 and "Commands for the running program" in pc.command("nonsense")[1], "anything else is explained")
    phone.close()
    until(lambda: not pc.read("phone", "connected"))
    expect(pc.command("notify", "x")[1] == "Test phone is not connected.\n" and pc.command("note", "also alone")[0] == 0, "without a phone")
    code, text = pc.command("run", "true")
    expect(code == 0 and "The phone was not told" in text, "the command runs all the same")


def connection_check(pc, phone, desktop):
    """What keeps the two apart, and how fast the way between them is."""
    pc.call("checkup", "look")
    checks = {entry["id"]: entry for entry in pc.read("checkup", "list")}
    expect(checks["network"]["state"] in ("good", "bad") and checks["port"]["state"] == "good", f"network and port: {checks['port']['text']}")
    expect(checks["firewall"]["action"] == "firewall" and "mouse" in checks, "a firewall can be opened")
    pc.call("checkup", "openFirewall")
    line = until(lambda: next((line for line in pc.lines() if "firewall " in line), "")) or ""
    expect("ufw allow from 192.168.0.0/16" in line and "0.0.0.0/0" not in line, "only for devices in private networks")
    expect("53317" not in line and pc.read("checkup", "firewall") == "", "and only what is switched on")
    pc.command("test-set", "localSend", "true")
    pc.call("checkup", "openFirewall")
    expect(until(lambda: any("any port 53317" in line for line in pc.lines())), "LocalSend needs a gap of its own")
    pc.command("test-set", "localSend", "false")
    pc.command("test-set", "quickShare", "true")
    expect(pc.read("checkup", "firewall") != "", "with something else switched on it is asked again")
    pc.call("checkup", "openFirewall", True)
    line = next(line for line in reversed(pc.lines()) if "firewall " in line)
    expect("any port 47821" in line and "any port 5353" in line and "53317" not in line, "for Quick Share as well, and for finding each other")
    pc.command("test-set", "quickShare", "false")
    places = [entry["place"] for entry in pc.read("checkup", "list")]
    expect(places == sorted(places), "in a fixed order")

    # the PC measures
    def answer(stream):
        request = stream.receive()[0]
        assert request["kind"] == "speed"
        stream.socket.settimeout(5)
        while True:
            try:
                question, data = stream.receive()
            except (ConnectionError, OSError, EOFError):
                return
            if question["what"] == "ping":
                time.sleep(0.004)
                stream.send({"what": "ping"})
            elif question["what"] == "take":
                size = len(data)
                while (piece := stream.receive())[0]["what"] == "take":
                    size += len(piece[1])
                stream.send({"what": "took", "bytes": size})
            elif question["what"] == "give":
                for _ in range(20):
                    stream.send({"what": "take"}, b"x" * 100_000)
                stream.send({"what": "over"})

    phone.streams.append(answer)
    pc.call("checkup", "measure")
    expect(pc.read("checkup", "speed")["state"] == "measuring", "it is measured")
    speed = until(lambda: (s := pc.read("checkup", "speed"))["state"] != "measuring" and s, 12)
    expect(speed and speed["state"] == "done" and 4 <= speed["delay"] < 60 and speed["out"] > 10 and speed["in"] > 10, f"to a result: {speed}")
    # a phone that goes away meanwhile
    phone.streams.append(lambda stream: stream.receive())
    pc.call("checkup", "measure")
    expect(until(lambda: pc.read("checkup", "speed")["state"] == "failed", 12), "an interrupted one says so")

    # the phone measures
    stream = Connection(phone.identity)
    stream.send({"kind": "speed"})
    stream.send({"what": "ping"})
    expect(stream.receive()[0]["what"] == "ping", "the PC answers")
    for _ in range(5):
        stream.send({"what": "take"}, b"x" * 200_000)
    stream.send({"what": "over"})
    expect(stream.receive()[0] == {"what": "took", "bytes": 1_000_000}, "counts what it gets")
    began = time.monotonic()
    stream.send({"what": "give", "ms": 300})
    size = 0
    while (piece := stream.receive())[0]["what"] == "take":
        size += len(piece[1])
    expect(size > 1_000_000 and 0.25 < time.monotonic() - began < 2, "and gives as long as it is asked to")
    stream.send({"what": "give", "ms": 10_000_000})
    began = time.monotonic()
    while stream.receive()[0]["what"] == "take":
        pass
    expect(time.monotonic() - began < 5, "but not for ever")


def switches(pc, phone, desktop):
    """The settings that no other group looks at, switched away from their usual state."""
    notes = desktop.notifications

    def switch(key, value):
        pc.command("test-set", key, value)

    switch("openLinks", "false")
    phone.say("link", url="https://example.org/later")
    note = until(lambda: notes.find("Link from Test phone"))
    expect(note and "example.org/later" in note["body"] and not pc.noted("open https", 0.3), "links wait in a notification")
    notes.press(note, "open")
    expect(pc.noted("open https://example.org/later"), "and open from there")

    phone.say("clipboard", text="copied an hour ago", age=3_600_000)
    phone.say("clipboard", text="copied just now", age=400)
    expect(pc.noted("copy text/plain copied just now") and not pc.noted("copy text/plain copied an hour ago", 0), "what the phone has had for long does not take the place of what is here")
    phone.say("clipboard", text="copied before that", age=60_000)
    phone.say("clipboard", text="copied after that", age=0)
    expect(pc.noted("copy text/plain copied after that") and not pc.noted("copy text/plain copied before that", 0), "and the newer one stays")
    switch("clipboardFromPhone", "false")
    phone.say("clipboard", text="by itself")
    phone.say("clipboard", text="sent on purpose", asked=True)
    expect(pc.noted("copy text/plain sent on purpose") and not pc.noted("copy text/plain by itself", 0), "the clipboard only comes when it is sent on purpose")

    switch("lowBattery", "false")
    phone.say("battery", level=7, charging=False)
    until(lambda: "battery 7%" in pc.command("status")[1])
    expect(not notes.find("needs charging"), "no word about the battery")
    phone.say("battery", level=-1)
    expect(until(lambda: "battery" not in pc.command("status")[1]), "a phone can keep its battery level to itself")

    music = Player("music", "Music")
    until(lambda: phone.wait("players", 0.3)[0])
    switch("pauseOnCall", "false")
    phone.say("call", state="ringing", number="030123", name="Anna")
    expect(until(lambda: notes.find("Anna")) and music.calls == [], "music goes on during a call")
    phone.say("call", state="over", number="030123", name="Anna")
    switch("showCalls", "false")
    phone.say("call", state="ringing", number="030456", name="Ben")
    until(lambda: pc.read("calls", "state") == "ringing")
    expect(not notes.find("Ben"), "calls stay on the phone")
    phone.say("call", state="over", number="030456", name="Ben")

    switch("quietApps", "Chat")
    base = {"package": "x", "time": int(time.time() * 1000), "clearable": True, "text": ""}
    phone.say("notification", key="1", app="Chat", title="From the chat", **base)
    phone.say("notification", key="2", app="Mail", title="From the mail", **base)
    expect(until(lambda: notes.find("From the mail")) and not notes.find("From the chat"), "one app without pop-ups")
    expect(len(pc.read("notifications", "list")) == 2, "it is in the list all the same")

    saver = ScreenSaver()
    identity = phone.identity
    expect(identity.connect(), "the phone steers")
    identity.event(6, struct.pack(">HHHB", 1, 1, 0, 1))
    identity.deliver()
    expect(pc.noted("pen 1 1") and not saver.held, "the screen may go dark")
    switch("keepAwake", "true")
    expect(until(lambda: list(saver.held.values()) == ["Symbolon"]), "or stays on while the phone steers")
    switch("keepAwake", "false")
    expect(until(lambda: not saver.held), "until it is switched off")

    # somebody tries one code after the other
    pc.call("app", "openPairing")
    guesser = pointer.Phone()

    def attempt():
        answer = guesser.ask(pointer.packet(0x10, guesser.id, os.urandom(32), pointer.string("Guesser")), 0x11)
        return answer[16] if answer else None

    tries = [attempt() for _ in range(6)]
    expect(tries == [0, 0, 0, 0, 0, 1], f"after five attempts pairing is closed: {tries}")
    expect(until(lambda: pc.read("app", "pairingOpen") is False), "the window knows it, too")
    pc.call("app", "openPairing")
    expect(attempt() == 0, "and it can be opened again")


class Screen:
    """The phone's side of one terminal: what the shell has said, and how to talk to it."""

    def __init__(self, phone, sign=None, **request):
        self.stream = Connection(phone.identity)
        self.stream.send({"kind": "terminal", "columns": 80, "rows": 24, **request})
        self.first = self.stream.receive()[0]
        self.asked = "challenge" in self.first
        self.said = b""
        self.sizes = []  # with the byte from which on it has it
        self.exit = None
        self.over = False
        if self.asked:
            text = b"symbolon terminal" + phone.identity.pc_id + phone.identity.id + bytes.fromhex(self.first["challenge"])
            self.stream.send({"signature": sign(text).hex()})
            self.first = self.stream.receive()[0]
        self.grant = self.first.get("grant")
        self.opened = self.stream.receive()[0] if self.first.get("ok") else self.first
        self.ok = self.opened["ok"]
        self.number = self.opened.get("number")
        self.at = self.opened.get("at", 0)
        self.confirming = True
        if self.ok:
            self.stream.socket.settimeout(None)
            threading.Thread(target=self.listen, daemon=True).start()

    def listen(self):
        try:
            while True:
                piece = self.stream.read()
                if piece[0] == 0:
                    self.said += piece[1:]
                    self.at += len(piece) - 1
                    if self.confirming:
                        self.stream.write(b"\x02" + struct.pack(">Q", self.at))
                elif piece[0] == 2:
                    self.sizes.append((self.at, *struct.unpack(">HH", piece[1:])))
                else:
                    self.exit = struct.unpack(">I", piece[1:])[0]
        except (ConnectionError, OSError):
            self.over = True

    def type(self, text):
        self.stream.write(b"\x00" + text.encode())

    def size(self, columns, rows):
        self.stream.write(b"\x01" + struct.pack(">HH", columns, rows))

    def shows(self, text, seconds=5.0):
        return bool(until(lambda: text.encode() in self.said, seconds))

    def leave(self):
        self.stream.socket.shutdown(2)
        self.stream.socket.close()


def terminal(pc, phone, desktop):
    notes = desktop.notifications

    def key():
        private, public = pointer.key_pair()
        return (lambda text: private.sign(text, ec.ECDSA(hashes.SHA256()))), public

    sign, public = key()
    other, _ = key()
    expect(phone.wait("terminals", allowed=False)[0], "no phone may open a terminal at first")
    refused = Screen(phone, sign)
    expect(not refused.asked and refused.first == {"ok": False, "allowed": False, "error": "This PC does not allow it"}, "and is refused")

    phone.say("terminal-ask", key=public.hex())
    note = until(lambda: notes.find("Allow a terminal on Test phone?"))
    expect(note and labels(note).get("allow") == "Allow", "the PC asks whether it may")
    expect(not Screen(phone, sign).ok, "asking is not enough")
    notes.press(note, "allow")
    expect(phone.wait("terminals", allowed=True)[0], "the phone learns that it may")
    kept = json.load(open(os.path.join(pc.folder, "devices.json")))
    expect(public.hex() in json.dumps(kept), "the permission is kept")

    wrong = Screen(phone, other)
    expect(wrong.asked and not wrong.ok and "owner" in wrong.first["error"], "another key opens nothing")
    broken = Screen(phone, lambda text: b"")
    expect(broken.asked and not broken.ok, "nor does an empty signature")
    replayed = Screen(phone, lambda text: sign(text[:-32] + bytes(32)))
    expect(replayed.asked and not replayed.ok, "nor one for another number")

    one = Screen(phone, sign)
    expect(one.ok and one.number == 1 and one.opened["fresh"] is False, "the right one does")
    expect(until(lambda: notes.find("Terminal opened")), "which can be seen on the PC")
    one.type("echo $((6*7)) $TERM $(pwd)\n")
    expect(one.shows("42 xterm-256color " + os.path.realpath(pc.folder + "/home")), "a shell in the home folder answers")
    one.type("tty; stty size\n")
    expect(one.shows("/dev/pts/") and one.shows("24 80"), "in a terminal of the right size")
    one.size(50, 30)
    one.type("stty size; ls /proc/self/fd | tr '\\n' ' '; echo end\n")
    expect(one.shows("30 50"), "which can change")
    expect(one.shows("0 1 2 3 end"), "nothing of the program is open in it")
    one.type("printf 'gr\\303\\274n\\n'; sleep 60\n")
    expect(one.shows("grün\r\n"), "any character comes through")
    one.type("\x03")
    one.type("echo st''opped\n")
    expect(one.shows("stopped"), "Ctrl+C stops what is running")
    expect(until(lambda: [s["shown"] for s in pc.read("terminal", "shells")] == [True]), "the window lists it")

    # the connection breaks off and comes back
    one.type("(sleep 0.6; echo later) &\n")
    time.sleep(0.2)
    before = one.at
    one.leave()
    expect(until(lambda: [s["shown"] for s in pc.read("terminal", "shells")] == [False]), "it goes on without a connection")
    time.sleep(0.8)
    again = Screen(phone, sign, number=1, have=before, grant=one.grant)
    expect(again.ok and not again.asked and again.number == 1 and not again.opened["fresh"], "and is shown again without a new signature")
    expect(again.shows("later") and b"stopped" not in again.said, "only what the phone does not know yet is sent")
    whole = Screen(phone, sign, number=1, have=0, grant=one.grant)
    expect(whole.shows("stopped") and until(lambda: again.over), "a second view takes the place of the first")
    expect([size[1:] for size in whole.sizes][:2] == [(80, 24), (50, 30)] and whole.sizes[0][0] == 0 and b"24 80" in whole.said[:whole.sizes[1][0]] and b"30 50" in whole.said[whole.sizes[1][0]:],
           f"with the sizes it had, each at its place: {whole.sizes}")
    expect(one.sizes == [], "which a new terminal does not need")
    beyond = Screen(phone, sign, number=1, have=10**9, grant=one.grant)
    expect(beyond.ok and beyond.opened["fresh"] and beyond.shows("stopped"), "a place that does not exist begins at the start")
    forged = Screen(phone, other, number=1, grant=os.urandom(32).hex())
    expect(forged.asked and not forged.ok, "an invented grant is worth nothing")

    # much at once: it waits for the phone, and Ctrl+C works at once
    two = Screen(phone, sign, grant=one.grant)
    expect(two.ok and two.number == 2, "a second terminal")
    two.type("echo ready\n")
    two.shows("ready\r\n")
    two.confirming = False
    begin = len(two.said)
    two.type("yes 0123456789\n")
    time.sleep(1)
    expect(100_000 < len(two.said) - begin < 200_000, f"not more on the way than fits: {len(two.said) - begin}")
    two.confirming = True
    two.stream.write(b"\x02" + struct.pack(">Q", two.at))
    until(lambda: len(two.said) > 3_000_000, 6)
    begin = time.monotonic()
    two.type("\x03")
    two.type("echo q''uick\n")
    expect(two.shows("quick") and time.monotonic() - begin < 1.5, f"Ctrl+C is quick: {time.monotonic() - begin:.2f} s")
    expect(len(two.said) > 3_000_000 and two.said.count(b"0123456789\r\n") > 200_000, "nothing is lost on the way")
    two.type("exit 3\n")
    expect(until(lambda: two.exit == 3), "the phone learns how it has ended")
    expect(until(lambda: len(pc.read("terminal", "shells")) == 1), "and it leaves the list")
    two.leave()
    gone = Screen(phone, sign, number=2, grant=one.grant)
    expect(until(lambda: not Screen(phone, sign, number=2, grant=one.grant).ok) and gone, "one that is over cannot be shown again")

    # something that does not want to end
    three = Screen(phone, sign, grant=one.grant)
    three.type("trap '' HUP; echo st''ubborn\n")
    expect(three.shows("stubborn"), "a shell that ignores the end")
    phone.say("terminal-end", number=three.number)
    expect(until(lambda: three.exit is not None, 5), "is ended all the same")
    expect(phone.wait("terminals", 5, allowed=True)[0], "the phone hears about changes")

    # the permission is taken away
    expect(pc.call("terminal", "allow", False), "the permission is taken away")
    expect(until(lambda: beyond.exit is not None or beyond.over, 5), "which closes what is open")
    expect(until(lambda: pc.read("terminal", "shells") == []), "all of it")
    expect(not Screen(phone, sign, grant=one.grant).ok, "and nothing opens any more")
    expect(public.hex() not in open(os.path.join(pc.folder, "devices.json")).read(), "it is forgotten")
    expect(pc.call("terminal", "allow", True) and Screen(phone, sign).ok, "it can be given again in the settings")


FORMAT, PICTURE, KEY, SOUND, SEEN, WANT_KEY, CHANGE, END, ALIVE = range(9)


def film(size, frames=30, colour="red"):
    """Pictures as the encoder of a phone makes them: the first one stands on its own, the others build on it."""
    data = subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"color={colour}:s={size}:r=30,drawbox=x=0:y=0:w=iw/2:h=ih/2:c=blue:t=fill", "-frames:v", str(frames),
                           "-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency", "-g", "999", "-x264-params", "aud=1:threads=1", "-pix_fmt", "yuv420p",
                           "-colorspace", "bt709", "-f", "h264", "-"], capture_output=True, check=True).stdout
    return [b"\0\0\0\1\x09" + part for part in data.split(b"\0\0\0\1\x09")[1:]]


class Film:
    """The phone's end of a media stream."""

    def __init__(self, stream):
        self.stream = stream
        self.number = 0
        self.arrived = []
        self.request = stream.receive()[0]

    def agree(self):
        self.stream.send({"ok": True})
        threading.Thread(target=self.listen, daemon=True).start()

    def listen(self):
        try:
            while True:
                packet = self.stream.read()
                self.arrived.append((packet[0], packet[1:]))
        except (ConnectionError, OSError):
            self.arrived.append((None, b""))

    def send(self, kind, data=b"", time=0):
        self.number += 1
        self.stream.write(struct.pack(">BII", kind, self.number, time & 0xFFFFFFFF) + data)

    def format(self, **what):
        self.send(FORMAT, json.dumps(what).encode())

    def play(self, pictures, start=0):
        for i, picture in enumerate(pictures):
            self.send(PICTURE if i else KEY, picture, start + i * 33_333)

    def seen(self):
        return [struct.unpack(">I", data)[0] for kind, data in self.arrived if kind == SEEN]

    def kinds(self):
        return [kind for kind, _ in self.arrived]


def colour_at(path, x, y):
    data = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-vf", f"crop=1:1:iw*{x}:ih*{y}", "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], capture_output=True).stdout
    return tuple(data[:3])


def near(colour, wanted):
    return len(colour) == 3 and all(abs(a - b) < 14 for a, b in zip(colour, wanted))


def mirror(pc, phone, desktop):
    films = []

    def begin():
        phone.streams.append(lambda stream: films.append(Film(stream)))
        before = len(films)
        expect(pc.call("mirror", "start"), "the screen is asked for")
        return until(lambda: films[before] if len(films) > before else None)

    # --- nobody agrees
    film_ = begin()
    expect(film_.request["kind"] == "screen" and film_.request["size"] == 1600 and film_.request["sound"], "the request says what it should be like")
    expect(pc.read("mirror", "state") == "asking", "it waits for the answer")
    film_.stream.send({"ok": False, "error": "refused"})
    expect(until(lambda: pc.read("mirror", "state") == "off") and "Nobody agreed" in pc.read("mirror", "problem"), "a refusal is told")

    # --- a picture
    upright = film("432x960")
    film_ = begin()
    film_.agree()
    film_.format(width=432, height=960, screenWidth=1080, screenHeight=2400, sound=True)
    film_.play(upright[:10])
    expect(until(lambda: pc.read("mirror", "state") == "running"), "it runs")
    expect(until(lambda: film_.seen() == list(range(1, 12))), "every packet is confirmed, in order")
    expect(pc.read("mirror", "format")["height"] == 960, "the size is known")
    expect(pc.call("mirror", "capture"), "a picture is saved")
    shot = until(lambda: next(iter(glob.glob(pc.downloads + "/*.png")), None))
    expect(shot and near(colour_at(shot, 0.2, 0.2), (0, 0, 255)) and near(colour_at(shot, 0.8, 0.8), (255, 0, 0)), f"it shows the right colours: {shot and colour_at(shot, 0.8, 0.8)}")
    expect(until(lambda: desktop.notifications.find("Picture saved")), "and that is told")

    # --- damaged and missing pictures
    film_.arrived.clear()
    film_.send(PICTURE, b"\0\0\0\1\x41" + os.urandom(900))
    expect(until(lambda: WANT_KEY in film_.kinds()), "after a damaged picture it asks for a new start")
    film_.arrived.clear()
    film_.send(PICTURE, upright[11])
    expect(until(lambda: WANT_KEY in film_.kinds()), "and does not go on before it comes")

    # --- recording, with a turn of the phone in the middle
    film_.arrived.clear()
    expect(pc.call("mirror", "record", True), "a recording begins")
    expect(until(lambda: WANT_KEY in film_.kinds()), "it needs a picture that stands on its own")
    lying = film("960x432", colour="green")
    tone = b"".join(struct.pack("<hh", 8000 if i // 50 % 2 else -8000, 0) for i in range(480))
    now = 0xFFFFFFFF - 400_000  # the clock runs over in between
    for i in range(30):
        film_.send(PICTURE if i else KEY, upright[i], now + i * 33_333)
        for j in range(3):
            film_.send(SOUND, tone, now + i * 33_333 + j * 10_000 + (i * 3 + j) * 1111 // 1000)
    film_.format(width=960, height=432, screenWidth=2400, screenHeight=1080, sound=True)
    film_.play(lying, now + 1_100_000)
    expect(until(lambda: pc.read("mirror", "format")["width"] == 960), "the phone has been turned")
    expect(until(lambda: film_.seen() and film_.seen()[-1] == film_.number), "everything has arrived")
    expect(pc.read("mirror", "recording") is True, "it is recording")
    expect(pc.call("mirror", "record", False), "the recording ends")
    videos = until(lambda: len(glob.glob(pc.downloads + "/*.mp4")) == 2 and sorted(glob.glob(pc.downloads + "/*.mp4"), key=os.path.getmtime)) or []
    expect(len(videos) == 2, "each way of holding the phone has a file of its own")
    for path, width in zip(videos, (432, 960)):
        about = json.loads(subprocess.run(["ffprobe", "-v", "error", "-count_frames", "-show_streams", "-show_format", "-of", "json", path], capture_output=True, text=True).stdout)
        video = next(s for s in about["streams"] if s["codec_type"] == "video")
        expect(video["width"] == width and int(video["nb_read_frames"]) == 30, f"{width} wide with {video.get('nb_read_frames')} pictures")
        expect(0.9 < float(video["duration"]) < 1.1, f"it lasts a second: {video['duration']}")
        expect(width == 960 or any(s["codec_type"] == "audio" for s in about["streams"]), "with the sound that came")
        bad = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-f", "null", "-"], capture_output=True, text=True).stderr
        expect(not bad, "nothing is wrong with the file" + bad[:200])

    # --- pause, sizes, the end
    film_.arrived.clear()
    pc.command("test-shot", "control", pc.folder + "/screen.png", "1100", "760")
    pc.command("test-shot", "overview", pc.folder + "/x.png", "900", "600")
    changes = [json.loads(data) for kind, data in film_.arrived if kind == CHANGE]
    expect({"pause": True} in changes, f"away from the page, the phone pauses: {changes}")
    film_.send(END, b"locked")
    expect(until(lambda: pc.read("mirror", "state") == "off") and "locked" in pc.read("mirror", "problem"), "the phone says why it has ended")

    # --- It is ended while a picture is on its way, which is ready right after that. While the program saves a large one, both line up
    large = film("2160x3840", 8)
    for i in range(6):
        film_ = begin()
        film_.agree()
        film_.format(width=2160, height=3840, sound=False)
        film_.play(large[:3])
        until(lambda: pc.read("mirror", "state") == "running" and len(film_.seen()) >= 4)
        presses = [threading.Thread(target=pc.call, args=["mirror", what]) for what in ("capture", "stop")]
        for press in presses:
            press.start()
            time.sleep(0.03)
        time.sleep(0.02 * i)
        film_.send(PICTURE, large[3], 100_000)
        for press in presses:
            press.join()
        time.sleep(0.1)
    expect(pc.read("mirror", "state") == "off", "a picture that comes too late harms nobody")

    # --- in a window of its own
    film_ = begin()
    film_.agree()
    film_.format(width=432, height=960, screenWidth=1080, screenHeight=2400, sound=False)
    film_.play(upright[:3])
    until(lambda: pc.read("mirror", "state") == "running")
    expect(pc.call("app", "openMirror"), "a window of its own")
    code, text = pc.command("test-shot", "mirror", pc.folder + "/mirror.png", "0", "0")
    expect(code == 0 and os.path.exists(pc.folder + "/mirror.png"), "it can be seen: " + text)
    film_.arrived.clear()
    pc.call("app", "windowClosed")
    time.sleep(0.3)
    expect(pc.read("mirror", "state") == "running", "it stays when the main window is closed")
    pc.call("app", "closeMirror", False)
    expect(until(lambda: pc.read("mirror", "state") == "off") and until(lambda: END in film_.kinds() or None in film_.kinds()), "and ends with its own window")

    # --- the connection breaks, and the program ends in the middle
    film_ = begin()
    film_.agree()
    film_.format(width=432, height=960, sound=False)
    film_.play(upright[:3])
    until(lambda: pc.read("mirror", "state") == "running")
    pc.call("app", "openMirror")
    before = len(films)
    phone.streams.append(lambda stream: films.append(Film(stream)))
    film_.stream.socket.shutdown(socket.SHUT_RDWR)  # closing alone waits for the thread that reads from it
    expect(until(lambda: "interrupted" in (pc.read("mirror", "problem") or "")) and pc.read("mirror", "waiting") is True, "a broken connection is told")
    expect(pc.command("test-shot", "mirror", pc.folder + "/waiting.png", "0", "0")[0] == 0, "and its window stays")
    expect(until(lambda: len(films) > before, 5), "then the phone is asked once more")
    film_ = films[-1]
    film_.agree()
    film_.format(width=432, height=960, sound=False)
    film_.play(upright[:3])
    expect(until(lambda: pc.read("mirror", "state") == "running") and pc.read("mirror", "waiting") is False and pc.read("mirror", "problem") == "", "and it goes on")

    # the phone is away for so long that it comes back with a new connection, and this one says nothing any more
    time.sleep(5.3)
    before = len(films)
    back = Phone(phone.identity)
    back.streams.append(lambda stream: films.append(Film(stream)))
    expect(until(lambda: len(films) > before, 3), "it goes on over the new connection at once")
    expect(until(lambda: None in film_.kinds()) and END not in film_.kinds(), "and nobody says that the old one was stopped, or the phone would ask its user again")
    films[-1].agree()
    until(lambda: pc.read("mirror", "state") == "running")
    films[-1].stream.socket.shutdown(socket.SHUT_RDWR)
    until(lambda: pc.read("mirror", "waiting"))
    pc.call("app", "closeMirror", False)
    time.sleep(2)
    expect(pc.read("mirror", "waiting") is False and pc.read("mirror", "state") == "off", "whoever closes the window does not wait for it")
    before = len(films)
    back.streams.append(lambda stream: films.append(Film(stream)))
    pc.call("mirror", "start")
    until(lambda: len(films) > before)
    films[-1].agree()
    films[-1].format(width=432, height=960, sound=False)
    films[-1].play(upright[:3])
    until(lambda: pc.read("mirror", "state") == "running")


INPUT, STATE = 9, 10


def helper(pc, phone, desktop):
    """The PC starts it with adb, which is a script here."""
    log, devices, answer = (os.path.join(pc.folder, name) for name in ("adb.log", "adb.devices", "adb.answer"))

    def cable(text, says="begun"):
        for path, content in ((answer, says), (devices, "List of devices attached\n" + text)):
            with open(path, "w") as file:
                file.write(content)

    def called():
        return open(log).read().splitlines() if os.path.exists(log) else []

    read = lambda name: pc.read("helper", name)
    secret = "0123456789abcdef" * 2
    cable("")
    expect(read("state") == "" and not pc.call("helper", "nothing"), "an app that does not know about it says nothing")
    phone.say("can", helper="none", windows="yes")
    expect(until(lambda: read("state") == "none") and not read("starting"), "there is none, and nobody starts one")

    pc.call("helper", "start")
    expect(phone.wait("helper-wanted")[0] and read("starting") and read("waits") == "cable", "it asks the phone for its word")
    for bad in ("", "short", secret[:-1] + ";", secret.upper(), secret + "0", secret + "\n"):
        phone.say("helper-secret", secret=bad)
    time.sleep(0.3)
    expect(not called(), "nothing that could be a command gets into the command line")
    phone.say("helper-secret", secret=secret)
    expect(until(lambda: "devices" in called()), "adb looks for the phone")
    cable("SERIAL\tunauthorized\n")
    expect(until(lambda: read("waits") == "allow", 4), "somebody has to allow this PC on the phone")
    cable("SERIAL\tdevice\nOTHER\toffline\n")
    expect(until(lambda: any("shell" in line for line in called()), 4), "then it is started")
    line = next(line for line in called() if "shell" in line)
    expect(line.startswith("-s SERIAL shell ") and f"HelperMain {secret} " in line and "setsid" in line, f"without the cable, it goes on: {line}")
    expect(until(lambda: read("waits") == "phone") and sum("shell" in line for line in called()) == 1, "once")
    phone.say("can", helper="yes", windows="yes")
    expect(until(lambda: read("state") == "yes") and not read("starting") and read("problem") == "", "and is there")
    pc.call("helper", "start")
    expect(not phone.wait("helper-wanted", 0.4)[0], "nobody needs a second one")

    # --- after a restart of the phone
    cable("")
    phone.say("can", helper="gone", windows="yes")
    expect(phone.wait("helper-wanted")[0], "after it has gone, the PC tries by itself")
    phone.say("helper-secret", secret=secret)
    # what ends the helper often ends the way over the cable as well, which is back a moment later
    expect(until(lambda: called().count("devices") > 1, 4) and read("starting"), "a cable may only be away for a moment")
    expect(until(lambda: read("starting") is False, 10) and read("problem") == "", "and does not talk about it when there is no cable")
    phone.say("can", helper="none", windows="yes")
    until(lambda: read("state") == "none")
    phone.say("can", helper="gone", windows="yes")
    until(lambda: read("state") == "gone")
    expect(not phone.wait("helper-wanted", 0.4)[0], "once for each connection")
    phone.say("battery", level=50, charging=False)
    expect(not phone.wait("helper-wanted", 0.4)[0], "a phone without a cable is left alone")
    phone.say("battery", level=50, charging=True)
    expect(phone.wait("helper-wanted")[0], "and when it is plugged in, this may be the cable")
    phone.say("helper-secret", secret=secret)
    before = called().count("devices")
    expect(until(lambda: called().count("devices") > before + 1, 4) and read("starting"), "which adb sees a moment later")
    pc.call("helper", "cancel")
    phone.say("battery", level=51, charging=True)
    expect(not phone.wait("helper-wanted", 0.4)[0], "but not again with every percent")

    # --- what can go wrong
    def attempt():
        phone.arrived.clear()
        pc.call("helper", "start")
        phone.wait("helper-wanted")
        phone.say("helper-secret", secret=secret)

    cable("SERIAL\tdevice\n")
    attempt()
    expect(until(lambda: not read("starting"), 7) and "did not start on the phone" in read("problem"), "a helper that does not come is told")
    cable("SERIAL\tno permissions (user in plugdev group; are your udev rules wrong?); see [http://developer.android.com]\n")
    attempt()
    expect(until(lambda: "may not talk to the phone" in read("problem"), 5), "so are missing rights on this PC")
    cable("SERIAL\tdevice\n", "missing")
    attempt()
    expect(not until(lambda: read("waits") == "phone", 1) and read("starting"), "a phone without the app is not the right one")
    pc.call("app", "askForHelper", None)
    code, text = pc.command("test-shot", "apps", pc.folder + "/guide.png", "900", "640")
    expect(code == 0, "the guide can be seen " + text)
    pc.call("helper", "cancel")
    expect(not read("starting") and read("problem") == "", "it can be left")

    # --- what keeps it running
    state = {"helper": "yes", "windows": "yes", "helper-ends": "yes", "helper-wireless": "no"}
    pc.call("helper", "change", "stay")
    expect(not phone.wait("helper-change", 0.3)[0], "nothing can be changed without it")
    phone.say("can", **state)
    until(lambda: read("state") == "yes")
    code, text = pc.command("test-shot", "apps", pc.folder + "/offers.png", "900", "640")
    expect(code == 0, "the guide offers both " + text)
    pc.call("helper", "change", "stay")
    expect(phone.wait("helper-change", what="stay", on=True)[0] and read("changes") == "stay", "locking the phone need not end it")
    phone.say("can", **(state | {"helper-ends": "no"}))
    expect(until(lambda: read("changes") == ""), "the phone says that it has done it")
    pc.call("helper", "change", "wireless")
    expect(phone.wait("helper-change", what="wireless", on=True)[0] and read("changes") == "wireless", "it can come without a cable")
    phone.say("helper-refused")
    expect(until(lambda: read("changes") == "") and "not allowed" in read("problem"), "unless somebody says no there")
    pc.call("helper", "change", "wireless")
    state |= {"helper-ends": "no", "helper-wireless": "yes"}
    phone.say("can", **state)
    expect(until(lambda: read("changes") == "") and read("problem") == "", "or yes")

    # --- without a cable
    def afar(port, says):
        """It is gone, there is no cable, and the phone opens this port."""
        cable("", says)
        phone.arrived.clear()
        os.path.exists(log) and os.remove(log)
        phone.say("can", **(state | {"helper": "gone"}))
        phone.wait("helper-wanted")
        phone.say("helper-secret", secret=secret)
        wanted = phone.wait("helper-wanted", wireless=True)[0]
        expect(wanted and until(lambda: read("waits") == "wireless"), "without a cable, the phone is asked for the other way")
        phone.say("helper-secret", secret=secret, port=port)
        return wanted

    wanted = afar(37001, "connected to 127.0.0.1:37001")
    expect(wanted["quiet"] is True, "and hears that nobody waits for it")
    expect(until(lambda: "connect 127.0.0.1:37001" in called()), f"the PC goes there: {called()}")
    cable("127.0.0.1:37001\tdevice\n")
    expect(until(lambda: any(line.startswith("-s 127.0.0.1:37001 shell ") and f"HelperMain {secret} " in line for line in called()), 4), "and starts it")
    phone.say("can", **state)
    expect(until(lambda: read("state") == "yes") and until(lambda: "disconnect 127.0.0.1:37001" in called()), "and leaves again")
    for port in (0, 80, 70000, "37001; reboot"):
        afar(port, "")
        expect(until(lambda: not read("starting")) and not any(line.startswith("connect") for line in called()) and read("problem") == "", f"{port} is no way")
        phone.say("can", **state)
        until(lambda: read("state") == "yes")
    afar(37001, "failed to authenticate to 127.0.0.1:37001")
    until(lambda: not read("starting"), 5)
    phone.arrived.clear()
    pc.call("helper", "start")
    phone.wait("helper-wanted")
    phone.say("helper-secret", secret=secret)
    expect(phone.wait("helper-wanted", wireless=True, quiet=False)[0], "whoever waits for it may be asked on the phone")
    phone.say("helper-secret", secret=secret, port=37001)
    expect(until(lambda: "does not know this PC any more" in read("problem"), 5), "a phone that has forgotten this PC is told")
    phone.arrived.clear()
    pc.call("helper", "start")
    phone.wait("helper-wanted")
    phone.say("helper-secret", secret=secret)
    phone.wait("helper-wanted", wireless=True)
    phone.say("helper-secret", secret=secret, port=0)
    expect(until(lambda: read("waits") == "cable") and read("starting"), "the cable is always another way")
    pc.call("helper", "cancel")

    # --- the switches that need it
    phone.say("controls", can={"wifi": "helper", "torch": "yes"}, state={"wifi": True, "torch": False})
    expect(until(lambda: pc.read("controls", "can") == {"wifi": "helper", "torch": "yes"}), "without it, a switch says what is missing")
    pc.command("test-shot", "overview", pc.folder + "/x.png", "900", "640")


def app_windows(pc, phone, desktop):
    films = []

    def expected():
        phone.streams.append(lambda stream: films.append(Film(stream)))
        before = len(films)
        return lambda: until(lambda: films[before] if len(films) > before else None)

    def changes(film_):
        return [json.loads(data) for kind, data in film_.arrived if kind == CHANGE]

    window = lambda name: pc.read("window", name)
    phone.say("can", helper="none", windows="yes")
    pc.call("apps", "watch", True)
    phone.say("apps", apps=[{"id": "a/.A", "name": "Älpler", "own": True}, {"id": "b/.B", "name": "Zebra", "own": True}])
    phone.say("app-icon", PNG, id="a/.A")
    until(lambda: pc.read("apps", "loaded") and "a/.A" in pc.read("apps", "icons"))
    pc.call("helper", "start")
    expect("adb" in pc.read("helper", "problem") and not pc.read("helper", "starting"), "without adb, the PC says what is missing")
    pc.call("apps", "open", "a/.A")
    expect(phone.wait("app-start", id="a/.A")[0] and window("state") is None, "without the helper, the app opens on the phone")

    # --- it opens
    phone.say("can", helper="yes", windows="yes")
    until(lambda: pc.read("helper", "state") == "yes")
    next_ = expected()
    pc.call("apps", "open", "a/.A")
    film_ = next_()
    asked = film_.request
    expect(asked["kind"] == "app" and asked["app"] == "a/.A" and asked["density"] == 160 and asked["width"] > 200 and asked["height"] > asked["width"] and asked["sound"] is True, f"the phone hears how large it is: {asked}")
    expect(window("name") == "Älpler" and window("state") == "asking" and window("icon").startswith("data:"), "the window has its name and its picture")
    film_.agree()
    size = (asked["width"] // 16 * 16, asked["height"] // 16 * 16)
    film_.format(width=size[0], height=size[1], sound=False)
    film_.play(film(f"{size[0]}x{size[1]}")[:5])
    expect(until(lambda: window("state") == "running") and until(lambda: len(film_.seen()) == 6), "it runs")
    code, text = pc.command("test-shot", "app", pc.folder + "/app.png", "0", "0")
    expect(code == 0 and near(colour_at(pc.folder + "/app.png", 0.75, 0.8), (255, 0, 0)), "and shows the app " + text)

    # --- mouse, keyboard, size
    film_.arrived.clear()
    pc.call("window", "input", "press", {"code": 4, "meta": 0})
    pc.call("window", "input", "text", {"text": "Grüße 😀"})
    expect(until(lambda: len(changes(film_)) == 2) and changes(film_) == [{"input": {"kind": "press", "code": 4, "meta": 0}}, {"input": {"kind": "text", "text": "Grüße 😀"}}], f"what is typed arrives: {changes(film_)}")
    film_.arrived.clear()
    pc.command("test-shot", "app", pc.folder + "/app.png", "612", "500")
    expect(until(lambda: changes(film_)) and changes(film_)[-1] == {"width": 600, "height": 448, "density": 160}, f"the app gets the size of the window: {changes(film_)}")
    film_.arrived.clear()
    pc.call("window", "enlarge", 1)
    expect(until(lambda: changes(film_)) and changes(film_)[-1]["density"] == 184, "larger letters")
    pc.call("window", "enlarge", 0)
    expect(until(lambda: changes(film_)[-1]["density"] == 160), "and as usual again")
    expect(pc.read("settings", "appWindows") == {"a/.A": {"width": 600, "height": 448, "zoom": 1, "above": False}}, "it is kept for the next time")

    # --- several, and the end
    pc.call("apps", "open", "a/.A")
    next_ = expected()
    pc.call("apps", "open", "b/.B")
    second = next_()
    expect(second.request["app"] == "b/.B" and len(films) == 2, "one window for each app")
    second.stream.send({"ok": False, "error": "locked"})
    expect(until(lambda: window("state") == "off") and "The phone is locked" in window("problem"), "a locked phone is told")
    pc.command("test-shot", "app", pc.folder + "/x.png", "0", "0")
    next_ = expected()
    pc.call("window", "again")
    second = next_()
    second.agree()
    second.format(width=320, height=640, sound=False)
    second.play(film("320x640")[:2])
    until(lambda: window("state") == "running")
    second.send(END, b"closed")
    expect(until(lambda: window("app") == "a/.A"), "its window goes when somebody leaves the app")
    film_.send(END, b"helper")
    expect(until(lambda: window("state") == "off") and "helper is not running" in window("problem"), "without the helper, the window says so")
    phone.say("can", helper="gone", windows="yes")
    until(lambda: pc.read("helper", "state") == "gone")
    pc.command("test-shot", "app", pc.folder + "/x.png", "0", "0")
    next_ = expected()
    pc.call("window", "again")
    film_ = next_()
    pc.call("app", "closeApp", None)
    expect(window("app") == "a/.A", "closing nothing closes nothing")

    # --- the phone is removed while its window is open
    pc.call("app", "forget", pc.read("phone", "id"))
    expect(until(lambda: window("app") is None), "no window without its phone")


def filming(pc, phone, thing, begin):
    """What the phone gets asked for when `begin` is done."""
    films = []
    phone.streams.append(lambda stream: films.append(Film(stream)))
    begin()
    found = until(lambda: films and films[0])
    expect(found, f"the phone is asked for its {thing}")
    return found


def camera(pc, phone, desktop):
    # --- begun here
    film_ = filming(pc, phone, "camera", lambda: pc.call("camera", "start"))
    expect({"kind": "camera", "size": 1920, "fps": 30, "rate": 9_000_000, "front": False, "fill": True, "turn": 0}.items() <= film_.request.items(), f"with what is set: {film_.request}")
    film_.agree()
    film_.format(width=1920, height=1080, sound=False)
    film_.send(STATE, json.dumps({"front": False, "both": True, "zoom": 1.0, "least": 0.5, "most": 8.0, "torch": False, "hasTorch": True, "turn": 0, "fill": True}).encode())
    pictures = film("1920x1080", 12)
    film_.play(pictures[:6])
    expect(until(lambda: pc.read("camera", "state") == "running") and until(lambda: pc.read("camera", "setting").get("most") == 8), "it runs, and what it can do is known")
    expect(until(lambda: len(film_.seen()) == film_.number), "pictures are confirmed even while nobody looks")
    expect(not pc.call("camera", "capture") or not glob.glob(pc.downloads + "/*.png"), "but not drawn")

    # --- changed here
    for what, value, key in (("front", True, "cameraFront"), ("zoom", 2.5, None), ("torch", True, None), ("turn", 90, "cameraTurn"), ("fill", False, "cameraFill")):
        film_.arrived.clear()
        pc.call("camera", "adjust", what, value)
        expect(until(lambda: {what: value} in [json.loads(data) for kind, data in film_.arrived if kind == CHANGE]), f"{what} goes to the phone")
        expect(not key or json.load(open(pc.folder + "/settings.json"))[key] == value, "and is kept")
    film_.arrived.clear()
    pc.call("camera", "adjust", "quality", "hd")
    expect(until(lambda: any(json.loads(data).get("size") == 1280 for kind, data in film_.arrived if kind == CHANGE)), "another quality")
    code, text = pc.command("test-shot", "camera", pc.folder + "/camera.png", "1100", "900")
    expect(code == 0 and near(colour_at(pc.folder + "/camera.png", 0.9, 0.3), (0, 0, 0)) is False, "the page can be seen " + text)
    film_.send(END, b"stopped")
    expect(until(lambda: pc.read("camera", "state") == "off") and "stopped on the phone" in pc.read("camera", "problem"), "it ends on the phone")

    def offer(kind):
        phone.send({"type": "cast-offer", "kind": kind})

    # --- begun on the phone
    film_ = filming(pc, phone, "camera", lambda: offer("camera"))
    expect(film_.request["front"] is True and film_.request["size"] == 1280 and film_.request["turn"] == 90 and film_.request["fill"] is False, "as it was set the last time")
    film_.stream.send({"ok": False, "error": "busy"})
    expect(until(lambda: "Another app" in (pc.read("camera", "problem") or "")), "another app is using it")
    film_ = filming(pc, phone, "camera", lambda: offer("camera"))
    film_.stream.send({"ok": False, "error": "missing"})
    expect(until(lambda: "no camera" in (pc.read("camera", "problem") or "")), "or there is none")

    # --- the microphone
    film_ = filming(pc, phone, "microphone", lambda: offer("microphone"))
    expect(film_.request["kind"] == "microphone" and film_.request["clear"] is True, "without noise")
    film_.agree()
    film_.format(sound=True, channels=1)
    film_.send(STATE, b'{"muted": true}')
    for i in range(20):
        film_.send(SOUND, bytes(960), i * 10_000)
    expect(until(lambda: pc.read("microphone", "state") == "running") and until(lambda: len(film_.seen()) == film_.number), "it can be heard")
    expect(until(lambda: pc.read("microphone", "setting").get("muted") is True), "it was muted on the phone")
    film_.send(STATE, b"rubbish")
    film_.send(STATE, b"[1, 2]")
    film_.send(SOUND, b"odd")
    pc.call("microphone", "stop")
    expect(until(lambda: END in film_.kinds() or None in film_.kinds()), "and ended here")
    offer("toaster")
    offer(None)


def virtual_camera(pc, phone, desktop):
    """Other programs see it. This needs a PipeWire of its own, without the devices of this computer."""
    env = pc.env | {"XDG_RUNTIME_DIR": pc.sound, "PIPEWIRE_RUNTIME_DIR": pc.sound}

    def look(name, count=3, wait=12, form="", target="symbolon-camera"):
        """What another program gets to see: files with its last picture."""
        path = os.path.join(pc.folder, name + ".png")
        command = f"gst-launch-1.0 -q pipewiresrc target-object={target} num-buffers={count} ! {form or 'video/x-raw'} ! videoconvert ! pngenc snapshot=false ! multifilesink location={path}"
        done = subprocess.run(["timeout", str(wait), *command.split()], env=env, capture_output=True, text=True)
        expect(done.returncode == 0, f"{name}: a program can look {done.stderr[-300:]}")
        return path

    # --- while it runs
    film_ = filming(pc, phone, "camera", lambda: pc.call("camera", "start"))
    film_.agree()
    film_.format(width=1920, height=1080, sound=False)
    pictures = film("1920x1080", 90)
    going = True

    def play():
        for i, picture in enumerate(pictures * 20):
            if not going:
                return
            film_.send(PICTURE if i % 90 else KEY, picture, i * 33_333)
            time.sleep(0.033)

    threading.Thread(target=play, daemon=True).start()
    expect(until(lambda: pc.read("camera", "offered")), "it is offered")
    for form in ("I420", "YUY2", "NV12"):
        shot = look("live-" + form, 6, form="video/x-raw,format=" + form)
        expect(near(colour_at(shot, 0.2, 0.2), (0, 0, 255)) and near(colour_at(shot, 0.8, 0.8), (255, 0, 0)), f"{form}: the right colours {colour_at(shot, 0.2, 0.2)} {colour_at(shot, 0.8, 0.8)}")
    size = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=width,height", "-of", "csv=p=0", shot], capture_output=True, text=True).stdout.strip()
    expect(size == "1920,1080", "in the size that was wanted " + size)
    expect(until(lambda: not pc.read("camera", "used")), "the end is noticed")
    names = subprocess.run(["pw-cli", "ls", "Node"], env=env, capture_output=True, text=True).stdout
    expect("Test phone" in names and "Video/Source" in names, "it has the name of the phone")
    going = False
    pc.call("camera", "stop")
    expect(until(lambda: not pc.read("camera", "offered")), "afterwards it is gone")

    # --- begun by a program
    pc.command("test-set", "cameraOffer", "true")
    expect(until(lambda: pc.read("camera", "offered")), "it can always be offered")
    films = []
    phone.streams.append(lambda stream: films.append(Film(stream)))
    program = subprocess.Popen(["gst-launch-1.0", "-q", "pipewiresrc", "target-object=symbolon-camera", "!", "videoconvert", "!", "pngenc", "snapshot=false", "!", "multifilesink", f"location={pc.folder}/wait.png"], env=env)
    expect(until(lambda: films), "a program looks, and the phone is asked")
    expect(until(lambda: os.path.exists(pc.folder + "/wait.png")), "meanwhile the program sees a hint")
    films[0].stream.send({"ok": False, "error": "refused"})
    expect(until(lambda: pc.read("camera", "state") == "off"), "nobody agreed")
    phone.streams.append(lambda stream: films.append(Film(stream)))
    time.sleep(1)
    expect(len(films) == 1 and pc.read("camera", "used"), "then it does not ask again and again")
    program.terminate()
    program.wait()
    expect(until(lambda: not pc.read("camera", "used")), "the program has gone")
    program = subprocess.Popen(["gst-launch-1.0", "-q", "pipewiresrc", "target-object=symbolon-camera", "!", "videoconvert", "!", "pngenc", "snapshot=false", "!", "fakesink"], env=env)
    expect(until(lambda: len(films) == 2), "the next one may ask again")
    films[1].agree()
    films[1].format(width=1920, height=1080, sound=False)
    films[1].play(pictures[:5])
    expect(until(lambda: pc.read("camera", "state") == "running"), "and this time it runs")
    program.terminate()
    program.wait()
    expect(until(lambda: pc.read("camera", "state") == "off", 8), "a moment after the last program has gone, the camera goes off")
    expect(pc.read("camera", "offered"), "but it is still offered")

    # --- the microphone
    film_ = filming(pc, phone, "microphone", lambda: pc.call("microphone", "start"))
    film_.agree()
    film_.format(sound=True, channels=1)
    going = True

    def hum():
        for i in range(3000):
            if not going:
                return
            film_.send(SOUND, b"".join(struct.pack("<h", 12000 if (i * 480 + n) // 48 % 2 else -12000) for n in range(480)), i * 10_000)
            time.sleep(0.0095)

    threading.Thread(target=hum, daemon=True).start()
    until(lambda: "symbolon-microphone" in subprocess.run(["pw-cli", "ls", "Node"], env=env, capture_output=True, text=True).stdout)
    path = pc.folder + "/voice.wav"
    done = subprocess.run(["timeout", "-s", "INT", "3", "pw-record", "--target", "symbolon-microphone", path], env=env, capture_output=True, text=True)
    loud = subprocess.run(["ffmpeg", "-i", path, "-af", "volumedetect", "-f", "null", "-"], capture_output=True, text=True).stderr
    level = re.search(r"mean_volume: (-?[\d.]+)", loud)
    expect(level and float(level[1]) > -16, f"a program hears the phone: {level and level[0]} {done.stderr[-200:]}")
    pc.command("test-set", "cameraOffer", "false")
    expect(until(lambda: not pc.read("camera", "offered")), "no longer offered")
    going = False


def device_camera(pc, phone, desktop):
    """The camera as a device. Only for tests/vm.sh, since it needs a kernel module: tests/vm.sh python3 tests/features.py build/symbolon device_camera"""
    if socket.gethostname() != "(none)" and os.path.exists("/etc/machine-id") and os.path.exists("/home"):
        sys.exit("This one runs in tests/vm.sh")
    helper = "/usr/lib/symbolon/symbolon-camera"

    def names():
        return {os.path.basename(os.path.dirname(path)): open(path).read().strip() for path in glob.glob("/sys/class/video4linux/video*/name")}

    def run(word):
        return subprocess.run([helper, word], capture_output=True, text=True)

    def everywhere():
        pc.call("camera", "look")
        time.sleep(0.5)
        return pc.read("camera", "everywhere")

    expect(everywhere() == "", "without the helper, nothing is offered")
    os.makedirs(os.path.dirname(helper))
    shutil.copy(os.path.join(os.path.dirname(pc.program), "symbolon-camera"), helper)
    expect(everywhere() == "setup", "with it, it can be set up")

    # --- next to the camera of another program
    os.makedirs("/etc/modprobe.d", exist_ok=True)
    with open("/etc/modprobe.d/obs.conf", "w") as file:
        file.write('options v4l2loopback devices=1 video_nr=10 exclusive_caps=1 card_label="OBS Virtual Camera"\n')
    done = run("now")
    expect(done.returncode == 0, "the device is added " + done.stderr)
    expect(sorted(names().values()) == ["OBS Virtual Camera", "Phone (Symbolon)"] and names()["video10"] == "OBS Virtual Camera", f"next to the one of another program: {names()}")
    expect(run("on").returncode == 0 and len(names()) == 2, "once is enough")
    expect(run("rubbish").returncode == 2 and subprocess.run([helper]).returncode == 2, "it knows no other words")
    expect(everywhere() == "ready", "it is ready")
    device = "/dev/" + next(name for name, label in names().items() if "Symbolon" in label)

    def look(name, count=4):
        path = f"{pc.folder}/{name}.png"
        done = subprocess.run(["timeout", "12", "ffmpeg", "-y", "-v", "error", "-f", "v4l2", "-i", device, "-frames:v", str(count), "-update", "1", path], capture_output=True, text=True)
        expect(done.returncode == 0, f"{name}: a program can look {done.stderr[-300:]}")
        return path

    # --- while the phone sends
    film_ = filming(pc, phone, "camera", lambda: pc.call("camera", "start"))
    film_.agree()
    film_.format(width=1920, height=1080, sound=False)
    pictures = film("1920x1080", 60)
    going = True

    def play():
        for i in range(1800):
            if not going:
                return
            film_.send(PICTURE if i % 60 else KEY, pictures[i % 60], i * 33_333)
            time.sleep(0.033)

    threading.Thread(target=play, daemon=True).start()
    expect(until(lambda: pc.read("camera", "offered")), "it is offered")
    time.sleep(0.5)
    expect(not pc.read("camera", "used"), "nobody is looking yet")
    shot = look("live", 40)
    expect(near(colour_at(shot, 0.2, 0.2), (0, 0, 255)) and near(colour_at(shot, 0.8, 0.8), (255, 0, 0)), f"the right colours {colour_at(shot, 0.2, 0.2)} {colour_at(shot, 0.8, 0.8)}")
    expect(until(lambda: not pc.read("camera", "used")), "the end is noticed")
    size = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=width,height", "-of", "csv=p=0", shot], capture_output=True, text=True).stdout.strip()
    expect(size == "1920,1080", "in full size " + size)

    # --- another size while a program is looking: it stays, and the picture is made to fit
    program = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "v4l2", "-i", device, "-update", "1", pc.folder + "/long.png"], stdin=subprocess.DEVNULL)
    expect(until(lambda: pc.read("camera", "used")), "a program is looking")
    pc.call("camera", "adjust", "quality", "hd")
    time.sleep(1)
    expect(program.poll() is None and pc.read("camera", "used"), "it does not notice the change")
    busy = run("off")
    expect(busy.returncode == 1 and "still using" in busy.stderr, "the device cannot be removed now")
    going = False
    pc.call("camera", "stop")
    time.sleep(1.5)
    expect(program.poll() is None and pc.read("camera", "offered"), "after the end of the camera, the program sees a hint")
    program.terminate()
    program.wait()
    expect(until(lambda: not pc.read("camera", "offered")), "then it goes away")

    # --- begun by a program
    pc.command("test-set", "cameraOffer", "true")
    expect(until(lambda: pc.read("camera", "offered")), "always there")
    films = []
    phone.streams.append(lambda stream: films.append(Film(stream)))
    shot = look("hint", 3)
    expect(until(lambda: films), "a program looks, and the phone is asked")
    size = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=width,height", "-of", "csv=p=0", shot], capture_output=True, text=True).stdout.strip()
    expect(size == "1280,720", "in the new size " + size)
    expect(until(lambda: pc.read("camera", "state") == "off", 8), "it is taken back when the program goes")
    pc.command("test-set", "cameraOffer", "false")
    expect(until(lambda: not pc.read("camera", "offered")), "no longer offered")
    done = run("off")
    expect(done.returncode == 0 and names() == {"video10": "OBS Virtual Camera"}, f"it can be removed, and the other one stays {done.stderr}")
    expect(everywhere() == "setup", "and set up again")

    # --- alone on the system
    subprocess.run(["rmmod", "v4l2loopback"], check=True)
    os.remove("/etc/modprobe.d/obs.conf")
    done = run("now")
    expect(done.returncode == 0 and list(names().values()) == ["Phone (Symbolon)"], f"alone, there is only this one: {names()} {done.stderr}")


class Watcher:
    """A phone that looks at the PC."""

    def __init__(self, phone, answer=True, slow=0.0, **request):
        self.stream = Connection(phone.identity)
        self.stream.send({"kind": "pc-screen", **request})
        self.formats, self.pictures, self.sounds, self.reason = [], [], [], None
        self.slow = slow
        if answer:
            self.answer = self.stream.receive()[0]
            threading.Thread(target=self.listen, daemon=True).start()

    def listen(self):
        try:
            while True:
                packet = self.stream.read()
                kind, number, _ = struct.unpack(">BII", packet[:9])
                if kind == FORMAT:
                    self.formats.append((len(self.pictures), json.loads(packet[9:])))
                elif kind in (PICTURE, KEY):
                    self.pictures.append((kind, packet[9:], time.monotonic()))
                    if self.slow:
                        time.sleep(self.slow)
                    self.say(SEEN, struct.pack(">I", number))
                elif kind == SOUND:
                    self.sounds.append(packet[9:])
                elif kind == ALIVE:
                    self.signs += 1
                elif kind == END:
                    self.reason = packet[9:].decode()
        except (ConnectionError, OSError):
            self.closed = True

    closed = False
    signs = 0

    def say(self, kind, data=b""):
        self.stream.write(bytes([kind]) + data)

    def change(self, **what):
        self.say(CHANGE, json.dumps(what).encode())

    def picture(self, folder, start=0, end=None):
        """The last one, as a file."""
        path = os.path.join(folder, f"seen{len(self.pictures)}")
        with open(path + ".h264", "wb") as file:
            file.write(b"".join(data for _, data, _ in self.pictures[start:end]))
        done = subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", path + ".h264", "-update", "1", path + ".png"], capture_output=True, text=True)
        expect(not done.stderr, "the pictures can be decoded" + done.stderr[:200])
        return path + ".png"


def pc_screen(pc, phone, desktop):
    notes = desktop.notifications
    expect(phone.wait("pc-status")[0]["screen"], "the PC says that its screen can be seen")

    # --- who may
    first = Watcher(phone, answer=False)
    ask = until(lambda: notes.find("Show this screen"))
    expect(ask and pc.read("pcScreen", "wanted"), "the PC asks before it shows anything")
    notes.press(ask, "no")
    expect(first.stream.receive()[0] == {"ok": False, "error": "refused"}, "and can refuse")
    first = Watcher(phone, answer=False)
    ask = until(lambda: notes.find("Show this screen"))
    notes.press(ask, "once")
    expect(first.stream.receive()[0]["ok"], "or allow it once")
    first.stream.close()
    expect(until(lambda: not pc.read("pcScreen", "watching")), "the end is noticed")
    first = Watcher(phone, answer=False)
    ask = until(lambda: notes.find("Show this screen"))
    expect(ask is not None, "the next time it asks again")
    notes.press(ask, "always")
    expect(first.stream.receive()[0]["ok"], "until it is allowed for ever")
    first.stream.close()

    # --- pictures
    eye = Watcher(phone, size=960, fps=30, sound=True)
    expect(eye.answer["ok"] and until(lambda: len(eye.pictures) > 25), "now it comes at once")
    expect(eye.pictures[0][0] == KEY and all(kind == PICTURE for kind, _, _ in eye.pictures[1:]), "the first picture stands on its own, the others build on it")
    form = eye.formats[0][1]
    expect((form["width"], form["height"], form["monitor"], len(form["monitors"]), form["sound"], form["point"]) == (960, 540, 0, 2, True, True), f"the format: {form}")
    span = eye.pictures[25][2] - eye.pictures[5][2]
    expect(0.55 < span < 0.9, f"thirty pictures a second: twenty in {span:.2f} s")
    shot = eye.picture(pc.folder)
    expect(near(colour_at(shot, 0.5, 0.8), (0x20, 0x60, 0xa0)), f"in the right colours: {colour_at(shot, 0.5, 0.8)}")
    expect(until(lambda: len(eye.sounds) > 20) and all(len(s) == 1920 for s in eye.sounds), "with sound")
    expect(until(lambda: notes.find("sees this screen")) and pc.read("pcScreen", "watching"), "the PC shows that somebody looks")

    before = len(eye.pictures)
    eye.say(WANT_KEY)
    expect(until(lambda: any(kind == KEY for kind, _, _ in eye.pictures[before:])), "a new start on demand")

    # --- the other monitor, which stands still
    eye.change(monitor=1)
    expect(until(lambda: len(eye.formats) > 1), "the other monitor")
    at, form = eye.formats[-1]
    expect((form["width"], form["height"], form["monitor"]) == (600, 900, 1), "has another shape")
    time.sleep(2.4)
    count = len(eye.pictures) - at
    expect(4 <= count <= 8 and eye.pictures[at][0] == KEY, f"while nothing moves, only a few pictures come to make it sharp: {count}")
    shot = eye.picture(pc.folder, at)
    expect(near(colour_at(shot, 0.5, 0.5), (0xc0, 0x40, 0x20)), "it is the right one")
    before = len(eye.pictures)
    eye.say(WANT_KEY)
    expect(until(lambda: len(eye.pictures) > before) and eye.pictures[before][0] == KEY, "a new start works there as well")
    eye.change(size=450, sound=False)
    expect(until(lambda: eye.formats[-1][1]["height"] == 450) and eye.formats[-1][1]["width"] == 300, "smaller on demand")
    expect(until(lambda: not eye.formats[-1][1]["sound"]), "and silent")

    # --- the finger
    eye.say(INPUT, struct.pack(">BHHBBB", 0, 32768, 0, 1, 0, 1))
    eye.say(INPUT, struct.pack(">BHHBhh", 0, 65535, 65535, 2, -120, 40))
    expect(pc.noted("screen move 0.500 0.000") and pc.noted("screen button 0 1") and pc.noted("screen move 1.000 1.000") and pc.noted("screen wheel -120 40"), "the pointer goes where the finger is")
    eye.say(INPUT, b"\1\7\1")
    eye.say(INPUT, b"\1")
    eye.say(INPUT, b"\x63rubbish")
    eye.change(monitor=0, pause=True)
    until(lambda: eye.formats[-1][1]["monitor"] == 0, 0.6)
    before = len(eye.pictures)
    time.sleep(0.5)
    expect(len(eye.pictures) <= before + 1, "a break")
    eye.change(pause=False)
    expect(until(lambda: len(eye.pictures) > before + 10), "and on it goes")
    eye.stream.close()
    expect(pc.noted("screen button 0 0"), "a button that was still held is let go at the end")

    # --- a phone that cannot keep up
    lame = Watcher(phone, size=640, fps=60, slow=0.12)
    time.sleep(3)
    sent = len(lame.pictures)
    expect(15 < sent < 30, f"it gets as many pictures as it can take: {sent} in 3 s")
    second = Watcher(phone, size=640)
    expect(second.answer["ok"] and until(lambda: lame.reason == "replaced"), "a new connection replaces the old one")

    # --- the end
    expect(pc.call("pcScreen", "stop") and until(lambda: second.reason == "stopped" and second.closed), "the PC can end it")
    ear = Watcher(phone, kind="pc-sound")
    expect(ear.answer["ok"] and until(lambda: len(ear.sounds) > 30) and not ear.pictures and pc.read("pcScreen", "listening"), "only the sound")
    # a phone says something every second here, and still wants to hear from the PC when nothing plays
    for _ in range(12):
        ear.say(ALIVE)
        time.sleep(1)
    expect(ear.signs >= 2, f"the PC shows that it is there, whatever the phone says meanwhile: {ear.signs} signs in 12 s")
    pc.command("test-set", "allowScreen", "false")
    expect(phone.wait("pc-status", screen=False)[0] and Watcher(phone).answer == {"ok": False, "error": "off"}, "it can be switched off")
    pc.command("test-set", "allowScreen", "true")
    expect(pc.call("pcScreen", "forbid") and until(lambda: ear.reason == "stopped"), "and taken back")
    last = Watcher(phone, answer=False)
    ask = until(lambda: notes.find("Show this screen"))
    expect(ask is not None, "then it asks again")
    last.stream.close()
    expect(until(lambda: not notes.find("Show this screen")), "a question that nobody needs any more goes away")
    Watcher(phone, answer=False)
    until(lambda: notes.find("Show this screen"))
    pc.call("pcScreen", "allow", False, True)
    Watcher(phone, size=640)

    # --- the camera of the PC is a question of its own
    expect(phone.wait("pc-status", camera=True)[0], "the PC says that it has a camera")
    look = Watcher(phone, answer=False, kind="pc-camera")
    ask = until(lambda: notes.find("Show the camera"))
    expect(ask is not None and not pc.read("pcScreen", "looking"), "whoever may see the screen may not see the camera yet")
    notes.press(ask, "no")
    expect(look.stream.receive()[0] == {"ok": False, "error": "refused"}, "no is no")
    look = Watcher(phone, answer=False, kind="pc-camera", size=960)
    notes.press(until(lambda: notes.find("Show the camera")), "always")
    expect(look.stream.receive()[0]["ok"] and until(lambda: pc.read("pcScreen", "looking")), "and yes is yes")
    look.stream.close()
    look = Watcher(phone, kind="pc-camera", size=960)
    expect(look.answer["ok"] and until(lambda: len(look.pictures) > 5) and look.formats[0][1]["point"] is False, "it shows pictures, and takes no pointer")
    expect(until(lambda: notes.find("sees the camera")) and not pc.read("pcScreen", "watching"), "and the PC tells it")
    expect(pc.call("pcScreen", "forbidCamera") and until(lambda: look.reason == "stopped") and pc.read("pcScreen", "allowed"), "taken back, only for the camera")
    pc.command("test-set", "allowCamera", "false")
    expect(phone.wait("pc-status", camera=False)[0] and Watcher(phone, kind="pc-camera").answer == {"ok": False, "error": "off"}, "it can be switched off")

    # --- the graphics card gets stuck after some pictures
    phone.close()
    expect(pc.stop() == 0, "a new start")
    pc.env["SYMBOLON_TEST_STUCK"] = "20"
    pc.start()
    until(lambda: pc.command("status")[0] == 0)
    phone = Phone(phone.identity)
    phone.wait("hello")
    pc.call("pcScreen", "allow", False, True)
    eye = Watcher(phone, size=960, fps=30)
    expect(until(lambda: len(eye.pictures) > 45) and eye.reason is None, "the pictures go on")
    keys = [at for at, (kind, _, _) in enumerate(eye.pictures) if kind == KEY]
    expect(len(keys) == 2 and keys[0] == 0 and 19 <= keys[1] <= 20, f"with one that stands on its own: {keys}")
    for start, end in ((0, keys[1]), (keys[1], keys[1] + 1), (keys[1], None)):
        shot = eye.picture(pc.folder, start, end)
        expect(near(colour_at(shot, 0.5, 0.8), (0x20, 0x60, 0xa0)), f"all in the right colours: {colour_at(shot, 0.5, 0.8)}")
    eye.change(size=640)
    expect(until(lambda: eye.formats[-1][1]["width"] == 640) and until(lambda: len(eye.pictures) > eye.formats[-1][0] + 10), "and in another size")
    eye.stream.close()
    eye = Watcher(phone, size=960, fps=30)
    expect(until(lambda: len(eye.pictures) > 10) and eye.reason is None, "also the next time")
    eye.stream.close()


def device_webcam(pc, phone, desktop):
    """Cameras of the kernel: two that give plain pictures, and one that gives a JPEG each. tests/vm.sh python3 tests/features.py build/symbolon device_webcam"""
    def load(*words):
        done = subprocess.run(["modprobe", *words], capture_output=True, text=True)
        expect(done.returncode == 0, f"{words[0]} is there {done.stderr}")

    expect(phone.wait("pc-status")[0]["camera"] is False, "a PC without a camera says so")
    pc.call("pcScreen", "allow", True, True)
    none = Watcher(phone, kind="pc-camera")
    expect(none.answer == {"ok": False, "error": "This PC has no camera"}, f"and tells it to whoever asks: {none.answer}")

    load("vivid", "n_devs=2", "num_inputs=1,1", "input_types=0,0", "node_types=0x1,0x1")
    load("v4l2loopback", "devices=1", "video_nr=20", "exclusive_caps=1", "card_label=Third")
    jpeg = subprocess.Popen(["ffmpeg", "-v", "error", "-re", "-f", "lavfi", "-i", "color=0x20a060:s=1280x720:r=30", "-vf", "format=yuvj422p", "-c:v", "mjpeg", "-q:v", "3", "-f", "v4l2", "/dev/video20"])
    time.sleep(2)
    eye = Watcher(phone, kind="pc-camera", size=1920)
    expect(eye.answer["ok"] and until(lambda: len(eye.pictures) > 20), f"pictures of a camera: {eye.answer} {eye.reason}")
    form = eye.formats[0][1]
    expect([m["name"] for m in form["monitors"]] == ["vivid", "vivid (2)", "Third"], f"all three can be chosen: {form}")
    expect(form["width"] >= 640 and not form["point"], f"in a good size: {form['width']}x{form['height']}")
    colours = {colour_at(eye.picture(pc.folder), x / 8 + 0.06, 0.2) for x in range(8)}
    expect(len(colours) > 5, f"the bars of the test picture have colours: {colours}")
    eye.change(monitor=2)
    expect(until(lambda: len(eye.formats) > 1) and until(lambda: len(eye.pictures) > eye.formats[-1][0] + 5), f"the one with JPEGs {eye.reason}")
    at, form = eye.formats[-1]
    expect((form["width"], form["height"]) == (1280, 720) and near(colour_at(eye.picture(pc.folder, at), 0.5, 0.5), (0x20, 0xa0, 0x60)), f"in its colour: {form}")
    eye.change(monitor=1)
    expect(until(lambda: len(eye.formats) > 2) and until(lambda: len(eye.pictures) > eye.formats[-1][0] + 5), "and the second")

    # --- two programs, one camera
    busy = subprocess.Popen(["ffmpeg", "-v", "quiet", "-f", "v4l2", "-i", "/dev/video0", "-f", "null", "-"], stdin=subprocess.DEVNULL)
    time.sleep(1.5)
    eye.change(monitor=0)
    expect(until(lambda: eye.reason == "Another program uses the camera of this PC"), f"one that is in use says so: {eye.reason}")
    busy.kill()
    busy.wait()
    expect(until(lambda: not pc.read("pcScreen", "looking")), "and it is over")
    eye = Watcher(phone, kind="pc-camera", monitor=0)
    expect(eye.answer["ok"] and until(lambda: len(eye.pictures) > 5), "free again, it works again")
    eye.stream.close()
    until(lambda: not pc.read("pcScreen", "looking"))
    time.sleep(0.5)
    held = subprocess.run(["ffmpeg", "-v", "error", "-f", "v4l2", "-i", "/dev/video0", "-frames:v", "2", "-f", "null", "-"], stdin=subprocess.DEVNULL, capture_output=True, text=True)
    expect(held.returncode == 0, f"afterwards the camera is free for others {held.stderr}")
    jpeg.kill()
    jpeg.wait()


def updates(pc, phone, desktop):
    """The program as a single file: into the menus, replaced by a newer one, and away again."""
    home, image = pc.env["HOME"], pc.image
    place = home + "/.local/bin/symbolon"
    data = home + "/.local/share/"
    releases = releases_of(pc)
    look = lambda: pc.call("updater", "look") and until(lambda: pc.read("updater", "state") in ("", "failed"))
    state = lambda *names: tuple(pc.read("updater", name) for name in names)
    version = pc.read("app", "version")

    # --- into the menus ---
    expect(pc.read("installation", "portable") and not pc.read("installation", "settled"), "it knows that it is a single file")
    login = home + "/.config/autostart/net.devemperor.Symbolon.desktop"
    os.makedirs(os.path.dirname(login))
    open(login, "w").write("the downloaded file")
    os.makedirs(home + "/.local/bin")
    open(place, "w").write("#!/bin/sh\necho something else\n")
    expect(pc.read("installation", "file") == "~/Downloads/Symbolon-x86_64.AppImage" and not pc.read("installation", "outdated"), "and which one")
    expect(pc.call("installation", "settle", False) and "another program" in pc.read("installation", "problem") and os.path.exists(image) and "something else" in open(place).read(), "another program with this name stays")
    os.remove(place)
    pc.call("installation", "settle", True)
    alone = pc.program == image  # an AppImage, not the program that was just built
    if alone:
        pc.program = place
    expect(pc.read("installation", "settled") and pc.read("installation", "problem") == "" and os.access(place, os.X_OK), "it is copied to its place")
    expect(filecmp.cmp(image, place, shallow=False) and os.listdir(home + "/.local/bin") == ["symbolon"], "and the downloaded file stays")
    expect(f'Exec="{place}" --background' in open(login).read(), "the next login starts the installed one")
    entry = open(data + "applications/net.devemperor.Symbolon.desktop").read()
    expect(f'Exec="{place}"\n' in entry, "the menu names the file, with quotes because of the space")
    expect("\nX-KDE-StartupNotify=false\n" in entry, "KDE does not take the buttons of a notification for the start of a program")
    menus = ["applications/net.devemperor.Symbolon.open.desktop", "kio/servicemenus/symbolon.desktop", "Thunar/sendto/symbolon.desktop", "nemo/actions/symbolon.nemo_action", "nautilus-python/extensions/symbolon.py"]
    expect(all(place in open(data + menu).read() for menu in menus), "and so do the menus of the file managers")
    checked = subprocess.run(["desktop-file-validate", *(data + menu for menu in ("applications/net.devemperor.Symbolon.desktop", menus[0], menus[2]))], capture_output=True, text=True)
    expect(checked.returncode == 0, f"they are as they should be {checked.stdout}")
    compile(open(data + menus[4]).read(), "symbolon.py", "exec")
    expect(os.access(data + menus[1], os.X_OK), "KDE trusts its one")

    # --- a newer version ---
    pc.command("test-set", "updates", "false")
    releases.publish(version, b"the same")
    look()
    expect(state("version", "state") == ("", "") and pc.read("updater", "looked") > time.time() - 5, "the same version is nothing new")
    expect(releases.asked[-1][1]["User-Agent"] == "Symbolon" and "Cookie" not in releases.asked[-1][1], "and nobody is told who asks")
    releases.publish("0.0.1", b"an old one")
    look()
    expect(state("version") == ("",), "an older one neither")

    good = releases.pages["/latest/download/release.json"]
    news = json.loads(good)
    for broken, what in ((good[:-20], "half a file"), (json.dumps(news | {"signed": news["signed"].replace("0.0.1", "99.0.0")}).encode(), "a changed one"),
                         (releases.signed(news["signed"].replace("0.0.1", "99.0.0"), prefix=""), "a signature for something else"),
                         (releases.signed('{"version": "99.0.0", "files": {"linux-x86_64": {"name": "../x", "size": 1, "sha256": "' + "0" * 64 + '"}}}'), "a file with a path"), (b"x" * 500_000, "far too much")):
        releases.pages["/latest/download/release.json"] = broken
        look()
        expect(state("version", "state") == ("", "failed") and pc.read("updater", "problem"), f"{what} is ignored")
    del releases.pages["/latest/download/release.json"]
    look()
    expect(state("state") == ("failed",) and "could not be reached" in pc.read("updater", "problem"), "it says when there is no answer")

    arguments = pc.folder + "/arguments"
    newer = f"#!/bin/sh\n[ \"$1\" = --version ] && echo symbolon 99.1.0 && exit\nenv >'{arguments}.env'\nprintf '%s\\n' \"$@\" >'{arguments}.new'\nmv '{arguments}.new' '{arguments}'; exit\n".encode()
    notes = ["Rooms <b>with</b> a view", "Faster"]
    releases.publish("99.1.0", newer, notes=notes)
    asked = len(releases.asked)
    pc.command("test-set", "updates", "true")
    time.sleep(0.3)
    expect(len(releases.asked) == asked, "by itself it asks once a day")
    pc.command("test-set", "updates", "false")
    pc.command("test-set", "updatesLooked", str(int(time.time()) - 86_500))
    pc.command("test-set", "updates", "true")
    pop = until(lambda: desktop.notifications.find("99.1.0 is available"))
    expect(pop and "what is new" in pop["body"] and "update" in pop["actions"], "a pop-up tells about a new one")
    expect(state("version", "notes", "size") == ("99.1.0", notes, len(newer)), "with what is new in it")
    before = open(place, "rb").read()

    releases.publish("99.1.0", newer, sha256="0" * 64)
    look()
    pc.call("updater", "update")
    expect(until(lambda: state("state") == ("failed",)) and "signed" in pc.read("updater", "problem"), "another file than the signed one is not used")
    releases.publish("99.1.0", b"#!/bin/sh\nexit 1\n")
    pc.call("updater", "look")
    until(lambda: state("state") == ("",))
    pc.call("updater", "update")
    expect(until(lambda: state("state") == ("failed",)) and "does not start" in pc.read("updater", "problem"), "and not one that does not run here")
    expect(open(place, "rb").read() == before and os.listdir(home + "/.local/bin") == ["symbolon"], "the old one stays as it is")

    releases.publish("99.1.0", newer + b"#" * 2_000_000, notes=notes)
    look()
    releases.slow.set()
    pc.call("updater", "update")
    expect(until(lambda: pc.read("updater", "progress") > 0.4) and state("state") == ("loading",), "the progress is seen")
    pc.call("updater", "cancel")
    releases.slow.clear()
    expect(state("state", "version") == ("", "99.1.0") and os.listdir(home + "/.local/bin") == ["symbolon"], "and it can be cancelled")

    expect(not desktop.notifications.find("is available"), "whoever has seen the pop-up is not told again")
    for key, value in (("updates", "false"), ("updateTold", '""'), ("updatesLooked", "0"), ("updates", "true")):
        pc.command("test-set", key, value)
    pop = until(lambda: desktop.notifications.find("99.1.0 is available"))
    desktop.notifications.press(pop, "update")
    expect(until(lambda: os.path.exists(arguments), 8), "one click in the pop-up updates and starts it again")
    said = open(arguments).read().split("\n")
    expect("--after" in said and "--background" in said and str(channel.PORT) in said and pc.process.wait(5) == 0, f"with the same options, after the old one has ended: {said}")
    given = open(arguments + ".env").read()
    expect(not re.search(r"^(APPIMAGE|APPDIR|LD_LIBRARY_PATH)=/", given, re.M), "and without what belongs to the old one")
    expect(open(place, "rb").read().startswith(b"#!/bin/sh") and os.access(place, os.X_OK), "the file is the new one")

    # --- the downloaded file is opened again ---
    def open_file(path):
        if alone:
            pc.program = path
        else:
            pc.env["APPIMAGE"] = path
        pc.start()
        until(lambda: pc.read("app", "version"))

    def put(content):
        content[8:11] = b"AI\2"  # what tells an AppImage from another program
        with open(place, "wb") as file:
            file.write(content)
        os.chmod(place, 0o755)

    def left_of(path):
        found = []
        for exe in glob.glob("/proc/[0-9]*/exe"):
            with contextlib.suppress(OSError):
                found += [exe] * (os.readlink(exe) == path)
        return found

    with open(pc.original, "rb") as file:
        put(bytearray(file.read()))
    open_file(image)
    with open(f"/proc/{pc.process.pid}/cmdline") as file:
        words = file.read().split("\0")
    expect(words[0] == place and "--background" in words and str(channel.PORT) in words, "the same version hands over to the installed one, with all options")
    expect(until(lambda: not left_of(image)), "and nothing holds the file any more")
    pc.stop()
    old = pc.folder + "/old"
    subprocess.run(["cc", "-x", "c", "-", "-o", old], input='#include <stdio.h>\nint main(void) { puts("symbolon 0.0.1"); }', text=True, check=True)
    with open(old, "rb") as file:
        put(bytearray(file.read()))
    open_file(image)
    about = lambda: [pc.read("installation", name) for name in ("outdated", "installed", "settled")]
    expect(about() == [True, "0.0.1", False], f"an older one does not get in the way {about()}")
    pc.stop()
    put(bytearray(b"no program at all"))
    open_file(image)
    expect(about() == [True, "", False], f"nor a broken one {about()}")
    pc.call("installation", "settle", True)
    expect(about() == [False, "", True] and filecmp.cmp(image, place, shallow=False), "both are replaced on request")
    pc.stop()

    # --- and away ---
    open_file(place)
    expect(pc.read("installation", "settled"), "after the next start, it is still in its place")
    pc.command("test-set", "updates", "false")
    pc.command("test-set", "updates", "true")
    expect(until(lambda: state("version") == ("99.1.0",)) and not desktop.notifications.find("is available"), "and the new version is not forgotten")
    pc.call("app", "leave")
    expect(pc.process.wait(8) == 0 and not os.path.exists(place) and not os.path.exists(login) and not any(os.path.exists(data + menu) for menu in [*menus, "applications/net.devemperor.Symbolon.desktop"]), "removed, nothing of it is left")
    expect(os.path.exists(pc.folder + "/devices.json"), "except for the phones")
    expect(os.path.exists(image), "and the downloaded file")
    open_file(image)
    pc.call("installation", "settle", False)
    if alone:
        pc.program = place
    expect(pc.read("installation", "settled") and pc.read("installation", "problem") == "" and os.path.exists(place) and not os.path.exists(image), "whoever does not want to keep that, does not have to")
    releases.close()


def releases_of(pc):
    import releases
    return pc.releases if hasattr(pc, "releases") else releases.Releases(pc.folder)


def apart(pc, phone, desktop):
    mine = lambda name: pc.read("phone", name)
    number = mine("id")
    expect(mine("connected") and mine("absence") == "Connected" and mine("advice") == "", "the phone is there")

    # --- disconnected here
    pc.call("app", "setApart", number, True)
    expect(until(lambda: not mine("connected")) and mine("apart") == "here" and mine("absence") == "Disconnected", "somebody disconnects it on the PC")
    expect("on this PC" in mine("advice"), f"and it says where: {mine('advice')}")
    again = Phone(phone.identity)
    expect(again.wait("apart")[0] and again.wait("over")[0] and not mine("connected"), "the phone is told, and does not get in")
    pc.process.terminate()
    pc.process.wait(8)
    pc.start()
    until(lambda: pc.command("status")[0] == 0)
    expect(mine("apart") == "here", "it stays so after a new start")
    pc.call("app", "setApart", number, False)
    expect(mine("apart") == "" and mine("absence") == "Searching", "connected again by hand")
    phone = Phone(phone.identity)
    expect(phone.wait("hello")[0] and until(lambda: mine("connected")), "it comes back")

    # --- disconnected there
    phone.say("apart")
    phone.close()
    expect(until(lambda: mine("apart") == "there") and mine("absence") == "Disconnected" and "on the phone" in mine("advice"), "disconnected on the phone")
    code, words = pc.command("connect")[:2]
    expect(code == 1 and "Connect it there again" in words, "the command line says where to connect it")
    phone = Phone(phone.identity)
    phone.wait("hello")
    expect(until(lambda: mine("connected")) and mine("apart") == "", "and back again")

    # --- it saves power
    phone.say("battery", level=40, charging=False, saving=True)
    until(lambda: mine("saving"))
    phone.close()
    expect(until(lambda: "saves power" in mine("advice")), "a phone that saves power has a reason to be away")
    phone = Phone(phone.identity)
    phone.wait("hello")

    # --- a name of its own here
    phone.say("hello", name="Galaxy", model="A55")
    expect(until(lambda: mine("name") == "Galaxy"), "it is called what it is called on the phone")
    pc.call("app", "callPhone", number, "  My   phone ")
    expect(mine("name") == "My phone" and mine("ownName") == "Galaxy", "or what it is called here")
    phone.say("hello", name="Galaxy 2", model="A55")
    expect(until(lambda: mine("ownName") == "Galaxy 2") and mine("name") == "My phone", "which another name on the phone does not change")
    pc.call("app", "callPhone", number, "")
    expect(mine("name") == "Galaxy 2", "nothing means the one of the phone again")


def timer(pc, phone, desktop):
    notes = desktop.notifications
    music = Player("music", "Music")
    plan = lambda: pc.read("power", "planned")
    status = lambda: phone.wait("pc-status", 1)[0] or {}
    expect(pc.read("power", "plannable") == ["pause", "lock", "screen-off", "sleep", "shutdown"], "what can be done later")
    until(lambda: status().get("plans"))
    # a minute lasts 0.6 seconds here
    pc.call("power", "plan", "lock", 1)
    expect(plan().get("action") == "lock" and until(lambda: status().get("plan") == "lock"), "the phone sees it as well")
    expect(pc.noted("power lock") and until(lambda: plan() == {}), "the PC is locked when the time is over")
    pc.call("power", "plan", "sleep", 1)
    note = until(lambda: notes.find("goes to sleep in a minute"))
    expect(note and labels(note) == {"cancel": "Cancel", "later": "15 minutes more"}, "sleep is announced")
    notes.press(note, "cancel")
    expect(until(lambda: plan() == {}) and not pc.noted("power sleep", 0.8), "and can be cancelled")
    phone.say("pc-power", action="pause", minutes=1)
    expect(until(lambda: plan().get("action") == "pause"), "the phone sets it, too")
    expect(until(lambda: "Pause" in music.calls) and until(lambda: plan() == {}), "the music pauses")
    phone.say("pc-power", action="shutdown", minutes=5)
    until(lambda: plan().get("action") == "shutdown")
    phone.say("pc-power", action="", minutes=0)
    expect(until(lambda: plan() == {}), "and ends it")
    pc.command("test-set", "allowPower", "false")
    phone.say("pc-power", action="shutdown", minutes=1)
    expect(not pc.noted("power shutdown", 0.9), "not what the phone may not do")

    # --- the player behind the cover
    pc.call("players", "raise")
    expect(until(lambda: "Raise" in music.calls), f"a click on the cover fetches the player {pc.read('players', 'now')} {music.calls}")

    # --- a rule at a time of day
    pc.call("rules", "save", "", {"when": "time", "amount": 22 * 60 + 30, "days": "67", "act": "lock"})
    count = lambda: sum("power lock" in line for line in pc.lines())
    before = count()
    for day, minute in ((5, 1350), (6, 1349), (7, 1351)):
        pc.call("rules", "minuteBegins", day, minute)
    expect(count() == before, "not on other days, and not at another time")
    pc.call("rules", "minuteBegins", 6, 1350)
    expect(until(lambda: count() == before + 1), "Saturday at half past ten in the evening")


def clipboard(pc, phone, desktop):
    clips = lambda: pc.read("clips", "list")
    for i, text in enumerate(("First words", "https://example.org", "A much longer text\nwith two lines")):
        phone.say("clipboard", text=text)
        until(lambda: len(clips()) == i + 1)
    expect([c["text"][:5] for c in clips()] == ["A muc", "https", "First"], "the latest first")

    # --- changed and saved
    long = clips()[0]
    pc.call("clips", "change", long["id"], "Another text")
    expect(until(lambda: clips()[0]["text"] == "Another text") and len(clips()) == 3 and clips()[0]["from"] == long["from"], "a text can be changed")
    pc.call("clips", "copy", clips()[2]["id"])
    expect(pc.noted("copy text/plain First words"), "and an older one copied")

    # --- a pause
    expect(pc.read("clips", "paused") == "", "everything is kept")
    pc.call("clips", "pause", 60)
    expect(pc.read("clips", "paused").startswith("Nothing is remembered until"), f"for an hour nothing is: {pc.read('clips', 'paused')}")
    before = len(clips())
    phone.say("clipboard", text="a secret")
    expect(pc.noted("copy text/plain a secret") and len(clips()) == before and "a secret" not in open(pc.folder + "/settings.json").read(), "it still arrives, but is not kept")
    pc.call("clips", "pause", 0)
    expect(pc.read("clips", "paused") == "", "and on")
    phone.say("clipboard", text="kept again")
    expect(until(lambda: clips()[0]["text"] == "kept again"), "and kept again")
    pc.call("clips", "pause", -1)
    expect(pc.read("clips", "paused") != "", "until somebody ends it")
    pc.command("test-shot", "clipboard", pc.folder + "/c.png", "1080", "720")
    pc.command("test-set", "clipPausedUntil", "1000")
    expect(until(lambda: pc.read("clips", "paused") == ""), "an end that has passed ends it as well")

    # --- by a shortcut
    expect(pc.command("clips")[0] == 0 and until(lambda: pc.read("app", "page") == "clipboard/pick"), "the shortcut opens it for choosing")
    expect(pc.command("clips")[0] == 0 and until(lambda: pc.read("app", "page") != "clipboard/pick" or not pc.read("main", "visible")), "and closes it")


def app_menu(pc, phone, desktop):
    phone.say("can", helper="yes", windows="yes")
    app = "org.chat/.Main$One#10"
    phone.say("apps", apps=[{"id": app, "name": "Älpler; \\ Chat", "own": True}, {"id": "b/.B", "name": "Zebra", "own": True}])
    until(lambda: pc.read("apps", "loaded"))
    entries = lambda: sorted(glob.glob(pc.folder + "/menu/*.desktop"))
    put = lambda which, name, on=True: pc.call("app", "putInMenu", None, which, name, on)  # with the phone that is chosen

    opened = []
    phone.streams += [lambda stream: opened.append(Film(stream)) for _ in range(3)]
    expect(pc.command("app", "zeb")[0] == 0 and until(lambda: opened), "an app is opened by the beginning of its name")
    expect(opened[0].request["app"] == "b/.B", "the right one")
    expect(pc.command("app", "org.chat")[0] == 0 and until(lambda: len(opened) == 2) and opened[1].request["app"] == app, "or by its package")
    notes = desktop.notifications
    pc.command("app", "nothing like this")
    expect(until(lambda: notes.find("There is no app called nothing like this")), "one that is not there is not opened")

    # --- from a notification
    base = {"app": "Chat", "time": int(time.time() * 1000), "clearable": True}
    phone.say("notification", PNG, key="1", package="b", title="Anna", text="Hello", **base)
    note = until(lambda: notes.find("Anna"))
    expect(note and labels(note).get("default") == "Open", "a click on a notification opens something")
    before = len(opened)
    until(lambda: pc.read("window", "app") is not None)
    pc.call("app", "closeApp", None)
    phone.say("can", helper="none", windows="yes")
    until(lambda: pc.read("helper", "state") == "none")
    notes.press(note, "default")
    expect(until(lambda: pc.read("app", "page") == "notifications"), "without the helper, the page with all of them")

    # --- in the menu
    expect(put(app, "Älpler; \\ Chat") and len(entries()) == 1, "an app gets an entry in the menu of the desktop")
    text = open(entries()[0]).read()
    host = (re.search(r"--phone (\S+) ", text) or ["", f"nothing in {text}"])[1]
    expect("Name=Älpler; \\\\ Chat\n" in text and re.search(r'Exec=\S+ --phone \S+ app "org\.chat/\.Main\\\\\$One#10"\n', text), f"that starts it: {text}")
    if shutil.which("desktop-file-validate"):
        done = subprocess.run(["desktop-file-validate", entries()[0]], capture_output=True, text=True)
        expect(done.returncode == 0, f"and is written as the desktop wants it {done.stdout}")
    expect(host in os.path.basename(entries()[0]), "it is known by the phone")
    put("b/.B", "Zebra")
    put("../../evil", "Evil")
    expect(len(entries()) == 2, "strange names get no entry")
    put("b/.B", "Zebra", False)
    expect(len(entries()) == 1, "it goes again")
    pc.call("app", "forget", pc.read("phone", "id"))
    expect(until(lambda: entries() == []), "and all of them go with the phone")


def command_line(pc, phone, desktop):
    phone.say("battery", level=55, charging=True)
    phone.say("signal", network="LTE", bars=3)
    state = lambda: json.loads(pc.command("status", "json")[1])
    expect(until(lambda: state()[0].get("battery") == 55), "the status as JSON")
    expect(state()[0]["connected"] is True and state()[0]["charging"] is True and state()[0]["network"] == "LTE" and state()[0]["notifications"] == 0, f"with everything in it: {state()}")
    expect(pc.command("call", "+49", "30", "123")[0] == 0 and phone.wait("dial", number="+49 30 123")[0], "a call")
    expect(pc.command("sms", "+4930123", "Hello", "you")[0] == 0, "a message")
    sent = phone.wait("sms-send")[0]
    expect(sent["to"] == ["+4930123"] and sent["text"] == "Hello you" and sent["sim"] == -1, f"as it was written: {sent}")
    expect(pc.command("sms", "+4930123")[0] == 2 and pc.command("call")[0] == 2, "something is missing")
    expect(pc.command("disconnect")[0] == 0 and until(lambda: state()[0]["connected"] is False), "disconnected")
    expect(pc.command("call", "123")[0] == 1, "nothing goes to a phone that is away")
    expect(pc.command("connect")[0] == 0 and pc.read("phone", "apart") == "", "connected again")

    # --- pages of the side bar, and the buttons of the first page
    pc.call("settings", "set", "hiddenPages", ["terminal", "camera"])
    pc.call("settings", "set", "quickActions", ["lock", "timer", "ring"])
    phone = Phone(phone.identity)
    phone.wait("hello")
    for name in ("overview", "overview/timer", "terminal", "camera", "settings/look", "settings/program", "settings/program/news", "clipboard/pick"):
        code, text = pc.command("test-shot", name, pc.folder + "/x.png", "1080", "760")
        expect(code == 0, f"{name} {text}".strip())
    versions = pc.read("updater", "able") is not None and re.findall(r"^## (\S+)", open(os.path.join(os.path.dirname(KDE), "../../CHANGELOG.md")).read(), re.M)
    expect(versions, "the versions are written down")


def deck_pictures(pc, phone, desktop):
    from PIL import Image
    Image.new("RGB", (300, 200), (200, 30, 30)).save(pc.folder + "/photo.jpg")
    Image.new("RGBA", (64, 32), (0, 0, 255, 128)).save(pc.folder + "/sign.png")
    open(pc.folder + "/rubbish.png", "w").write("nothing")
    kept = lambda: sorted(glob.glob(pc.folder + "/deck/*.png"))
    pc.command("test-call", "commands", "addPicture", json.dumps("file://" + pc.folder + "/photo.jpg"))
    expect(len(kept()) == 1 and Image.open(kept()[0]).size == (144, 144) and Image.open(kept()[0]).getpixel((0, 0))[3] == 0 and Image.open(kept()[0]).getpixel((72, 72))[:3] != (0, 0, 0), "a photo becomes a square with round corners")
    photo = os.path.basename(kept()[0])[:-4]
    pc.command("test-call", "commands", "addPicture", json.dumps("file://" + pc.folder + "/sign.png"))
    sign = next(os.path.basename(p)[:-4] for p in kept() if photo not in p)
    expect(Image.open(f"{pc.folder}/deck/{sign}.png").size == (144, 72), "a sign keeps its shape")
    pc.command("test-call", "commands", "addPicture", json.dumps("file://" + pc.folder + "/rubbish.png"))
    expect(len(kept()) == 2, "what is no picture is not taken")
    while phone.wait("commands", 0.2)[0]:
        pass
    pc.call("commands", "save", "", {"name": "Film", "kind": "do", "command": "play-pause", "icon": "play", "picture": photo})
    button = phone.wait("commands")[0]["commands"][0]
    expect(button["picture"] == photo and button["icon"] == "play", "the phone hears which picture it is")
    phone.say("deck-pictures", names=[photo, "../../settings", "0" * 32])
    body, data = phone.wait("deck-picture")
    expect(body and body["name"] == photo and data == open(f"{pc.folder}/deck/{photo}.png", "rb").read(), "and gets it")
    expect(not phone.wait("deck-picture", 0.4)[0], "but nothing else")
    code, text = pc.command("test-shot", "commands", pc.folder + "/x.png", "1080", "700")
    expect(code == 0, "the page shows it " + text)

    # --- a copy of the settings takes it along
    pc.command("test-call", "settingscopy", "saveTo", json.dumps(pc.folder + "/copy.json"))
    copy = json.load(open(pc.folder + "/copy.json"))
    expect(list(copy["pictures"]) == [photo] and copy["settings"]["commands"][0]["name"] == "Film", "a copy of the settings has the picture in it")
    pc.process.terminate()
    pc.process.wait(8)
    pc.start()
    until(lambda: pc.command("status")[0] == 0)
    expect([os.path.basename(p)[:-4] for p in kept()] == [photo], "a picture that no button has goes with the next start")


def settings_copy(pc, phone, desktop):
    path = pc.folder + "/copy.json"
    say = lambda: (pc.read("settingscopy", "news"), pc.read("settingscopy", "failed"))
    pc.command("test-set", "theme", "forest")
    pc.command("test-set", "fullBattery", "true")
    pc.call("settings", "set", "quietUntil", 4102444800000)
    pc.call("rules", "save", "", {"when": "away", "amount": 5, "act": "lock"})
    pc.call("commands", "save", "", {"name": "List", "kind": "command", "command": "ls"})
    pc.call("settingscopy", "saveTo", path)
    copy = json.load(open(path))
    expect(say() == ("Saved as copy.json", False) and copy["symbolon"] == "settings", f"saved: {say()}")
    expect({"theme", "fullBattery", "rules", "commands"} <= copy["settings"].keys() and "quietUntil" not in copy["settings"], f"what was changed is in it: {list(copy['settings'])}")
    key = json.load(open(pc.folder + "/devices.json"))
    expect(all(d.get("key", "?") not in open(path).read() for d in (key.get("devices") or key if isinstance(key, (dict, list)) else []) if isinstance(d, dict)), "the keys of the phones are not")

    pc.command("test-set", "theme", "clay")
    pc.command("test-set", "lowBattery", "false")
    pc.call("commands", "remove", pc.read("settings", "commands")[0]["id"])
    pc.call("rules", "remove", pc.read("rules", "list")[0]["id"])
    until(lambda: pc.read("settings", "commands") == [])
    while phone.wait("commands", 0.2)[0]:
        pass
    pc.call("settingscopy", "loadFrom", path)
    expect(pc.read("settings", "theme") == "forest" and pc.read("settings", "lowBattery") is True, "everything is as it was, also what was at its usual value")
    expect([c["name"] for c in pc.read("settings", "commands")] == ["List"] and len(pc.read("rules", "list")) == 1, "with the deck and the rules")
    expect([c["name"] for c in (phone.wait("commands")[0] or {"commands": []})["commands"]] == ["List"], "and the phone hears of it")
    expect(pc.read("settings", "quietUntil") == 4102444800000, "what is only about this moment stays")
    for content in ("rubbish", "[]", '{"symbolon": "other", "settings": {}}', '{"symbolon": "settings"}'):
        open(path, "w").write(content)
        pc.call("settingscopy", "loadFrom", path)
        expect(say()[1] is True and pc.read("settings", "theme") == "forest", f"{content[:20]} changes nothing")
    outside = pc.folder + "/evil.png"
    open(outside, "wb").write(PNG)
    open(path, "w").write(json.dumps({"symbolon": "settings", "settings": {"theme": 3, "commands": "x", "unknown": 1, "lowBatteryAt": {"a": 1}}, "pictures": {"../evil": "AAAA"}}))
    pc.call("settingscopy", "loadFrom", path)
    expect(pc.read("settings", "commands") == [] and pc.read("settings", "lowBatteryAt") == 15, f"values of the wrong kind are left out {pc.read('settings', 'commands')} {pc.read('settings', 'lowBatteryAt')}")
    expect(os.path.exists(outside) and not glob.glob(pc.folder + "/deck/*"), "and a strange name touches no other file")
    pc.call("settingscopy", "loadFrom", "/nowhere")
    expect("could not be read" in say()[0], "a file that is not there")


# Stands in for symbolon-far: keeps what it is told, and says what is written into the file "far.say"
FAR = """#!{python}
import os, sys, threading, time
folder = {folder!r}
def keep(line):
    with open(folder + "/far.told", "a") as file:
        file.write(line + "\\n")
def speak():
    at = os.path.getsize(folder + "/far.say")
    while True:
        with open(folder + "/far.say") as file:
            file.seek(at)
            lines = file.read()
            at = file.tell()
        for line in lines.splitlines():
            if line == "crash":
                os._exit(3)
            print(line, flush=True)
        time.sleep(0.02)
keep("start " + sys.argv[1])
print("id " + "a" * 64, flush=True)
threading.Thread(target=speak, daemon=True).start()
for line in sys.stdin:
    keep(line.strip())
keep("end")
"""


# what the driver of a graphics card does: a thread that listens to no signal ends the program
CRASH = """
#include <pthread.h>
#include <signal.h>
#include <stdlib.h>
#include <unistd.h>
static void *wait(void *unused) {
    sigset_t all;
    sigfillset(&all);
    pthread_sigmask(SIG_BLOCK, &all, NULL);
    while (access(getenv("CRASH_AT"), F_OK) != 0) usleep(50000);
    unlink(getenv("CRASH_AT"));
    abort();
}
__attribute__((constructor)) static void begin(void) { pthread_t thread; pthread_create(&thread, NULL, wait, NULL); }
"""


def comeback(pc, phone, desktop):
    notes = desktop.notifications
    import resource
    # the system does not write a report about a program with exactly this limit
    resource.setrlimit(resource.RLIMIT_CORE, (1, 1))

    def running():
        found = []
        for number in filter(str.isdigit, os.listdir("/proc")):
            try:
                words = open(f"/proc/{number}/cmdline", "rb").read().decode(errors="replace").split("\0")
                state = open(f"/proc/{number}/stat").read().rsplit(")", 1)[1].split()[0]
            except OSError:
                continue
            if pc.log in words and state != "Z":
                found.append((int(number), words))
        return found

    def start(seconds, **more):
        pc.stop()
        pc.env |= {"SYMBOLON_TEST_COMEBACK": str(seconds), **more}
        pc.start()
        return until(lambda: pc.command("status")[0] == 0)

    def ended(process):
        end = until(lambda: not any(number == process for number, _ in running()))
        time.sleep(1)
        return end and not running()

    # --- it comes back
    start(0)
    pc.process.send_signal(signal.SIGSEGV)
    expect(until(lambda: running() and running()[0][0] != pc.process.pid and pc.command("status")[0] == 0, 10), "it is there again, although nobody has asked yet how it ended")
    expect(pc.process.wait(8) == -signal.SIGSEGV, "which was a crash")
    process, words = running()[0]
    expect(len(running()) == 1 and words.count("--background") == 1 and words.count("--again") == 1 and words.count("--after") == 1, f"with the same words: {words}")
    expect(until(lambda: notes.find("Symbolon has started again")), "it says so")
    phone = Phone(phone.identity)
    expect(phone.wait("hello")[0] and until(lambda: pc.read("phone", "connected")), "the phone is connected again")
    os.kill(process, signal.SIGBUS)
    expect(until(lambda: running() and running()[0][0] != process and pc.command("status")[0] == 0), "once more")
    process, words = running()[0]
    expect(words.count("--again") == 1 and words.count("--after") == 1, f"nothing piles up: {words}")
    phone = Phone(phone.identity)
    expect(phone.wait("hello")[0] and notes.find("Symbolon has started again"), "with the phone")

    # --- it is meant to end
    os.kill(process, signal.SIGTERM)
    expect(ended(process), "whoever ends it does not get it back")

    # --- the driver of a graphics card
    source, library, sign = (os.path.join(pc.folder, name) for name in ("crash.c", "crash.so", "crash"))
    open(source, "w").write(CRASH)
    subprocess.run(["cc", "-shared", "-fPIC", "-o", library, source, "-lpthread"], check=True)
    before = {k: pc.env.get(k) for k in ("LD_PRELOAD", "CRASH_AT")}
    start(0, LD_PRELOAD=library, CRASH_AT=sign)
    pc.env = {k: v for k, v in pc.env.items() if k not in before} | {k: v for k, v in before.items() if v}
    open(sign, "w").close()
    expect(pc.process.wait(8) == -signal.SIGABRT, "a thread of a driver gives up")
    expect(until(lambda: pc.command("status")[0] == 0), "and the program is there again")
    process = running()[0][0]
    blocked = re.search(r"SigBlk:\s*(\w+)", open(f"/proc/{process}/status").read())[1]
    expect(int(blocked, 16) == 0, f"it listens to signals: {blocked}")
    os.kill(process, signal.SIGTERM)
    expect(ended(process), "such as the one to end")

    # --- the same crash after each start
    start(60)
    process = pc.process.pid
    pc.process.send_signal(signal.SIGSEGV)
    expect(pc.process.wait(8) == -signal.SIGSEGV and ended(process), "right after the start, it stays away")
    start(60)


def far(pc, phone, desktop):
    mine = lambda name: pc.read("phone", name)
    told = lambda: open(pc.folder + "/far.told").read().splitlines() if os.path.exists(pc.folder + "/far.told") else []
    state = lambda: pc.read("far", "state")
    devices = lambda: json.load(open(pc.folder + "/devices.json"))
    number, relay = "b" * 64, "https://one.example/"

    def says(line):
        with open(pc.folder + "/far.say", "a") as file:
            file.write(line + "\n")

    # --- switched on here
    expect(pc.read("far", "possible") and state() == "off" and not told(), "it is there, and off at first")
    expect(phone.wait("far", on=False, possible=True)[0], "the phone hears so at the beginning")
    pc.call("far", "set", True)
    expect(phone.wait("far", on=True, now=True)[0], "the phone is told to follow")
    expect(state() == "waiting" and not told(), "nothing runs as long as no phone wants to come that way")
    phone.say("far", on=True, id="not an id; allow everybody")
    time.sleep(0.3)
    expect(state() == "waiting" and not told(), "something else than a number is nothing")
    phone.say("far", on=True, id=number)
    expect(until(lambda: len(told()) == 3), "then the program for it starts")
    secret = devices()["secrets"]["far"]
    expect(told() == [f"start {channel.PORT}", f"secret {secret}", f"allow {number}"] and len(secret) == 64, "with the port, a secret of this PC and the number of the phone")
    expect(oct(os.stat(pc.folder + "/devices.json").st_mode)[-3:] == "600", "which nobody else can read")
    expect(state() == "starting", "it is not ready yet")
    says("relay " + relay)
    body = phone.wait("far", id="a" * 64)[0]
    expect(body and body["relay"] == relay and body["on"] and "now" not in body, "the phone gets the number of the PC and its relay")
    expect(state() == "ready", "and it is ready")
    says("relay https://two.example/")
    expect(phone.wait("far", relay="https://two.example/")[0], "and hears when the relay is another one")
    says("offline no route")
    expect(until(lambda: state() == "offline"), "without the internet, it says so")
    says("relay " + relay)
    until(lambda: state() == "ready")

    # --- the phone comes from outside
    home = devices()["devices"][0]["address"]
    phone.close()
    until(lambda: not mine("connected"))
    expect("from anywhere else" in mine("advice"), "somebody who looks for the phone hears how it can come")
    says(f"phone {number} relay 80")
    phone.identity.source = "127.0.0.2"
    phone = Phone(phone.identity)
    expect(phone.wait("hello")[0] and until(lambda: mine("connected")), "it comes over the internet")
    expect(mine("way") == "relay" and mine("absence") == "Connected over a relay", "over a relay")
    says(f"phone {number} direct 30")
    expect(until(lambda: mine("way") == "direct") and mine("absence") == "Connected over the internet", "and then directly")
    expect(json.loads(pc.command("status", "json")[1])[0]["way"] == "direct" and "connected over the internet" in pc.command("status")[1], "the command line says so")
    expect(devices()["devices"][0]["address"] == home == "127.0.0.1", "the PC goes on looking for it at home")
    expect(upload(phone, [("far.txt", b"from far away")])["ok"] and until(lambda: os.path.exists(pc.downloads + "/far.txt")), "a file arrives")

    # --- what copies by itself waits
    disk, folder = storage(pc, phone)
    phone.streams.extend([disk.serve] * 20)
    phone.say("can", files="yes")
    library(folder, "DCIM/Camera/a.jpg", "2025-06-10 12:00")
    copies = pc.folder + "/copies"
    pc.call("photos", "setBackup", "folder", copies)
    pc.call("photos", "setBackup", "on", True)
    expect(until(lambda: glob.glob(copies + "/2025/06/*")), "somebody who switches the copy on gets it at once")
    library(folder, "DCIM/Camera/b.jpg", "2025-06-11 12:00", PNG + b"b")
    phone.say("photos-changed")
    time.sleep(1)
    expect(len(glob.glob(copies + "/2025/06/*")) == 1, "but new photos wait until the phone is at home")
    pc.command("test-set", "farCopies", "true")
    expect(until(lambda: len(glob.glob(copies + "/2025/06/*")) == 2, 5), "unless that is wanted")
    pc.command("test-set", "farCopies", "false")

    # --- browsers cannot come that way
    pc.call("share", "nothing")
    line = socket.create_connection(("127.0.0.1", channel.PORT), 3, ("127.0.0.2", 0))
    line.sendall(b"GET / HTTP/1.1\r\nHost: x\r\n\r\n")
    line.settimeout(3)
    with contextlib.suppress(OSError):
        expect(not line.recv(100).startswith(b"HTTP/1.1 200"), "a browser gets nothing from outside")

    # --- nor can somebody who is not paired yet
    def asked(source):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as line:
            line.bind((source, 0))
            line.settimeout(1)
            line.sendto(pointer.packet(0x01, os.urandom(8)).ljust(120, b"\0"), ("127.0.0.1", channel.PORT))
            with contextlib.suppress(OSError):
                return line.recv(500)
    expect(asked("127.0.0.1") and not asked("127.0.0.2"), "the PC does not say its name out there")

    # --- the program for it ends unexpectedly
    count = len(told())
    says("crash")
    expect(until(lambda: len(told()) >= count + 3, 5) and told()[count:] == [f"start {channel.PORT}", f"secret {secret}", f"allow {number}"], "after a crash it is started again, with the same secret")
    says("relay " + relay)
    expect(until(lambda: state() == "ready"), "and is ready again")
    pc.call("far", "setRelays", " https://my.example  https://other.example/ ")
    expect(until(lambda: f"secret {secret} https://my.example https://other.example/" in told()), "relays of one's own")
    expect(until(lambda: "end" in told()), "for which it starts anew")
    pc.call("far", "setRelays", "file:///etc/passwd")
    expect(pc.read("settings", "farRelays") == "https://my.example https://other.example/", "something else is not taken")
    pc.call("far", "setRelays", "")

    # --- disconnected by hand, it still hears about that
    pc.call("app", "setApart", mine("id"), True)
    until(lambda: not mine("connected"))
    expect(Phone(phone.identity).wait("apart")[0], "disconnected by hand, the phone is told so out there as well")
    pc.call("app", "setApart", mine("id"), False)

    # --- the phone is away while it is switched
    pc.call("far", "set", False)
    expect(until(lambda: told()[-1] == "end") and state() == "off", "switched off, nothing runs any more")
    phone.identity.source = "127.0.0.1"
    phone = Phone(phone.identity)
    expect(phone.wait("far", on=False, now=True)[0], "a phone that was away follows when it comes back")
    phone.say("far", on=False)
    until(lambda: devices()["devices"][0]["far"] == "")

    # --- an older app says nothing about it
    pc.call("far", "set", True)
    expect(phone.wait("far", on=True, now=True)[0] and state() == "waiting", "an older app is told as well, but does not understand it")
    phone.close()
    pc.process.terminate()
    pc.process.wait(8)
    pc.start()
    until(lambda: pc.command("status")[0] == 0)
    phone = Phone(phone.identity)
    expect(phone.wait("far", on=True, now=True)[0], "so it is told again later, also after a new start of the PC")
    phone.say("far", on=True, id=number)
    expect(until(lambda: state() == "starting") and not devices()["devices"][0]["farFollows"], "until it has been updated and follows")
    says("relay " + relay)
    body = phone.wait("far", relay=relay)[0]
    expect(body and "now" not in body, "then nobody has to tell it any more")
    phone.say("far", on=True, id=number, now=True)
    body = phone.wait("far", on=True)[0]
    expect(body and "now" not in body, "whoever tells the PC what it does already gets an answer, too")
    phone.say("far", on=False, now=True)
    until(lambda: state() == "off" and told()[-1] == "end")

    # --- switched on there
    phone.say("far", on=True, id=number, now=True)
    expect(until(lambda: pc.read("settings", "far") is True) and until(lambda: state() == "starting"), "switched on at the phone, it is on here as well")
    says("relay " + relay)
    expect(phone.wait("far", id="a" * 64, relay=relay)[0], "and the phone gets what it needs")
    phone.say("far", on=False, now=True)
    expect(until(lambda: pc.read("settings", "far") is False) and until(lambda: told()[-1] == "end"), "switched off there, it is off here if nobody else needs it")

    # --- it is still on after a new start, and a removed phone ends it
    phone.say("far", on=True, id=number, now=True)
    until(lambda: state() == "starting")
    pc.process.terminate()
    pc.process.wait(8)
    expect(told()[-1] == "end", "it ends together with Symbolon")
    pc.start()
    until(lambda: pc.command("status")[0] == 0)
    expect(until(lambda: told()[-1] == f"allow {number}"), "after a new start it goes on")
    pc.call("app", "forget", mine("id"))
    expect(until(lambda: told()[-1] == "end"), "without the last phone it ends")


def main():
    program, group = os.path.abspath(sys.argv[1]), sys.argv[2]
    desktop = Desktop()
    extra = {"dolphin": {"QT_PLUGIN_PATH": KDE, "XDG_CURRENT_DESKTOP": "KDE"}, "dolphin_alone": {"XDG_CURRENT_DESKTOP": "KDE"}}.get(group, {})
    pc = Pc(program, extra=extra)
    if group in ("pc_files", "dolphin", "dolphin_alone", "terminal"):
        # a home of its own
        pc.stop()
        os.makedirs(pc.folder + "/home")
        pc.env["HOME"] = os.path.realpath(pc.folder + "/home")
        pc.env["SHELL"] = "/bin/sh"
        pc.start()
    if group == "deck":
        pc.stop()
        pc.env["XDG_DATA_HOME"] = pc.folder + "/data"
        os.makedirs(pc.folder + "/data/applications/sub")
        with open(pc.folder + "/data/applications/sub/test.desktop", "w") as file:
            file.write(f"[Desktop Entry]\nType=Application\nName=Test\nExec=\"{pc.folder}/a program\" --new %U 100%%\n[Desktop Action x]\nExec=other\n")
        pc.start()
    if group == "helper":
        pc.stop()
        pc.env["SYMBOLON_TEST_ADB"] = pc.folder + "/adb"
        with open(pc.folder + "/adb", "w") as file:
            file.write(f"#!/bin/sh\necho \"$*\" >>'{pc.folder}/adb.log'\ncat '{pc.folder}/adb.'$([ \"$1\" = devices ] && echo devices || echo answer)\n")
        os.chmod(pc.folder + "/adb", 0o755)
        pc.start()
    if group == "far":
        pc.stop()
        pc.env["SYMBOLON_TEST_FAR"] = pc.folder + "/symbolon-far"
        open(pc.folder + "/far.say", "w").close()
        with open(pc.folder + "/symbolon-far", "w") as file:
            file.write(FAR.format(python=sys.executable, folder=pc.folder))
        os.chmod(pc.folder + "/symbolon-far", 0o755)
        pc.start()
    if group == "updates":
        import releases
        pc.stop()
        home = os.path.realpath(pc.folder) + "/a home"
        os.makedirs(home + "/Downloads")
        pc.releases = releases.Releases(pc.folder)
        pc.original, pc.image = program, home + "/Downloads/Symbolon-x86_64.AppImage"
        shutil.copy(program, pc.image)
        pc.env = {k: v for k, v in pc.env.items() if not k.startswith("XDG_") or k == "XDG_RUNTIME_DIR"}
        pc.env |= {"HOME": home, "SYMBOLON_TEST_RELEASES": pc.releases.address, "SYMBOLON_TEST_RELEASE_KEY": pc.releases.public}
        if program.endswith(".AppImage"):
            pc.program = pc.image
        else:
            # what the start of an AppImage would say
            pc.env |= {"APPIMAGE": pc.image, "APPDIR": os.path.dirname(program)}
        pc.start()
    if group in IN_VM:
        pc.stop()
        subprocess.run(["modprobe", "-a", "uinput", "evdev"], stderr=subprocess.DEVNULL)
        pc.env[{"device_camera": "SYMBOLON_TEST_CAMERA", "device_pad": "SYMBOLON_TEST_INPUT", "device_webcam": "SYMBOLON_TEST_WEBCAM"}[group]] = "1"
        pc.start()
    sound = []
    if group == "virtual_camera":
        # "policy" connects what belongs together, but does not touch any device
        pc.stop()
        pc.sound = tempfile.mkdtemp(prefix="symbolon-pw")
        own = pc.env | {"XDG_RUNTIME_DIR": pc.sound, "PIPEWIRE_RUNTIME_DIR": pc.sound}
        sound.append(subprocess.Popen(["pipewire"], env=own, stderr=subprocess.DEVNULL))
        until(lambda: os.path.exists(pc.sound + "/pipewire-0"))
        sound.append(subprocess.Popen(["wireplumber", "-p", "policy"], env=own | {"GIO_USE_VFS": "local"}, stderr=subprocess.DEVNULL))
        pc.env |= {"PIPEWIRE_RUNTIME_DIR": pc.sound, "SYMBOLON_TEST_CAMERA": "1"}
        pc.start()
    try:
        identity = pair()
        phone = Phone(identity)
        if group not in ("power", "commands", "deck"):
            phone.wait("hello")
        phone.say("hello", name="Test phone", model="Model", version="1")
        globals()[group](pc, phone, desktop)
    finally:
        expect(pc.stop() == 0, "the program ends cleanly")
        for process in reversed(sound):
            process.terminate()
            process.wait()
        if sound:
            shutil.rmtree(pc.sound)
    print("THERE ARE FAILURES" if pointer.failures else "all fine")
    return 1 if pointer.failures else 0


if __name__ == "__main__":
    sys.exit(main())
