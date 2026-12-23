"""“Send to phone” in the menu of GNOME Files. Works as soon as python-nautilus is installed."""

import subprocess

from gi.repository import GObject, Nautilus


class SymbolonMenu(GObject.GObject, Nautilus.MenuProvider):
    def get_file_items(self, *arguments):
        files = arguments[-1]  # older versions pass the window first
        paths = [file.get_location().get_path() for file in files]
        if not paths or None in paths:
            return []
        item = Nautilus.MenuItem(name="Symbolon::send", label="Send to phone")
        item.connect("activate", lambda _: subprocess.Popen(["symbolon", "send", *paths]))
        return [item]
