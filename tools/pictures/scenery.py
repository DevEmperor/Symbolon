"""Landscapes out of a random number, so that no real photo has to be in a picture of the programs."""

import io
import math
import random

from PIL import Image, ImageDraw, ImageFilter

# sky above, sky at the horizon, the nearest hill
SKIES = [((92, 141, 188), (246, 214, 178), (38, 58, 74)), ((58, 74, 122), (240, 158, 122), (34, 30, 56)), ((126, 178, 206), (226, 238, 234), (44, 82, 72)),
         ((44, 56, 92), (150, 134, 170), (20, 26, 46)), ((214, 142, 98), (252, 226, 176), (92, 48, 44)), ((150, 188, 214), (250, 246, 232), (66, 98, 60)),
         ((108, 96, 140), (246, 196, 188), (52, 40, 72)), ((70, 132, 142), (232, 226, 190), (24, 62, 66))]


def mix(a, b, part):
    return tuple(round(x + (y - x) * part) for x, y in zip(a, b))


def landscape(seed, size):
    dice = random.Random(str(seed))
    above, horizon, near = dice.choice(SKIES)
    width, height = size
    picture = Image.new("RGB", size)
    draw = ImageDraw.Draw(picture)
    level = dice.uniform(0.45, 0.62)
    for y in range(height):
        draw.line((0, y, width, y), fill=mix(above, horizon, min(1, y / height / level) ** 1.3))
    if dice.random() < 0.7:
        x, y, r = dice.uniform(0.15, 0.85) * width, level * height * dice.uniform(0.35, 0.8), max(width, height) * dice.uniform(0.025, 0.05)
        glow = Image.new("L", size)
        ImageDraw.Draw(glow).ellipse((x - 2.5 * r, y - 2.5 * r, x + 2.5 * r, y + 2.5 * r), fill=110)
        glow = glow.filter(ImageFilter.GaussianBlur(r * 1.2))
        ImageDraw.Draw(glow).ellipse((x - r, y - r, x + r, y + r), fill=255)
        picture.paste(mix(horizon, (255, 255, 255), 0.75), mask=glow.filter(ImageFilter.GaussianBlur(r * 0.3)))
        draw = ImageDraw.Draw(picture)
    layers = dice.randint(3, 5)
    for layer in range(layers):
        part = (layer + 1) / layers
        base = height * (level + (1 - level) * (part - 1 / layers) * 0.95)
        waves = [(dice.uniform(0.7, 1.6) * 2 ** i, dice.uniform(0, 7), dice.uniform(0.6, 1) * 0.55 ** i) for i in range(6)]
        rough = height * 0.11 * (1.15 - 0.55 * part)
        points = [(x, base - rough * sum(a * math.sin(f * 2 * math.pi * x / width + p) for f, p, a in waves)) for x in range(0, width + 6, 6)]
        draw.polygon([(0, height), *points, (width, height)], fill=mix(horizon, near, 0.18 + 0.82 * part))
    return picture


def data(picture, kind="JPEG"):
    out = io.BytesIO()
    picture.save(out, kind)
    return out.getvalue()


def app_icon(colour, letter="", size=96):
    """A plain icon for an app that does not exist."""
    from PIL import ImageFont
    picture = Image.new("RGBA", (size * 4, size * 4))
    draw = ImageDraw.Draw(picture)
    draw.rounded_rectangle((16, 16, size * 4 - 17, size * 4 - 17), size, fill=colour)
    if letter:
        import os
        font = ImageFont.truetype(os.path.join(os.path.dirname(__file__), "../../design/fonts/commissioner-600.ttf"), size * 2)
        draw.text((size * 2, size * 2), letter, font=font, fill="white", anchor="mm")
    return data(picture.resize((size, size), Image.LANCZOS), "PNG")
