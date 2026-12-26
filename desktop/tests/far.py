#!/usr/bin/env python3
"""Tests the way from outside (far/) without a phone and without the PC program: two of them talk to each other over a relay.

    desktop/tests/far.py [PROGRAM] [RELAY]

Without a relay it takes the public ones of iroh, so this needs the internet. A relay of its own: iroh-relay --dev, http://localhost:3340
"""
import hashlib
import os
import queue
import random
import secrets
import select
import socket
import subprocess
import sys
import threading
import time

PROGRAM = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "../build/symbolon-far")
RELAY = sys.argv[2] if len(sys.argv) > 2 else ""
failed = 0


def check(what, good, note=""):
    global failed
    failed += not good
    print(("  ok    " if good else "  WRONG ") + what + (f"  ({note})" if note != "" else ""), flush=True)


class Side:
    """One of the two programs."""

    def __init__(self, port, relay=RELAY, secret=None):
        self.secret = secret or secrets.token_hex(32)
        self.process = subprocess.Popen([PROGRAM, str(port)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.lines = queue.Queue()
        self.heard = []
        threading.Thread(target=self.listen, daemon=True).start()
        self.say(f"secret {self.secret} {relay}")
        self.id = self.wait("id ")

    def listen(self):
        for line in self.process.stdout:
            self.heard.append(line.strip())
            self.lines.put(line.strip())

    def say(self, line):
        self.process.stdin.write(line + "\n")
        self.process.stdin.flush()

    def wait(self, *starts, seconds=30):
        until = time.time() + seconds
        while time.time() < until:
            try:
                line = self.lines.get(timeout=max(0.01, until - time.time()))
            except queue.Empty:
                break
            for start in starts:
                if line.startswith(start):
                    return line[len(start):]
        return None

    def end(self):
        self.process.stdin.close()
        return self.process.wait(5)


class Echo:
    """What the PC program would be: TCP that answers in upper case or with the sum of what came, and UDP that sends back."""

    def __init__(self):
        self.tcp = socket.create_server(("127.0.0.1", 0))
        self.port = self.tcp.getsockname()[1]
        self.udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.udp.bind(("127.0.0.1", self.port))
        self.guests = []
        threading.Thread(target=self.accept, daemon=True).start()
        threading.Thread(target=self.packets, daemon=True).start()

    def accept(self):
        while True:
            line, address = self.tcp.accept()
            self.guests.append(address[0])
            threading.Thread(target=self.serve, args=(line,), daemon=True).start()

    def serve(self, line):
        with line:
            what = line.recv(1)
            if what == b"s":  # the sum of everything up to the end
                total = hashlib.sha256()
                while piece := line.recv(65536):
                    total.update(piece)
                line.sendall(total.digest())
            elif what == b"g":  # gives so many MB
                for _ in range(line.recv(1)[0] * 16):
                    line.sendall(b"\x5a" * 65536)
            elif what == b"e":
                try:
                    while piece := line.recv(65536):
                        line.sendall(piece)
                except OSError:
                    pass
            elif what == b"w":  # writes until nobody listens any more
                self.cut = None
                began = time.time()
                try:
                    while time.time() - began < 20:
                        line.sendall(b"x" * 1000)
                        time.sleep(0.01)
                except OSError:
                    self.cut = time.time()

    def packets(self):
        while True:
            data, address = self.udp.recvfrom(4096)
            self.udp.sendto(data, address)


def door(phone, port, kind=socket.SOCK_STREAM, known=True):
    line = socket.socket(socket.AF_INET, kind)
    line.bind(("127.0.0.1", 0))
    if known:
        phone.say(f"socket {line.getsockname()[1]}")
        phone.wait("ok ")
    line.settimeout(20)
    line.connect(("127.0.0.1", port))
    return line


def main():
    echo = Echo()
    pc, phone = Side(echo.port), Side(1)
    relay = pc.wait("relay ")
    check("the PC is at a relay", bool(relay), relay)

    phone.say(f"call {pc.id} {relay}")
    answer = phone.wait("entrance ", "failed ")
    time.sleep(1)
    check("a phone that is not allowed stays outside", not any("phone" in line for line in pc.heard), answer)

    pc.say(f"allow {phone.id}")
    began = time.time()
    phone.say(f"call {pc.id} {relay}")
    port = int(phone.wait("entrance ") or 0)
    check("an allowed one comes in", port > 0, f"{time.time() - began:.2f} s")
    came = pc.wait(f"phone {phone.id} ", seconds=5)
    check("the PC says so", came is not None, came)

    line = door(phone, port)
    line.sendall(b"e" + b"hello")
    check("what goes in comes out", line.recv(100) == b"hello")
    check("the program sees that it comes from outside", echo.guests == ["127.0.0.2"], echo.guests)
    trips = []
    for _ in range(20):
        began = time.time()
        line.sendall(b"x")
        line.recv(1)
        trips.append(time.time() - began)
    line.close()
    check("there and back", True, f"{sorted(trips)[10] * 1000:.1f} ms")

    big = random.randbytes(20 * 1024 * 1024)
    line = door(phone, port)
    began = time.time()
    line.sendall(b"s" + big)
    line.shutdown(socket.SHUT_WR)
    check("20 MB arrive whole, and the answer after the end as well", line.recv(32) == hashlib.sha256(big).digest(), f"{20 * 8 / (time.time() - began):.0f} Mbit/s")
    line.close()

    line = door(phone, port)
    began = time.time()
    line.sendall(b"g" + bytes([20]))
    got = 0
    while piece := line.recv(1 << 20):
        got += len(piece)
    check("20 MB in the other direction", got == 20 * 1024 * 1024, f"{20 * 8 / (time.time() - began):.0f} Mbit/s")
    line.close()

    line = door(phone, port)
    line.sendall(b"w")
    line.recv(1000)
    began = time.time()
    line.close()
    while time.time() - began < 10 and echo.cut is None:
        time.sleep(0.02)
    check("who still writes notices that nobody listens", echo.cut is not None, echo.cut and f"{echo.cut - began:.2f} s")

    udp = door(phone, port, socket.SOCK_DGRAM)
    for size in (1, 60, 900, 1200, 1300, 1472):
        content = random.randbytes(size)
        arrived = False
        for _ in range(3):
            udp.send(content)
            if select.select([udp], [], [], 2)[0] and udp.recv(4096) == content:
                arrived = True
                break
        check(f"a packet of {size} bytes", arrived)
    count = 0
    for number in range(500):
        udp.send(number.to_bytes(4, "big") + b"p" * 60)
        time.sleep(0.002)
        while select.select([udp], [], [], 0)[0]:
            udp.recv(4096)
            count += 1
    while select.select([udp], [], [], 0.5)[0]:
        udp.recv(4096)
        count += 1
    check("500 packets of a pointer", count > 480, count)

    stranger = door(phone, port, known=False)
    stranger.settimeout(2)
    try:
        stranger.sendall(b"ehello")
        reply = stranger.recv(10)
    except OSError as error:
        reply = type(error).__name__
    check("another app of the phone cannot use the entrance", reply != b"hello", reply)
    udp = door(phone, port, socket.SOCK_DGRAM, known=False)
    udp.send(b"hello")
    check("nor with a packet", not select.select([udp], [], [], 1.5)[0])

    phone.say("path")
    print("        the way:", phone.wait("path "))
    phone.say("hang-up")
    check("the PC hears that it is over", pc.wait(f"phone {phone.id} gone", seconds=5) is not None)
    began = time.time()
    phone.say(f"call {pc.id} {relay}")
    check("it comes back with the same entrance", phone.wait("entrance ") == str(port), f"{time.time() - began:.2f} s")
    line = door(phone, port)
    line.sendall(b"ehello")
    check("and it works", line.recv(100) == b"hello")

    pc.say("allow")
    check("who is removed has to leave", pc.wait(f"phone {phone.id} gone", seconds=5) is not None)
    line.settimeout(5)
    try:
        rest = line.recv(10)
    except TimeoutError:
        rest = None
    except OSError:
        rest = b""
    check("and its connections end", rest == b"")
    phone.say(f"call {pc.id} {relay}")
    answer = phone.wait("entrance ", "failed ")
    phone.say("path")
    check("and it cannot come back", phone.wait("path ") == "none", answer)

    check("both end when their line is closed", phone.end() == 0 and pc.end() == 0)
    print("all fine" if not failed else f"{failed} WRONG")
    sys.exit(bool(failed))


main()
