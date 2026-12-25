#!/usr/bin/env python3
"""Plays the phone against the real program and checks what would reach the desktop.

Written from docs/PROTOCOL.md alone, so it also proves that the description is right.
The program runs with --log: nothing on the screen moves.

    ./tests/phone.py build/symbolon
"""

import atexit
import base64
import hashlib
import hmac
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import time
import urllib.parse

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

PORT = int(os.environ.get("SYMBOLON_TEST_PORT", 27892))
failures = 0


def expect(ok, what):
    global failures
    failures += not ok
    print("  ok  " if ok else "FAILED", what)


def packet(kind, *parts):
    return b"SY\x01" + bytes([kind]) + b"".join(parts)


def string(text):
    raw = text.encode()
    return bytes([len(raw)]) + raw


def mac(key, *parts):
    return hmac.new(key, b"".join(parts), hashlib.sha256).digest()


def hkdf(secret, salt, info, length):
    return HKDF(hashes.SHA256(), length, salt, info).derive(secret)


def key_pair():
    private = ec.generate_private_key(ec.SECP256R1())
    public = private.public_key().public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
    return private, public


def agree(private, public):
    return private.exchange(ec.ECDH(), ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), public))


class Phone:
    def __init__(self):
        self.id = os.urandom(16)
        self.socket = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.socket.connect(("127.0.0.1", PORT))
        self.key = None

    def ask(self, data, kind, timeout=1.0):
        self.socket.send(data)
        return self.wait(kind, timeout)

    def wait(self, kind, timeout=1.0):
        end = time.monotonic() + timeout
        while (left := end - time.monotonic()) > 0:
            self.socket.settimeout(left)
            try:
                answer = self.socket.recv(2048)
            except (TimeoutError, ConnectionRefusedError):
                return None
            if answer[:3] == b"SY\x01" and answer[3] == kind:
                return answer[4:]
        return None

    def pair(self, secret=None):
        """With the secret of the QR code, the PC accepts the phone without asking anybody."""
        private, public = key_pair()
        nonce = os.urandom(16)
        start = packet(0x10, self.id, hashlib.sha256(public + nonce).digest(), string("Test phone"))
        answer = self.ask(start, 0x11)
        status, pc_id = answer[16], answer[17:33]
        self.pc_id = pc_id
        if status:
            return status
        pc_public, pc_nonce = answer[33:98], answer[98:114]
        key = hkdf(agree(private, pc_public), nonce + pc_nonce, b"symbolon pair", 32)
        reveal = packet(0x12, self.id, public, nonce, b"\x01", mac(key, b"phone", self.id, b"\x01"))
        both = public + pc_public + nonce + pc_nonce + self.id + pc_id
        if secret is not None:
            reveal += mac(secret, b"scanned", both)
        for _ in range(20):
            state = self.ask(reveal, 0x13)
            if state and state[16] == 2:
                return 2
            if state and state[16] == 1:
                if secret is not None:
                    expect(state[49:81] == mac(secret, b"shown", both, b"\x01"), "the PC proves that it shows this QR code")
                expect(state[17:49] == mac(key, b"pc", self.id, b"\x01"), "the PC proves that it accepted")
                self.key = key
                return 0
            time.sleep(0.05)
        return 99

    def connect(self):
        private, public = key_pair()
        nonce = os.urandom(16)
        hello = packet(0x20, self.id, public, nonce)
        hello += mac(self.key, b"hello", hello)
        answer = self.ask(hello, 0x21)
        if answer is None:
            return False
        signed = packet(0x21) + answer[:-32]
        expect(answer[-32:] == mac(self.key, b"welcome", hello, signed), "the PC proves who it is")
        self.hello = hello
        self.session = answer[16:20]
        keys = hkdf(agree(private, answer[20:85]) + self.key, nonce + answer[85:101], b"symbolon session", 64)
        self.out, self.into = AESGCM(keys[:32]), AESGCM(keys[32:])
        self.counter = 0
        self.total = [0, 0, 0, 0, 0]
        self.events = []
        self.next_event = 1
        self.confirmed_by_me = 0
        self.received = []
        return True

    def now(self):
        return int(time.monotonic() * 1e6) & 0xFFFFFFFF

    def event(self, kind, payload):
        x, y = (int(v * 256) for v in self.total[:2])
        self.events.append((self.next_event, struct.pack(">IIiiBH", self.next_event, self.now(), x, y, kind, len(payload)) + payload))
        self.next_event += 1

    def build(self, flags=0):
        plain = struct.pack(">III", self.now(), self.now(), self.confirmed_by_me)
        plain += struct.pack(">5i", *(int(v * 256) for v in self.total)) + bytes([flags, len(self.events)])
        plain += b"".join(raw for _, raw in self.events)
        self.counter += 1
        head = packet(0x30, self.session, struct.pack(">Q", self.counter))
        return head + self.out.encrypt(b"\0\0\0\0" + head[8:16], plain, head)

    def send(self, flags=0):
        data = self.build(flags)
        self.socket.send(data)
        return data

    def receive(self, timeout=0.3):
        answer = self.wait(0x30, timeout)
        if answer is None:
            return None
        head = packet(0x30) + answer[:12]
        plain = self.into.decrypt(b"\0\0\0\0" + head[8:16], answer[12:], head)
        _, confirmed, flags, count = struct.unpack(">IIBB", plain[:10])
        self.events = [e for e in self.events if e[0] > confirmed]
        at = 10
        for _ in range(count):
            number, kind, length = struct.unpack(">IBH", plain[at:at + 7])
            if number == self.confirmed_by_me + 1:
                self.confirmed_by_me = number
                self.received.append((kind, plain[at + 7:at + 7 + length]))
            at += 7 + length
        return flags

    def deliver(self):
        """Repeats the events until the PC has confirmed them all."""
        for _ in range(50):
            self.send()
            self.receive(0.05)
            if not self.events:
                return True
        return False


def new_folder(prefix="symbolon-"):
    """Goes away with the test."""
    folder = tempfile.mkdtemp(prefix=prefix)
    atexit.register(shutil.rmtree, folder, ignore_errors=True)
    return folder


def read_log(path):
    return [line.split() for line in open(path).read().splitlines()]


def main():
    if "SYMBOLON_TEST_BUS" not in os.environ:
        # otherwise a Symbolon that is running on this PC would answer in place of the one under test
        os.environ["SYMBOLON_TEST_BUS"] = "1"
        os.execvp("dbus-run-session", ["dbus-run-session", "--", sys.executable, *sys.argv])
    program = sys.argv[1]
    folder = new_folder()
    log = os.path.join(folder, "log")
    env = dict(os.environ, QT_QPA_PLATFORM="offscreen")
    pc = subprocess.Popen([program, "--log", log, "--port", str(PORT), "--store", os.path.join(folder, "devices.json"), "--accept-all", "--background"], env=env)
    try:
        phone = Phone()
        nonce = os.urandom(8)
        answer = None
        for _ in range(40):
            answer = phone.ask(packet(0x01, nonce).ljust(120, b"\0"), 0x02, 0.2)
            if answer:
                break
            time.sleep(0.1)
        expect(answer and answer[:8] == nonce and answer[24] & 1 == 1, "the PC answers the search and pairing is open")
        expect(phone.ask(packet(0x01, nonce), 0x02, 0.2) is None, "a short question gets no answer")

        stranger = Phone()
        stranger.key = os.urandom(32)
        expect(not stranger.connect(), "a phone that is not paired gets no session")

        def shown():
            text = subprocess.run([program, "test-read", "app", "pairingText"], env=env, capture_output=True, text=True, timeout=10).stdout
            return urllib.parse.parse_qs(urllib.parse.urlsplit(json.loads(text)[0]).query)

        code = shown()
        expect(code["port"] == [str(PORT)] and code["name"] == [socket.gethostname()] and code["at"][0], f"the QR code says where the PC is: {code['at']}")
        secret = base64.urlsafe_b64decode(code["key"][0] + "==")
        expect(Phone().pair(os.urandom(16)) == 2, "a phone that has not seen the QR code is refused")
        scanner = Phone()
        expect(scanner.pair(secret) == 0 and scanner.pc_id == base64.urlsafe_b64decode(code["id"][0] + "=="), "pairing by QR code, without six digits")
        expect(scanner.connect(), "and it gets a session")
        subprocess.run([program, "test-call", "app", "openPairing"], env=env, timeout=10)
        fresh = shown()
        expect(fresh["key"] != code["key"], "the next QR code is another one")
        expect(Phone().pair(secret) == 2, "the first one does not work a second time")

        expect(phone.pair() == 0, "pairing")
        expect(oct(os.stat(os.path.join(folder, "devices.json")).st_mode)[-3:] == "600", "only the user can read the keys")
        time.sleep(0.1)
        expect(Phone().pair() == 1, "afterwards pairing is closed")

        expect(phone.connect(), "session")
        phone.send()
        phone.receive()
        time.sleep(0.05)
        phone.send()
        phone.receive()
        info = [p for k, p in phone.received if k == 1]
        expect(info and info[0][5:].decode() == socket.gethostname(), f"screen size and name arrive: {struct.unpack('>HH', info[0][:4]) if info else None}")

        # a movement with a third of the packets lost, then a click
        for i in range(60):
            phone.total[0] += 5.25
            phone.total[1] -= 1.5
            if i % 3:
                phone.send()
            time.sleep(0.006)
        phone.event(1, b"\0\1")
        first = phone.send()
        phone.event(1, b"\0\0")
        expect(phone.deliver(), "click confirmed")
        phone.socket.send(first)  # an attacker repeats the press
        time.sleep(0.15)
        lines = read_log(log)
        moved = [sum(int(l[i]) for l in lines if l[1] == "move") for i in (2, 3)]
        expect(moved == [315, -90], f"the pointer is exactly where it belongs despite the losses: {moved}")
        buttons = [l[2:] for l in lines if l[1] == "button"]
        expect(buttons == [["0", "1"], ["0", "0"]], f"one press, one release: {buttons}")
        before = lines[:next(i for i, l in enumerate(lines) if l[1] == "button")]
        expect(sum(int(l[2]) for l in before if l[1] == "move") == 315, "the click came after the whole movement")

        # typing, backspace, Ctrl+C, scrolling
        start = len(read_log(log))
        phone.event(3, "Hi!".encode())
        phone.event(4, struct.pack(">H", 2))
        phone.event(2, struct.pack(">HB", 29, 1))
        phone.event(3, b"c")
        phone.event(2, struct.pack(">HB", 29, 0))
        phone.total[3] += 240
        expect(phone.deliver(), "text confirmed")
        time.sleep(0.4)
        new = read_log(log)[start:]
        presses = [int(l[2]) for l in new if l[1] == "key" and l[3] == "1"]
        expect(presses == [42, 35, 23, 42, 2, 14, 14, 29, 46], f"keys: {presses}")
        expect(sum(int(l[2]) for l in new if l[1] == "wheel") == 240, "scrolled two notches")
        ctrl = [i for i, l in enumerate(new) if l[1] == "key" and l[2] == "29"]
        c = [i for i, l in enumerate(new) if l[1] == "key" and l[2] == "46"]
        expect(ctrl[0] < c[0] < c[1] < ctrl[1], "C is pressed while Ctrl is held")

        # the phone disappears with the button held
        phone.event(1, b"\0\1")
        phone.deliver()
        time.sleep(2.0)
        expect(read_log(log)[-1][1:] == ["button", "0", "0"], "a held button is released when the phone falls silent")

        # a repeated greeting must not end the running session
        phone.socket.send(phone.hello)
        phone.total[0] += 10
        phone.send()
        expect(phone.receive() is not None, "a replayed greeting changes nothing")

        # a long text, and the app is left at once
        start = len(read_log(log))
        phone.event(3, b"a" * 300)
        phone.send(2)
        time.sleep(0.1)
        while phone.wait(0x30, 0.05):  # answers that nobody has read yet
            pass
        time.sleep(1.2)
        typed = [l for l in read_log(log)[start:] if l[1:] == ["key", "30", "1"]]
        expect(len(typed) == 300, f"what was sent before is still typed to its end: {len(typed)}")
        phone.send()
        expect(phone.receive(0.2) is None, "after the goodbye the session is over")
        expect(phone.connect(), "and a new one starts at once")
    finally:
        pc.terminate()
        expect(pc.wait(5) == 0, "the program ends cleanly")
    print("THERE ARE FAILURES" if failures else "all fine")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
