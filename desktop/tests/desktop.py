"""Stand-ins for the services of a desktop, for the private D-Bus session of the tests.

Everything Symbolon does to them is kept in lists, everything they can do to Symbolon is a method here.
"""

import threading
import time

from gi.repository import Gio, GLib


class Service:
    """Offers an object on the bus. The methods of the class are the methods of the interface."""

    NAME = PATH = XML = ""

    def __init__(self, name=None, path=None):
        self.connection = Gio.DBusConnection.new_for_address_sync(
            Gio.dbus_address_get_for_bus_sync(Gio.BusType.SESSION),
            Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION, None, None)
        self.path = path or self.PATH
        for interface in Gio.DBusNodeInfo.new_for_xml(f"<node>{self.XML}</node>").interfaces:
            self.connection.register_object(self.path, interface, self.called, self.read, self.written)
        self.owner = Gio.bus_own_name_on_connection(self.connection, name or self.NAME, Gio.BusNameOwnerFlags.NONE, None, None)

    def called(self, connection, sender, path, interface, method, arguments, invocation):
        self.caller = sender
        try:
            result = getattr(self, method)(*arguments.unpack())
        except Exception as error:  # the caller shall see it, not wait for it
            invocation.return_dbus_error("org.freedesktop.DBus.Error.Failed", repr(error))
            return
        signature = "".join(a.signature for a in invocation.get_method_info().out_args)
        invocation.return_value(GLib.Variant(f"({signature})", (result,)) if signature else None)

    def read(self, connection, sender, path, interface, name):
        kind = next(p.signature for i in Gio.DBusNodeInfo.new_for_xml(f"<node>{self.XML}</node>").interfaces if i.name == interface
                    for p in i.properties if p.name == name)
        return GLib.Variant(kind, self.properties[name])

    def written(self, connection, sender, path, interface, name, value):
        self.properties[name] = value.unpack()
        return True

    def emit(self, interface, signal, kind, *arguments):
        self.connection.emit_signal(None, self.path, interface, signal, GLib.Variant(kind, arguments))

    def leave(self):
        Gio.bus_unown_name(self.owner)
        self.connection.close_sync(None)


class Notifications(Service):
    """Shows notifications: remembers them and lets the test press their buttons."""

    NAME = "org.freedesktop.Notifications"
    PATH = "/org/freedesktop/Notifications"
    XML = """<interface name="org.freedesktop.Notifications">
        <method name="GetCapabilities"><arg type="as" direction="out"/></method>
        <method name="Notify"><arg type="s"/><arg type="u"/><arg type="s"/><arg type="s"/><arg type="s"/><arg type="as"/><arg type="a{sv}"/><arg type="i"/>
            <arg type="u" direction="out"/></method>
        <method name="CloseNotification"><arg type="u"/></method>
        <signal name="NotificationClosed"><arg type="u"/><arg type="u"/></signal>
        <signal name="ActionInvoked"><arg type="u"/><arg type="s"/></signal>
        <signal name="NotificationReplied"><arg type="u"/><arg type="s"/></signal>
    </interface>"""

    def __init__(self):
        self.shown = {}      # number: dict
        self.history = []
        self.next = 1
        super().__init__()

    def GetCapabilities(self):
        return ["actions", "body", "body-markup", "inline-reply", "icon-static", "persistence"]

    def Notify(self, app, replaces, icon, title, body, actions, hints, timeout):
        number = replaces or self.next
        self.next = max(self.next, number + 1)
        note = {"number": number, "app": app, "icon": icon, "title": title, "body": body, "actions": actions, "hints": hints, "timeout": timeout}
        self.shown[number] = note
        self.history.append(note)
        return number

    def CloseNotification(self, number):
        if self.shown.pop(number, None):
            self.emit(self.NAME, "NotificationClosed", "(uu)", number, 3)

    def find(self, title):
        return next((n for n in reversed(list(self.shown.values())) if title in n["title"]), None)

    def press(self, note, action):
        self.emit(self.NAME, "ActionInvoked", "(us)", note["number"], action)

    def reply(self, note, text):
        self.emit(self.NAME, "NotificationReplied", "(us)", note["number"], text)

    def dismiss(self, note):
        self.shown.pop(note["number"], None)
        self.emit(self.NAME, "NotificationClosed", "(uu)", note["number"], 2)


class Player(Service):
    """A media player (MPRIS). Remembers what it was told to do."""

    PATH = "/org/mpris/MediaPlayer2"
    XML = """<interface name="org.mpris.MediaPlayer2"><property name="Identity" type="s" access="read"/><property name="CanRaise" type="b" access="read"/><method name="Raise"/></interface>
    <interface name="org.mpris.MediaPlayer2.Player">
        <method name="PlayPause"/><method name="Play"/><method name="Pause"/><method name="Next"/><method name="Previous"/><method name="Stop"/>
        <method name="SetPosition"><arg type="o"/><arg type="x"/></method>
        <method name="Seek"><arg type="x"/></method>
        <property name="PlaybackStatus" type="s" access="read"/>
        <property name="Metadata" type="a{sv}" access="read"/>
        <property name="Position" type="x" access="read"/>
        <property name="CanGoNext" type="b" access="read"/>
        <property name="CanGoPrevious" type="b" access="read"/>
        <property name="CanSeek" type="b" access="read"/>
        <signal name="Seeked"><arg type="x"/></signal>
    </interface>"""

    def __init__(self, name, identity, title="Something", artist=("Somebody",), art="", length=60_000_000, playing=True, url=""):
        self.calls = []
        data = {"mpris:trackid": GLib.Variant("o", "/track/1"), "xesam:title": GLib.Variant("s", title),
                "xesam:artist": GLib.Variant("as", list(artist)), "mpris:length": GLib.Variant("x", length)}
        if art:
            data["mpris:artUrl"] = GLib.Variant("s", art)
        if url:
            data["xesam:url"] = GLib.Variant("s", url)
        self.properties = {"Identity": identity, "CanRaise": True, "PlaybackStatus": "Playing" if playing else "Paused", "Metadata": data, "Position": 0,
                           "CanGoNext": True, "CanGoPrevious": False, "CanSeek": True}
        super().__init__("org.mpris.MediaPlayer2." + name)

    def __getattr__(self, name):
        if name in ("PlayPause", "Play", "Pause", "Next", "Previous", "Stop", "Raise"):
            return lambda: self.calls.append(name)
        raise AttributeError(name)

    def SetPosition(self, track, position):
        self.calls.append(("SetPosition", track, position))
        self.properties["Position"] = position

    def Seek(self, offset):
        self.calls.append(("Seek", offset))

    def change(self, **values):
        self.properties.update(values)
        self.connection.emit_signal(None, self.path, "org.freedesktop.DBus.Properties", "PropertiesChanged", GLib.Variant(
            "(sa{sv}as)", ("org.mpris.MediaPlayer2.Player", {k: GLib.Variant("s", v) if isinstance(v, str) else GLib.Variant("a{sv}", v) for k, v in values.items()}, [])))

    def tell(self, **data):
        """Another title or cover, or none with None."""
        kinds = {"title": ("xesam:title", "s"), "art": ("mpris:artUrl", "s"), "url": ("xesam:url", "s"), "browser": ("kde:pid", "u")}
        metadata = dict(self.properties["Metadata"])
        for name, value in data.items():
            key, kind = kinds[name]
            metadata.pop(key, None)
            if value is not None:
                metadata[key] = GLib.Variant(kind, value)
        self.change(Metadata=metadata)


class ScreenSaver(Service):
    """Who keeps the screen on."""

    NAME = "org.freedesktop.ScreenSaver"
    PATH = "/ScreenSaver"
    XML = """<interface name="org.freedesktop.ScreenSaver">
        <method name="Inhibit"><arg type="s"/><arg type="s"/><arg type="u" direction="out"/></method>
        <method name="UnInhibit"><arg type="u"/></method>
        <method name="GetActive"><arg type="b" direction="out"/></method>
    </interface>"""

    def __init__(self):
        self.held = {}
        super().__init__()

    def Inhibit(self, app, reason):
        number = 41 + len(self.held)
        self.held[number] = app
        return number

    def UnInhibit(self, number):
        del self.held[number]

    def GetActive(self):
        return False


class Bluez(Service):
    """A Bluetooth adapter that only remembers what it is to say: its kind, and the data by service."""

    NAME = "org.bluez"
    PATH = "/org/bluez/hci0"
    XML = """<interface name="org.bluez.LEAdvertisingManager1">
        <method name="RegisterAdvertisement"><arg type="o"/><arg type="a{sv}"/></method>
        <method name="UnregisterAdvertisement"><arg type="o"/></method>
    </interface>"""

    def __init__(self):
        self.said = None
        super().__init__()

    def RegisterAdvertisement(self, path, options):
        everything = self.connection.call_sync(self.caller, path, "org.freedesktop.DBus.Properties", "GetAll", GLib.Variant("(s)", ("org.bluez.LEAdvertisement1",)),
                                               GLib.VariantType("(a{sv})"), Gio.DBusCallFlags.NONE, 3000, None).unpack()[0]
        self.said = everything["Type"], everything["ServiceData"]

    def UnregisterAdvertisement(self, path):
        self.said = None


class Desktop:
    def __init__(self):
        threading.Thread(target=GLib.MainLoop().run, daemon=True).start()
        self.notifications = Notifications()


def until(condition, seconds=3.0):
    """Waits until the condition gives something, and returns that."""
    end = time.monotonic() + seconds
    while True:
        result = condition()
        if result or time.monotonic() > end:
            return result
        time.sleep(0.02)
