#!/usr/bin/env python3
"""Draws the icon of Symbolon: a token, broken along a line into the half of the PC and the half of the phone.

It writes the icon of the PC program and of its tray, the launcher icons of the phone app, one for every tint of
themes.json, with their plain version for coloured home screens, and the small sign for notifications. All of them have
the same line. An Android app cannot colour its icon itself: the manifest has a way into the app for every colour, of
which only one is switched on at a time."""
import json
import math
import pathlib

ROOT = pathlib.Path(__file__).parent.parent
MAIN = ROOT / "android/app/src/main"
MADE = "Written by design/make_icon.py"

# the tint of the first theme
USUAL = "24"
GAP = "#FFFFFF"

# how far down the line, and how far to its side, for a token that reaches from -1 to 1
SEAM = [(-1.8, 0), (-0.73, -0.13), (-0.32, 0.18), (0.12, -0.215), (0.53, 0.145), (0.88, -0.085), (1.8, 0)]
TURN = math.radians(14)
WORN = 0.043


def number(value):
    return f"{value:.2f}".rstrip("0").rstrip(".")


def pair(point):
    return ",".join(map(number, point))


def seam(middle, reach, shift, top, bottom):
    """The corners of the line between two heights."""
    points = []
    for along, aside in SEAM:
        x, y = aside * reach + shift, along * reach
        points.append((middle + x * math.cos(TURN) - y * math.sin(TURN), middle + x * math.sin(TURN) + y * math.cos(TURN)))

    def cut(a, b, y):
        return a[0] + (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]), y

    inside = [i for i, point in enumerate(points) if top < point[1] < bottom]
    first, last = inside[0], inside[-1]
    return [cut(points[first - 1], points[first], top), *(points[i] for i in inside), cut(points[last], points[last + 1], bottom)]


def worn(points, by):
    """A path along the points whose corners are a little round."""
    path = "M" + pair(points[0])
    for before, here, after in zip(points, points[1:], points[2:]):
        def toward(other):
            part = min(by / math.dist(other, here), 0.45)
            return here[0] + (other[0] - here[0]) * part, here[1] + (other[1] - here[1]) * part

        path += f" L{pair(toward(before))} Q{pair(here)} {pair(toward(after))}"
    return path + " L" + pair(points[-1])


def halves(size, reach, gap, corner, line=None):
    """The two halves of a rounded square that reaches this far from the middle. Its line can be that of a smaller one."""
    middle = size / 2
    low, high = middle - reach, middle + reach
    result = []
    for near, inward, shift in ((low, 1, -gap / 2), (high, -1, gap / 2)):
        path = worn(seam(middle, line or reach, shift, low, high), WORN * (line or reach))
        if corner:
            arc = f"A{pair((corner, corner))} 0 0,{1 if inward > 0 else 0} "
            aside = near + inward * corner
            path += f" L{pair((aside, high))} {arc}{pair((near, high - corner))} L{pair((near, low + corner))} {arc}{pair((aside, low))} Z"
        else:
            path += f" L{pair((near, high))} L{pair((near, low))} Z"
        result.append(path)
    return result


def xml(path, *lines):
    path.write_text("\n".join(['<?xml version="1.0" encoding="utf-8"?>', f"<!-- {MADE} -->", *lines, ""]))


def vector(name, size, paths):
    """An Android drawable out of paths, colours and how much they cover."""
    lines = [f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{size}dp" '
             f'android:viewportWidth="{size}" android:viewportHeight="{size}">']
    for path, colour, alpha in paths:
        cover = f' android:fillAlpha="{alpha}"' if alpha < 1 else ""
        lines.append(f'    <path android:fillColor="{colour}"{cover} android:pathData="{path}" />')
    xml(MAIN / f"res/drawable/{name}.xml", *lines, "</vector>")


def main():
    tints = {t["id"]: t["icon"] for t in json.loads((ROOT / "design/themes.json").read_text())["tints"]}

    left, right = halves(128, 56, 4, 31)
    strong, soft = tints[USUAL]
    (ROOT / "desktop/data/net.devemperor.Symbolon.svg").write_text(f"""<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">
  <!-- A token in two halves that belong together. {MADE} -->
  <path fill="{strong}" d="{left}"/>
  <path fill="{soft}" d="{right}"/>
</svg>
""")
    left, right = halves(24, 9.5, 1.7, 5.4)
    (ROOT / "desktop/icons/tray.svg").write_text(f"""<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="#000000"><path d="{left}"/><path id="phone" fill-opacity="0.65" d="{right}"/></svg>
""")

    left, right = halves(24, 10, 1.7, 5.6)
    vector("ic_notification", 24, [(left, "#FFFFFF", 1), (right, "#FFFFFF", 0.6)])
    left, right = halves(108, 25, 2.8, 14)
    vector("ic_launcher_monochrome", 108, [(left, "#FFFFFF", 1), (right, "#FFFFFF", 0.6)])
    vector("ic_launcher_background", 108, [("M0,0h108v108h-108z", GAP, 1)])
    # the launcher cuts its own shape out of the whole picture, of which 72 are to be seen
    left, right = halves(108, 54, 2.8, 0, line=36)
    xml(MAIN / "res/values/icon.xml", "<resources>", f'    <string name="icon_left" translatable="false">{left}</string>',
        f'    <string name="icon_right" translatable="false">{right}</string>', "</resources>")
    ways = []
    for tint, (strong, soft) in tints.items():
        name = "ic_launcher" if tint == USUAL else f"ic_launcher_{tint}"
        vector(f"{name}_foreground", 108, [("@string/icon_left", strong, 1), ("@string/icon_right", soft, 1)])
        xml(MAIN / f"res/mipmap-anydpi-v26/{name}.xml", '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">',
            '    <background android:drawable="@drawable/ic_launcher_background" />', f'    <foreground android:drawable="@drawable/{name}_foreground" />',
            '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />', "</adaptive-icon>")
        ways.append(f"""        <activity-alias
            android:name=".Icon{tint.capitalize()}"
            android:enabled="{str(tint == USUAL).lower()}"
            android:exported="true"
            android:icon="@mipmap/{name}"
            android:targetActivity=".MainActivity">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
            <meta-data android:name="android.app.shortcuts" android:resource="@xml/share_targets" />
        </activity-alias>
""")
    manifest = MAIN / "AndroidManifest.xml"
    text = manifest.read_text()
    start, end = "        <!-- the icon in every colour, written by design/make_icon.py -->\n", "        <!-- end of the icons -->\n"
    before, rest = text.split(start)
    manifest.write_text(before + start + "".join(ways) + end + rest.split(end)[1])


if __name__ == "__main__":
    main()
