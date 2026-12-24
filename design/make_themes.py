#!/usr/bin/env python3
"""Calculates design/themes.json, the colours that the PC and the phone share.

A theme is a handful of hues. Lightness and strength are the same for all of them, so every theme is equally easy to
read. The script refuses to write a theme whose texts are too pale.

    ./design/make_themes.py
"""

import json
import math
import os

# hue and strength of the greys, hues of this PC, of the phone and of the accent
THEMES = [
    ("clay", "Clay", (40, 0.006), 245, 47, 24, 0.19),
    ("aegean", "Aegean", (258, 0.026), 235, 75, 250, 0.15),
    ("olive", "Olive", (125, 0.012), 200, 90, 128, 0.13),
    ("murex", "Murex", (320, 0.026), 285, 355, 335, 0.17),
    ("amber", "Amber", (70, 0.012), 225, 45, 68, 0.13),
    ("marble", "Marble", (0, 0.0), 250, 60, None, 0.15),  # the accent of the system
]
SECTIONS = {"amber": 72, "moss": 145, "petrol": 205, "blue": 252, "violet": 300, "rose": 5}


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


def mode(dark, grey, pc, phone, accent, strength):
    hue, c = grey
    k = lambda l, more=1.0: colour(l, c * more, hue)
    if dark:
        t = {"ground": k(0.178), "rail": k(0.205), "card": k(0.232), "tile": k(0.282), "top": k(0.310), "line": k(0.350), "edge": k(0.62)}
        t |= {"pc": colour(0.290, 0.042, pc), "pcTile": colour(0.350, 0.050, pc), "phone": colour(0.290, 0.050, phone), "phoneTile": colour(0.350, 0.060, phone)}
        step, tint, plate = 0.005, 0.79, (0.30, 0.045)
    else:
        t = {"ground": k(0.962, 0.4), "rail": k(0.938, 0.5), "card": k(0.995, 0.2), "tile": k(0.950, 0.5), "top": k(1.0, 0), "line": k(0.880), "edge": k(0.61)}
        t |= {"pc": colour(0.900, 0.027, pc), "pcTile": colour(0.955, 0.013, pc), "phone": colour(0.905, 0.044, phone), "phoneTile": colour(0.955, 0.020, phone)}
        step, tint, plate = -0.005, 0.45, (0.93, 0.035)
    everywhere = list(t[n] for n in ("ground", "rail", "card", "tile", "pc", "pcTile", "phone", "phoneTile", "top"))
    t["text"] = k(0.95 if dark else 0.19)
    t["dim"] = readable(0.76 if dark else 0.43, c, hue, everywhere, 6.0, step)
    t["faint"] = readable(0.66 if dark else 0.52, c, hue, everywhere, 4.55, step)
    t["pcMark"] = readable(tint, 0.075, pc, [t["pc"], t["pcTile"], t["card"], t["tile"]], 4.6, step)
    t["phoneMark"] = readable(tint, 0.085, phone, [t["phone"], t["phoneTile"], t["card"], t["tile"]], 4.6, step)
    if accent is not None:
        t["soft"] = colour(0.30, strength * 0.42, accent) if dark else colour(0.935, strength * 0.24, accent)
        t["accent"] = readable(0.70 if dark else 0.52, strength, accent, everywhere + [t["soft"]], 4.6, step)
        t["fill"] = readable(0.60, strength, accent, ["#ffffff"], 4.6, -0.005)
        t["fillOver"] = readable(0.55, strength, accent, ["#ffffff"], 5.6, -0.005)
    t["warn"] = readable(0.79 if dark else 0.47, 0.115, 75, everywhere, 4.6, step)
    t["good"] = readable(0.78 if dark else 0.47, 0.13, 152, everywhere, 4.6, step)
    for name, h in SECTIONS.items():
        t[name + "Plate"] = colour(plate[0], plate[1], h)
        t[name] = readable(tint, 0.115, h, [t[name + "Plate"], t["card"], t["tile"], t["ground"]], 4.6, step)
    for name in ("text", "dim", "faint", "warn", "good"):
        for ground in everywhere:
            assert contrast(t[name], ground) >= 4.5, (name, ground)
    for ground in everywhere:
        assert contrast(t["edge"], ground) >= 2.6, ("edge", ground, contrast(t["edge"], ground))
    return t


def main():
    themes = [{"id": i, "name": n, "dark": mode(True, g, pc, phone, a, s), "light": mode(False, g, pc, phone, a, s)} for i, n, g, pc, phone, a, s in THEMES]
    here = os.path.dirname(os.path.abspath(__file__))
    with open(os.path.join(here, "themes.json"), "w") as file:
        json.dump(themes, file, indent=1)
        file.write("\n")
    # the phone reads the same file
    assets = os.path.join(here, "../android/app/src/main/assets")
    os.makedirs(assets, exist_ok=True)
    with open(os.path.join(assets, "themes.json"), "w") as file:
        json.dump(themes, file, separators=(",", ":"))
    print(len(themes), "themes,", len(themes[0]["dark"]), "colours each")


if __name__ == "__main__":
    main()
