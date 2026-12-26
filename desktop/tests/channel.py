#!/usr/bin/env python3
"""Plays the phone on the lasting connection (TCP) against the real program.

Runs in a D-Bus session of its own with stand-ins for the desktop, so nothing appears on the screen.

    ./tests/channel.py build/symbolon
"""

import hashlib
import json
import os
import socket
import struct
import subprocess
import sys
import threading
import time

if "SYMBOLON_TEST_BUS" not in os.environ:
    os.environ["SYMBOLON_TEST_BUS"] = "1"
    os.execvp("dbus-run-session", ["dbus-run-session", "--", sys.executable, *sys.argv])

import phone as pointer
from desktop import Desktop, until
from phone import agree, expect, hkdf, key_pair, mac, new_folder, packet
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

pointer.PORT = PORT = int(os.environ.get("SYMBOLON_TEST_PORT", 27896))


def read_all(sock, size):
    data = b""
    while len(data) < size:
        piece = sock.recv(size - len(data))
        if not piece:
            raise ConnectionError("closed")
        data += piece
    return data


class Connection:
    """One TCP connection: the exchange of keys, then encrypted pieces in both directions."""

    def __init__(self, phone, ticket=0):
        private, public = key_pair()
        nonce = os.urandom(16)
        hello = packet(0x28, phone.id, public, nonce, struct.pack(">I", ticket))
        hello += mac(phone.key, b"channel", hello)
        # what comes over the internet has another address, see desktop/src/far.h
        self.socket = socket.create_connection(("127.0.0.1", PORT), 5, (getattr(phone, "source", "127.0.0.1"), 0))
        self.socket.settimeout(5)
        self.socket.sendall(hello)
        head = read_all(self.socket, 4)
        if head[3] == 0x22:
            raise PermissionError("unknown")
        rest = read_all(self.socket, 16 + 65 + 16 + 32)
        assert head == packet(0x29) and rest[:16] == phone.id
        assert rest[-32:] == mac(phone.key, b"channel welcome", hello, head, rest[:-32])
        keys = hkdf(agree(private, rest[16:81]) + phone.key, nonce + rest[81:97], b"symbolon channel", 64)
        self.out, self.into = AESGCM(keys[:32]), AESGCM(keys[32:])
        self.sent = self.read_count = 0
        self.writing = threading.Lock()

    def write(self, plain):
        length = struct.pack(">I", len(plain) + 16)
        with self.writing:
            self.socket.sendall(length + self.out.encrypt(bytes(4) + struct.pack(">Q", self.sent), plain, length))
            self.sent += 1

    def read(self):
        length = read_all(self.socket, 4)
        sealed = read_all(self.socket, struct.unpack(">I", length)[0])
        plain = self.into.decrypt(bytes(4) + struct.pack(">Q", self.read_count), sealed, length)
        self.read_count += 1
        return plain

    def send(self, body, blob=b""):
        text = json.dumps(body).encode()
        self.write(struct.pack(">I", len(text)) + text + blob)

    def receive(self):
        plain = self.read()
        size = struct.unpack(">I", plain[:4])[0]
        body = json.loads(plain[4:4 + size])
        return body, plain[4 + size:]

    def close(self):
        """Another thread may still be reading."""
        self.socket.shutdown(socket.SHUT_RDWR)


class Phone(Connection):
    """The control connection; keeps everything that arrives and answers requests for streams."""

    def __init__(self, identity):
        super().__init__(identity)
        self.identity = identity
        self.arrived = []
        self.streams = []        # handlers for the streams the PC asks for, in order
        self.socket.settimeout(None)
        super().send({"type": "control"})
        self.thread = threading.Thread(target=self.listen, daemon=True)
        self.thread.start()

    def listen(self):
        try:
            while True:
                body, blob = self.receive()
                if body["type"] == "stream":
                    threading.Thread(target=self.stream, args=(body["ticket"],), daemon=True).start()
                self.arrived.append((body, blob))
        except (ConnectionError, OSError):
            self.arrived.append(({"type": "over"}, b""))

    def stream(self, ticket):
        connection = Connection(self.identity, ticket)
        connection.send({"type": "stream"})
        if self.streams:
            self.streams.pop(0)(connection)

    def say(self, kind, blob=b"", **body):
        self.send({"type": kind, **body}, blob)

    def wait(self, kind, seconds=3.0, **fields):
        """The next message of this kind, taken out of the list."""
        def look():
            for i, (body, blob) in enumerate(self.arrived):
                if body["type"] == kind and all(body.get(k) == v for k, v in fields.items()):
                    return self.arrived.pop(i)
        found = until(look, seconds)
        return found or (None, None)


class Pc:
    """The program with everything it needs for a test."""

    def __init__(self, program, settings=None, extra=None):
        self.program = program
        self.folder = new_folder()
        self.log = os.path.join(self.folder, "log")
        self.downloads = os.path.join(self.folder, "Downloads")
        with open(os.path.join(self.folder, "settings.json"), "w") as file:
            json.dump({"downloadFolder": self.downloads, **(settings or {})}, file)
        # without a terminal, Qt would tell the journal of the system what is wrong, and not stop() below
        self.env = {**os.environ, "QT_QPA_PLATFORM": "offscreen", "QT_FORCE_STDERR_LOGGING": "1", **(extra or {})}
        self.start()

    def start(self):
        with open(os.path.join(self.folder, "errors"), "a") as errors:
            self.process = subprocess.Popen([self.program, "--log", self.log, "--port", str(PORT), "--store", os.path.join(self.folder, "devices.json"),
                                             "--accept-all", "--background"], env=self.env, stderr=errors)

    def stop(self):
        self.process.terminate()
        code = self.process.wait(8)
        with open(os.path.join(self.folder, "errors"), errors="backslashreplace") as file:
            errors = [line for line in file.read().splitlines() if "QPlatformNative" not in line]
        print(*errors, sep="\n")
        expect(not any("qrc:/" in line or "\\x" in line for line in errors), "the window has nothing to complain about")
        return code

    def command(self, *arguments):
        done = subprocess.run([self.program, *arguments], env=self.env, capture_output=True, text=True, timeout=10, cwd=self.folder)
        return done.returncode, done.stdout + done.stderr

    def call(self, thing, method, *values):
        """Presses a button of the window."""
        return self.command("--", "test-call", thing, method, *(json.dumps(v) for v in values))[0] == 0

    def read(self, thing, name):
        code, text = self.command("test-read", thing, name)
        return json.loads(text)[0] if code == 0 else None

    def lines(self):
        try:
            with open(self.log) as file:
                return file.read().splitlines()
        except FileNotFoundError:
            return []

    def noted(self, text, seconds=3.0):
        return bool(until(lambda: any(text in line for line in self.lines()), seconds))


def pair(name=None):
    identity = pointer.Phone()
    for _ in range(60):
        if identity.ask(packet(0x01, os.urandom(8)).ljust(120, b"\0"), 0x02, 0.2):
            break
        time.sleep(0.1)
    assert identity.pair() == 0
    time.sleep(0.15)
    return identity


def check_sharing(pc, phone, desktop):
    notes = desktop.notifications
    phone.say("hello", name="Test phone", model="Model", version="1")
    phone.say("battery", level=64, charging=False)
    phone.say("signal", network="LTE", bars=3)
    expect(until(lambda: "battery 64%" in pc.command("status")[1]), "battery level in the status")

    phone.say("alive")
    expect(phone.wait("alive", 0.5)[0] is None, "a sign of life gets no answer")
    phone.say("alive", ask=True)
    expect(phone.wait("alive", answer=True)[0], "a question gets one")

    phone.say("battery", level=9, charging=False)
    low = until(lambda: notes.find("needs charging"))
    expect(low and "9%" in low["body"], "warning about the empty battery")
    phone.say("battery", level=9, charging=True)
    expect(until(lambda: not notes.find("needs charging")), "and it goes away while charging")

    phone.say("clipboard", text="copied on the phone")
    expect(pc.noted("copy text/plain copied on the phone"), "clipboard of the phone")
    phone.say("link", url="https://example.org/a?b=c")
    expect(pc.noted("open https://example.org/a?b=c"), "a link is opened")
    phone.say("link", url="file:///etc/passwd")
    phone.say("link", url="javascript:alert(1)")
    phone.say("text", text="a text for the PC")
    expect(until(lambda: notes.find("Text from Test phone")), "a text shows up")
    expect(not any("passwd" in line or "javascript" in line for line in pc.lines()), "other kinds of links are not opened")

    phone.say("ring-pc", on=True)
    ring = until(lambda: notes.find("Here I am"))
    expect(ring and phone.wait("pc-ringing", on=True)[0], "the PC rings and says so")
    notes.press(ring, "stop")
    expect(phone.wait("pc-ringing", on=False)[0] is not None, "the button stops it")

    phone.say("ping", text="hello PC")
    expect(until(lambda: any(n["title"] == "Test phone" and "hello PC" in n["body"] for n in notes.shown.values())), "a ping shows its text")

    for arguments, kind, fields in [
        (["ring"], "ring", {"on": True}), (["ring", "stop"], "ring", {"on": False}), (["ping", "all", "good"], "ping", {"text": "all good"}),
        (["open", "https://example.org"], "link", {"url": "https://example.org"}), (["open", "tel:0301234"], "link", {"url": "tel:0301234"}),
        (["text", "some", "words"], "text", {"text": "some words"}),
    ]:
        code, _ = pc.command(*arguments)
        expect(code == 0 and phone.wait(kind, **fields)[0], "command: " + " ".join(arguments))
    expect(pc.command("send", "nothing.txt")[0] == 1, "a missing file is reported")
    expect(pc.command("--phone", "Nobody", "ring")[0] == 1, "an unknown phone is reported")


def check_files(pc, phone, desktop):
    # phone to PC: a plain file, one with a harmful name, a folder, an empty file
    contents = [("photo.jpg", os.urandom(700_001)), ("../../evil.txt", b"evil"), ("folder/a.txt", b"A"), ("folder/b/c.txt", b"C"), ("empty", b"")]

    def upload(files):
        stream = Connection(phone.identity)
        stream.send({"kind": "files", "files": [{"name": n, "size": len(d), "time": 1_700_000_000_000} for n, d in files]})
        for _, data in files:
            for at in range(0, len(data), 256 * 1024):
                stream.write(data[at:at + 256 * 1024])
        return stream.receive()[0]

    expect(upload(contents) == {"ok": True}, "files from the phone are confirmed")
    found = {os.path.relpath(os.path.join(base, f), pc.downloads): open(os.path.join(base, f), "rb").read()
             for base, _, files in os.walk(pc.downloads) for f in files}
    expect(found.get("photo.jpg") == contents[0][1] and found.get("folder/b/c.txt") == b"C" and found.get("empty") == b"", f"they are there: {sorted(found)}")
    expect(not os.path.exists(os.path.join(pc.folder, "evil.txt")) and not os.path.exists(os.path.join(pc.folder, "..", "evil.txt")), "nothing leaves the folder")
    expect(int(os.path.getmtime(os.path.join(pc.downloads, "photo.jpg"))) == 1_700_000_000, "the date is kept")
    expect(upload([("photo.jpg", b"second"), ("folder/a.txt", b"again")]) == {"ok": True}, "the same names again")
    expect(open(os.path.join(pc.downloads, "photo (2).jpg"), "rb").read() == b"second" and os.path.exists(os.path.join(pc.downloads, "folder (2)", "a.txt")),
           "get a number instead of overwriting")
    expect(until(lambda: desktop.notifications.find("files received")), "a notification says what has arrived")

    stream = Connection(phone.identity)
    stream.send({"kind": "files", "files": [{"name": "half.bin", "size": 1000, "time": 0}]})
    stream.write(b"x" * 400)
    stream.socket.close()
    expect(until(lambda: desktop.notifications.find("half.bin was not transferred")), "an interrupted transfer is reported")
    expect(not [f for f in os.listdir(pc.downloads) if f.startswith("half")], "and leaves nothing behind")

    # PC to phone
    folder = os.path.join(pc.folder, "outgoing")
    os.makedirs(os.path.join(folder, "deep"))
    big = os.urandom(30_000_000)
    open(os.path.join(folder, "big.bin"), "wb").write(big)
    open(os.path.join(folder, "deep", "ü ß.txt"), "wb").write(b"text")
    result = {}

    def take(stream):
        header, _ = stream.receive()
        result["names"] = [f["name"] for f in header["files"]]
        for file in header["files"]:
            digest, left = hashlib.sha256(), file["size"]
            while left:
                piece = stream.read()
                digest.update(piece)
                left -= len(piece)
            result[file["name"]] = digest.digest()
        stream.send({"ok": True})
        result["over"] = True

    phone.streams.append(take)
    began = time.monotonic()
    expect(pc.command("send", "outgoing")[0] == 0 and until(lambda: result.get("over"), 20), "a folder is sent to the phone")
    expect(sorted(result.get("names", [])) == ["outgoing/big.bin", "outgoing/deep/ü ß.txt"], f"with its files: {result.get('names')}")
    expect(result.get("outgoing/big.bin") == hashlib.sha256(big).digest(), f"unchanged, 30 MB in {time.monotonic() - began:.1f} s")


def check_connection(pc, identity, phone):
    stranger = pointer.Phone()
    stranger.key = os.urandom(32)
    try:
        Connection(stranger)
        expect(False, "a phone that is not paired is refused")
    except PermissionError:
        expect(True, "a phone that is not paired is refused")

    # a second connection of the same phone takes over
    second = Phone(identity)
    expect(second.wait("pc-status")[0] is not None and phone.wait("over")[0] is not None, "a new connection replaces the old one")
    expect(pc.command("status")[1].count(": connected") == 1, "the phone still counts as connected")

    # the program starts again and knocks at the phone
    ear = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    ear.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    ear.bind(("127.0.0.1", PORT + 1))
    ear.settimeout(4)
    expect(pc.stop() == 0, "the program ends cleanly")
    expect(second.wait("over")[0] is not None, "the phone notices at once")
    pc.start()
    try:
        knock = ear.recv(200)
        good = knock[:4] == packet(0x2a) and len(knock) == 68 and knock[-32:] == mac(identity.key, b"knock", knock[:-32])
        expect(good and abs(struct.unpack(">Q", knock[20:28])[0] - time.time()) < 5, "after a start it knocks at the phone")
    except TimeoutError:
        expect(False, "after a start it knocks at the phone")
    return Phone(identity)


def main():
    program = os.path.abspath(sys.argv[1])
    desktop = Desktop()
    pc = Pc(program)
    try:
        identity = pair()
        phone = Phone(identity)
        hello, _ = phone.wait("hello")
        expect(hello and hello["name"] == socket.gethostname(), "the PC introduces itself")
        expect(phone.wait("pc-status")[0] is not None, "and tells its state")
        check_sharing(pc, phone, desktop)
        check_files(pc, phone, desktop)
        phone = check_connection(pc, identity, phone)
        expect(phone.wait("hello")[0] is not None, "the phone is back")
    finally:
        expect(pc.stop() == 0, "the program ends cleanly")
    print("THERE ARE FAILURES" if pointer.failures else "all fine")
    return 1 if pointer.failures else 0


if __name__ == "__main__":
    sys.exit(main())
