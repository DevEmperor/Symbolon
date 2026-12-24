#!/usr/bin/env python3
"""Reads along like somebody else in the network, and shows whatever can be read.

    ./tests/wire.py build/symbolon

The other tests run in a network of their own, in which every packet is recorded. What goes to the ports of Symbolon must not
contain anything readable, apart from what two devices need to find each other. The page for browsers is not encrypted: it runs
at the end, to show that this test would see it.
"""

import collections
import os
import re
import socket
import struct
import subprocess
import sys
import threading

GROUPS = ["saving", "notifications", "calls", "messages", "phone_media", "phone_files", "pc_files", "photos", "notes", "history", "folder_sync",
          "commands", "terminal", "mirror", "camera", "pc_screen", "switches", "volume", "local_send", "quick_share"]
READABLE = re.compile(rb"[\x20-\x7e]{24,}")
PORT = 29900
HERE = os.path.dirname(os.path.abspath(__file__))

if os.environ.get("SYMBOLON_WIRE") != "1":
    os.environ["SYMBOLON_WIRE"] = "1"
    os.execvp("unshare", ["unshare", "--map-current-user", "--net", "--keep-caps", sys.executable, os.path.abspath(__file__), *sys.argv[1:]])

# the second one is there so that this PC has an address to show, as it would at home
for command in ("link set lo up", "route add 224.0.0.0/4 dev lo", "link add home type dummy", "address add 192.168.77.2/24 dev home", "link set home up"):
    subprocess.run(["ip", *command.split()], check=True)


class Ear:
    """Everything that goes over the wire to or from the given ports, by port."""

    def __init__(self, ports):
        self.ports = ports
        self.bytes = collections.Counter()
        self.found = collections.defaultdict(collections.Counter)
        self.socket = socket.socket(socket.AF_PACKET, socket.SOCK_DGRAM, socket.htons(3))
        self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 1 << 28)
        self.socket.bind(("lo", 0))
        threading.Thread(target=self.listen, daemon=True).start()

    def listen(self):
        while True:
            packet, (_, _, way, *_) = self.socket.recvfrom(70000)
            if way == socket.PACKET_OUTGOING or packet[0] >> 4 != 4 or packet[9] not in (6, 17):
                continue
            at = (packet[0] & 15) * 4
            sender, receiver = struct.unpack(">2H", packet[at:at + 4])
            port = receiver if receiver in self.ports else sender
            if port not in self.ports:
                continue
            content = packet[at + (8 if packet[9] == 17 else (packet[at + 12] >> 4) * 4):]
            self.bytes[port] += len(content)
            for text in READABLE.findall(content):
                self.found[port][text[:400]] += 1


def run(name, *arguments):
    environment = {**os.environ, "SYMBOLON_TEST_PORT": str(PORT)}
    done = subprocess.run([sys.executable, *arguments], env=environment, capture_output=True, text=True, timeout=90)
    print(f"  {'ok  ' if done.returncode == 0 else 'FAILED'} {name}", flush=True)
    if done.returncode:
        print(*[line for line in (done.stdout + done.stderr).splitlines() if not line.startswith("  ok")][-6:], sep="\n")
    return done.returncode == 0


program = sys.argv[1]
names = {PORT: "phone and PC", PORT + 2: "LocalSend", PORT + 3: "Quick Share"}
# what devices in the same network may read, because they look for each other
KNOWN = {
    PORT: [],
    PORT + 2: [rb'"fingerprint"'],
    PORT + 3: [rb"n=[\w-]+$", rb"^x+$"],  # its name, and the nonsense of the test
}

ear = Ear(names)
well = True
for name in ("phone", "channel"):
    well &= run(name, f"{HERE}/{name}.py", program)
for name in sys.argv[2:] or GROUPS:
    well &= run(name, f"{HERE}/features.py", program, name)
for port, name in names.items():
    readable = {text: count for text, count in ear.found[port].items() if not any(re.search(known, text) for known in KNOWN[port])}
    print(f"{name}: {ear.bytes[port] / 1e6:.1f} MB recorded, {len(readable)} readable pieces")
    for text, count in list(readable.items())[:12]:
        print(f"      {count} × {text.decode()}")
    well &= ear.bytes[port] > 0 and not readable

ear.found.clear()
run("web_share", f"{HERE}/features.py", program, "web_share")
seen = any(b"GET /" in text for text in ear.found[PORT])
print("the page for browsers can be read, as expected" if seen else "FAILED this test does not see anything")
sys.exit(0 if well and seen else 1)
