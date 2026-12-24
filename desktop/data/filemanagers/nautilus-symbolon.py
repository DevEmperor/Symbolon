"""“Send to phone” in the menu of GNOME Files. Works as soon as python-nautilus is installed."""

import subprocess

from gi.repository import GObject, Nautilus


class SymbolonMenu(GObject.GObject, Nautilus.MenuProvider):
    def get_file_items(self, *arguments):
        files = arguments[-1]  # older versions pass the window first
        paths = [file.get_location().get_path() for file in files]
        if not paths or None in paths:
            return []
        items = []
        for command, label in (("send", "Send to phone"), ("share", "Share by QR code")):
            item = Nautilus.MenuItem(name=f"Symbolon::{command}", label=label)
            item.connect("activate", lambda _, command=command: subprocess.Popen(["symbolon", command, *paths]))
            items.append(item)
        return items
