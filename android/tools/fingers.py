#!/usr/bin/env python3
"""Real multi-touch on the emulator: writes the events of several fingers to its touch screen.

    ./tools/fingers.py SERIAL "0:540,900>800,900" "1:200,2000"   two fingers for 400 ms: one moves, one rests
    options: --ms 400  --taps 1

Needs a system image with `adb root` (the ones without Google Play). Positions are pixels of the screen.
"""

import argparse
import re
import struct
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument("serial")
parser.add_argument("fingers", nargs="+")
parser.add_argument("--ms", type=int, default=400)
parser.add_argument("--taps", type=int, default=1)
options = parser.parse_args()


def adb(*arguments, **more):
    return subprocess.run(["adb", "-s", options.serial, *arguments], capture_output=True, **more).stdout


listing = adb("shell", "getevent", "-pl").decode()
device = None
for block in listing.split("add device")[1:]:
    if "ABS_MT_POSITION_X" in block and "ABS_MT_SLOT" in block:
        device = re.search(r"(/dev/input/event\d+)", block).group(1)
        most = [int(re.search(axis + r".*max (\d+)", block).group(1)) for axis in ("ABS_MT_POSITION_X", "ABS_MT_POSITION_Y")]
        break
width, height = map(int, re.search(rb"(\d+)x(\d+)", adb("shell", "wm", "size")).groups())

paths = []
for text in options.fingers:
    slot, way = text.split(":")
    points = [tuple(map(float, p.split(","))) for p in way.split(">")]
    paths.append((int(slot), points[0], points[-1]))

STEP = 8


def event(kind, code, value):
    return struct.pack("<qqHHi", 0, 0, kind, code, value)


def place(position):
    return event(3, 0x35, round(position[0] * most[0] / width)) + event(3, 0x36, round(position[1] * most[1] / height))


frames = []
for tap in range(options.taps):
    data = b""
    for slot, start, _ in paths:
        data += event(3, 0x2F, slot) + event(3, 0x39, 100 + 10 * tap + slot) + place(start) + event(3, 0x3A, 50)
    frames.append(data + event(1, 0x14A, 1) + event(0, 0, 0))
    steps = max(1, options.ms // STEP)
    for i in range(1, steps + 1):
        data = b""
        for slot, start, end in paths:
            part = i / steps
            data += event(3, 0x2F, slot) + place((start[0] + (end[0] - start[0]) * part, start[1] + (end[1] - start[1]) * part))
        frames.append(data + event(0, 0, 0))
    data = b""
    for slot, _, _ in paths:
        data += event(3, 0x2F, slot) + event(3, 0x39, -1)
    frames.append(data + event(1, 0x14A, 0) + event(0, 0, 0))
    frames += [b""] * (80 // STEP)



def octal(frame):
    return "".join("\\%03o" % byte for byte in frame)


# one script, played in real time on the phone itself: adb would be far too uneven
script = "".join((f"printf '{octal(frame)}' >&3\n" if frame else "") + f"sleep {STEP / 1000}\n" for frame in frames)
adb("shell", "sh", input=(f"exec 3>{device}\n" + script).encode())
