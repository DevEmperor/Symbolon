#!/usr/bin/env python3
"""Makes the files in design/fonts out of the complete Commissioner of Google Fonts (SIL Open Font License).

Only the weights 400 to 700 and the Latin, Greek and Cyrillic letters are kept, a third of the size. The names are put
right as well: without that, programs take the font for one that exists in "Thin" only.

    ./design/make_font.py "Commissioner[FLAR,VOLM,slnt,wght].ttf"      needs python-fonttools
"""

import os
import shutil
import sys

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables._f_v_a_r import NamedInstance
from fontTools.varLib import instancer

LETTERS = "U+0020-007E,U+00A0-024F,U+0374-03D7,U+0400-045F,U+1E00-1EFF,U+2000-206F,U+20A0-20BF,U+2113,U+2116,U+2122,U+2190-2193,U+2200-22FF"
WEIGHTS = {"Regular": 400, "Medium": 500, "SemiBold": 600, "Bold": 700}


def main(source):
    font = TTFont(source)
    options = subset.Options(layout_features=["*"], name_IDs=["*"], notdef_outline=True)
    subsetter = subset.Subsetter(options)
    subsetter.populate(unicodes=subset.parse_unicodes(LETTERS))
    subsetter.subset(font)
    others = {axis.axisTag: 0 for axis in font["fvar"].axes if axis.axisTag != "wght"}
    font = instancer.instantiateVariableFont(font, {"wght": (400, 700), **others})

    names = font["name"]
    for number in (16, 17):
        names.removeNames(nameID=number)
    for number, text in {1: "Commissioner", 2: "Regular", 4: "Commissioner Regular", 6: "Commissioner-Regular"}.items():
        names.setName(text, number, 3, 1, 0x409)
    font["fvar"].instances = []
    for text, weight in WEIGHTS.items():
        instance = NamedInstance()
        instance.subfamilyNameID = names.addMultilingualName({"en": text}, mac=False)
        instance.coordinates = {"wght": weight}
        font["fvar"].instances.append(instance)
    font["OS/2"].usWeightClass = 400

    # the phone takes all weights out of one file, Qt only finds them in files of their own
    folder = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fonts")
    font.save(os.path.join(folder, "commissioner.ttf"))
    shutil.copy(os.path.join(folder, "commissioner.ttf"), os.path.join(folder, "../../android/app/src/main/res/font"))
    for text in ("Regular", "Medium", "SemiBold"):
        single = instancer.instantiateVariableFont(TTFont(os.path.join(folder, "commissioner.ttf")), {"wght": WEIGHTS[text]})
        names = single["name"]
        plain = text == "Regular"
        for number, value in {1: "Commissioner" + ("" if plain else " " + text), 2: "Regular", 3: "Symbolon-Commissioner-" + text, 4: "Commissioner " + text, 6: "Commissioner-" + text}.items():
            names.setName(value, number, 3, 1, 0x409)
        if not plain:
            names.setName("Commissioner", 16, 3, 1, 0x409)
            names.setName(text, 17, 3, 1, 0x409)
        single["OS/2"].usWeightClass = WEIGHTS[text]
        if "STAT" in single:
            del single["STAT"]
        single.save(os.path.join(folder, f"commissioner-{WEIGHTS[text]}.ttf"))
    for name in sorted(os.listdir(folder)):
        print(os.path.getsize(os.path.join(folder, name)) // 1024, "KB", name)


if __name__ == "__main__":
    main(sys.argv[1])
