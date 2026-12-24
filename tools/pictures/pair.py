#!/usr/bin/env python3
"""Puts the pictures of pc.py and phone.py together: both programs side by side for the README, light and dark, the themes in one
picture, and the preview that GitHub shows when somebody links to the repository.

    tools/pictures/pair.py
"""

import os

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
PICTURES = ROOT + "/docs/pictures/"


def load(name, height):
    picture = Image.open(PICTURES + name + ".webp").convert("RGBA")
    return picture.resize((round(picture.width * height / picture.height), height), Image.LANCZOS)


def phone(name, height):
    """With a body around the screen."""
    rim = round(height * 0.014)
    screen = load(name, height - 2 * rim)
    large = 4
    body = Image.new("RGBA", ((screen.width + 2 * rim) * large, height * large))
    radius = round(screen.width * 0.12)
    ImageDraw.Draw(body).rounded_rectangle((0, 0, body.width - 1, body.height - 1), (radius + rim) * large, fill="#0b0a0b")
    body = body.resize((screen.width + 2 * rim, height), Image.LANCZOS)
    mask = Image.new("L", (screen.width * large, screen.height * large))
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, mask.width - 1, mask.height - 1), radius * large, fill=255)
    body.paste(screen, (rim, rim), mask.resize(screen.size, Image.LANCZOS))
    return body


def lay(ground, picture, at, dark=False):
    """With a soft shadow below."""
    blur = 26
    shadow = Image.new("RGBA", ground.size)
    shape = Image.new("RGBA", picture.size, (0, 0, 0, 150 if dark else 80))
    shadow.paste(shape, (at[0], at[1] + 14), picture.getchannel("A"))
    ground.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(blur)))
    ground.alpha_composite(picture, at)


def both(pc, app, name, dark):
    window, hand = load(pc, 1240), phone(app, 1160)
    ground = Image.new("RGBA", (window.width + 330, 1400))
    lay(ground, window, (50, 60), dark)
    lay(ground, hand, (ground.width - hand.width - 50, 180), dark)
    ground = ground.resize((ground.width * 1800 // ground.width, ground.height * 1800 // ground.width), Image.LANCZOS)
    ground.save(PICTURES + name + ".webp", quality=88, method=6)


def themes():
    parts = [load("pc-home-" + name, 760) for name in ("aegean", "olive", "murex")]
    ground = Image.new("RGBA", (sum(part.width for part in parts) - 2 * 420 + 100, 960))
    for i, part in enumerate(parts):
        lay(ground, part, (50 + i * (part.width - 420), 40 + i * 50), True)
    ground.resize((1800, ground.height * 1800 // ground.width), Image.LANCZOS).save(PICTURES + "themes.webp", quality=88, method=6)


def preview():
    """1280 to 640, as GitHub wants it, with the name."""
    ground = Image.new("RGBA", (2560, 1280), "#f3f1ef")
    font = lambda weight, size: ImageFont.truetype(f"{ROOT}/design/fonts/commissioner-{weight}.ttf", size)
    draw = ImageDraw.Draw(ground)
    draw.text((140, 440), "Symbolon", font=font(600, 200), fill="#171312")
    for i, line in enumerate(("Your Android phone and your", "Linux PC, directly connected")):
        draw.text((150, 700 + i * 92), line, font=font(400, 72), fill="#5c504e")
    lay(ground, load("pc-home", 1240), (1390, 150))
    lay(ground, phone("phone-home", 1080), (1220, 330))
    ground.convert("RGB").resize((1280, 640), Image.LANCZOS).save(PICTURES + "preview.png", optimize=True)


both("pc-home", "phone-home", "both", False)
both("pc-home-dark", "phone-home-dark", "both-dark", True)
themes()
preview()
