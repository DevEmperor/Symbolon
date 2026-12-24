#!/usr/bin/env python3
"""Calculates design/themes.json, the colours that the PC and the phone share.

A theme has greys and one single colour, its tint. The two halves of the token, the signs, the switches and the buttons are
that one colour in different strengths, so nothing on a page can clash. Lightness and strength follow the same rules for every
tint, so all of them are equally easy to read. The script refuses to write anything whose texts are too pale.

    ./design/make_themes.py
"""

import json
import math
import os

# hue and strength of the greys, and the tint: a hue out of TINTS, "grey", or where it comes from
THEMES = [
    ("clay", "Clay", (40, 0.006), 24),
    ("aegean", "Aegean", (258, 0.020), 249),
    ("olive", "Olive", (125, 0.010), 129),
    ("murex", "Murex", (330, 0.016), 339),
    ("amber", "Amber", (70, 0.012), 69),
    ("obsidian", "Obsidian", (0, 0.0), "grey"),
    ("marble", "Marble", (0, 0.0), "system"),   # the accent of the system
    ("own", "Your colour", (0, 0.0), "own"),    # picked by the user
]
TINTS = [(9 + 15 * i) % 360 for i in range(24)]
# how strong a hue may be before it hurts, between these it is interpolated
STRENGTHS = [(0, 0.19), (24, 0.19), (69, 0.13), (129, 0.13), (189, 0.11), (249, 0.15), (294, 0.17), (339, 0.18), (360, 0.19)]
# what the user can give to a note or a key of the deck, whatever the theme
PENS = {"amber": 72, "moss": 145, "petrol": 205, "blue": 252, "violet": 300, "rose": 5}


def linear(l, c, h):
    a, b = c * math.cos(math.radians(h)), c * math.sin(math.radians(h))
    x, y, z = l + 0.3963377774 * a + 0.2158037573 * b, l - 0.1055613458 * a - 0.0638541728 * b, l - 0.0894841775 * a - 1.2914855480 * b
    x, y, z = x ** 3, y ** 3, z ** 3
    return (4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z,
            -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z,
            -0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z)


def colour(l, c, h):
    """OKLCH to #rrggbb. What a screen cannot show loses strength, not hue."""
    while c > 0 and not all(-0.0005 <= v <= 1.0005 for v in linear(l, c, h)):
        c -= 0.002
    parts = [min(1, max(0, v)) for v in linear(l, max(c, 0), h)]
    return "#" + "".join(f"{round(255 * (12.92 * v if v <= 0.0031308 else 1.055 * v ** (1 / 2.4) - 0.055)):02x}" for v in parts)


def luminance(text):
    parts = [int(text[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    r, g, b = (v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in parts)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    a, b = sorted((luminance(a), luminance(b)), reverse=True)
    return (a + 0.05) / (b + 0.05)


def readable(l, c, h, grounds, least, step):
    """The nearest lightness at which the colour can be read on all of these."""
    while any(contrast(colour(l, c, h), g) < least for g in grounds):
        l += step
        assert 0 < l < 1, "no readable colour found"
    return colour(l, c, h)


def strength(hue):
    for (a, x), (b, y) in zip(STRENGTHS, STRENGTHS[1:]):
        if a <= hue <= b:
            return x + (y - x) * (hue - a) / (b - a)


GROUNDS = ("ground", "rail", "card", "tile", "top")
HALVES = ("pc", "pcTile", "phone", "phoneTile", "plate", "soft")


def surfaces(dark, grey):
    k = lambda l, more=1.0: colour(l, grey[1] * more, grey[0])
    if dark:
        return {"ground": k(0.178), "rail": k(0.205), "card": k(0.232), "tile": k(0.282), "top": k(0.310), "line": k(0.350), "edge": k(0.62)}
    return {"ground": k(0.962, 0.4), "rail": k(0.938, 0.5), "card": k(0.995, 0.2), "tile": k(0.950, 0.5), "top": k(1.0, 0), "line": k(0.880), "edge": k(0.61)}


def halves(dark, hue, s):
    """The colour as a ground. The PC has the stronger half of the token, the phone the softer one."""
    k = lambda l, part: colour(l, s * part, hue)
    if dark:
        return {"pc": k(0.345, 0.32), "pcTile": k(0.405, 0.34), "phone": k(0.268, 0.12), "phoneTile": k(0.325, 0.15), "plate": k(0.300, 0.20), "soft": k(0.325, 0.36)}
    return {"pc": k(0.865, 0.17), "pcTile": k(0.930, 0.09), "phone": k(0.925, 0.06), "phoneTile": k(0.970, 0.025), "plate": k(0.940, 0.09), "soft": k(0.910, 0.17)}


def tint(dark, hue, s, greys):
    t = halves(dark, hue, s)
    step = 0.005 if dark else -0.005
    # half as strong for the signs on the token, which has colour enough of its own
    t["pcMark"] = readable(0.84 if dark else 0.42, s * 0.5, hue, [t["pc"], t["pcTile"]], 4.6, step)
    t["phoneMark"] = readable(0.79 if dark else 0.47, s * 0.6, hue, [t["phone"], t["phoneTile"], *greys], 4.6, step)
    t["accent"] = readable(0.70 if dark else 0.52, s, hue, greys + [t[n] for n in HALVES if n != "pc"], 4.6, step)
    t["fill"] = readable(0.60, s, hue, ["#ffffff"], 4.6, -0.005)
    t["fillOver"] = readable(0.55, s, hue, ["#ffffff"], 5.6, -0.005)
    return t


def theme(dark, grey, everywhere):
    t = surfaces(dark, grey)
    step = 0.005 if dark else -0.005
    hue, c = grey
    grounds = [t[n] for n in GROUNDS] + everywhere
    t["text"] = colour(0.95 if dark else 0.19, c, hue)
    t["dim"] = readable(0.76 if dark else 0.43, c, hue, grounds, 5.2, step)
    t["faint"] = readable(0.66 if dark else 0.52, c, hue, grounds, 4.55, step)
    t["warn"] = readable(0.79 if dark else 0.47, 0.115, 75, grounds, 4.6, step)
    for name, h in PENS.items():
        t[name + "Plate"] = colour(0.30 if dark else 0.93, 0.045 if dark else 0.035, h)
        t[name] = readable(0.79 if dark else 0.45, 0.115, h, [t[name + "Plate"], t["card"], t["tile"], t["ground"]], 4.6, step)
    for ground in grounds:
        assert contrast(t["text"], ground) >= 7, ground
    return t


def main():
    hues = [(str(h), h, strength(h)) for h in TINTS] + [("grey", 0, 0.0)]
    modes = {}
    for name, dark in (("dark", True), ("light", False)):
        greys = [surfaces(dark, t[2])[n] for t in THEMES for n in GROUNDS]
        everywhere = [value for _, h, s in hues for value in halves(dark, h, s).values()]
        modes[name] = ([theme(dark, t[2], everywhere) for t in THEMES], [tint(dark, h, s, greys) for _, h, s in hues])
    data = {
        "themes": [{"id": t[0], "name": t[1], "tint": str(t[3]), "dark": modes["dark"][0][i], "light": modes["light"][0][i]} for i, t in enumerate(THEMES)],
        "tints": [{"id": id, "icon": [modes["light"][1][i]["fillOver"], colour(0.805, s * 0.42, h)], "dark": modes["dark"][1][i], "light": modes["light"][1][i]}
                  for i, (id, h, s) in enumerate(hues)],
    }
    known = {t["id"] for t in data["tints"]} | {"system", "own"}
    assert all(t["tint"] in known for t in data["themes"])
    here = os.path.dirname(os.path.abspath(__file__))
    with open(os.path.join(here, "themes.json"), "w") as file:
        json.dump(data, file, indent=1)
        file.write("\n")
    # the phone reads the same file
    with open(os.path.join(here, "../android/app/src/main/assets/themes.json"), "w") as file:
        json.dump(data, file, separators=(",", ":"))
    print(len(data["themes"]), "themes,", len(data["tints"]), "tints")


if __name__ == "__main__":
    main()
