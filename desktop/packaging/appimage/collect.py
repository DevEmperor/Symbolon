#!/usr/bin/env python3
"""Puts everything into the folder of the AppImage that the program needs and that not every system has.

    collect.py TOOLCHAIN BUILD APPDIR

TOOLCHAIN is the environment with Qt and the compiler, BUILD the folder that build.sh has filled.
"""

import json
import os
import re
import shutil
import subprocess
import sys

toolchain, build, appdir = (os.path.realpath(path) for path in sys.argv[1:4])
HERE = os.path.dirname(os.path.realpath(__file__))
DESKTOP = os.path.dirname(os.path.dirname(HERE))
LIB = os.path.join(appdir, "usr/lib")

# Comes from the system: the C library, the graphics driver and what it shares with us, and what every desktop has.
# Another one than that of the system would not fit to its drivers or services.
OF_SYSTEM = re.compile(r"^(ld-linux.*|lib(c|m|dl|rt|pthread|resolv|util|anl)|lib(GL|EGL|GLX|GLdispatch|OpenGL|gbm|drm)"
                       r"|lib(X11|X11-xcb|xcb|xcb-dri2|xcb-dri3|xcb-present|z|expat|dbus-1))\.so")

# Lie in folders of their own, launcher.c decides which of them are used.
SPARE = {
    "stdc++": ["libstdc++.so.6", "libgcc_s.so.1"],
    "wayland": ["libwayland-client.so.0", "libwayland-cursor.so.0", "libwayland-egl.so.1"],
    "va": ["libva.so.2", "libva-drm.so.2"],
    "pulse": ["libpulse.so.0", "libpulse-simple.so.0"],
    "pipewire": ["libpipewire-0.3.so.0"],
}

PLUGINS = [
    "platforms/libqxcb.so", "platforms/libqwayland.so", "platforms/libqoffscreen.so", "platformthemes/libqxdgdesktopportal.so",
    "platforminputcontexts/libcomposeplatforminputcontextplugin.so", "platforminputcontexts/libibusplatforminputcontextplugin.so",
    "imageformats/libqjpeg.so", "imageformats/libqgif.so", "imageformats/libqwebp.so", "imageformats/libqsvg.so", "imageformats/libqico.so",
    "iconengines/libqsvgicon.so", "tls/libqopensslbackend.so",
    "wayland-shell-integration/libxdg-shell.so", "wayland-graphics-integration-client/libqt-plugin-wayland-egl.so",
    "xcbglintegrations/libqxcb-egl-integration.so", "xcbglintegrations/libqxcb-glx-integration.so",
]

# Paths of the toolchain that are built into its libraries, and where the same thing lies on a real system
PLACES = {
    "/share/X11/xkb": "/usr/share/X11/xkb",
    "/share/xkeyboard-config-2": "/usr/share/X11/xkb",
    "/share/X11/locale": "/usr/share/X11/locale",
    "/etc/xkb": "/etc/xkb",
    "/etc/fonts": "/etc/fonts",
    "/share/fonts": "/usr/share/fonts",
    "/fonts": "/usr/share/fonts",
    "/share/xml/fontconfig": "/usr/share/xml/fontconfig",
    "/share/fontconfig": "/usr/share/fontconfig",
    "/share/locale": "/usr/share/locale",
    "/var/cache/fontconfig": "/var/cache/fontconfig",
    "/lib/dri": "/usr/lib64/dri:/usr/lib/dri:/usr/lib/x86_64-linux-gnu/dri",
    "/ssl": "/etc/ssl",
    "/etc/ssl": "/etc/ssl",
    "/share": "/usr/share",
    "/etc": "/etc",
    "/var": "/var",
}


OURS = [toolchain.encode(), os.path.join(build, "own").encode(), build.encode()]


def needed(path):
    said = subprocess.run(["readelf", "-d", path], capture_output=True, text=True).stdout
    return re.findall(r"\(NEEDED\).*\[(.+)\]", said)


def find(name):
    for folder in (os.path.join(build, "own/lib"), os.path.join(toolchain, "lib"), os.path.join(toolchain, "lib/pulseaudio")):
        path = os.path.join(folder, name)
        if os.path.exists(path):
            return path
    sys.exit(f"{name} is missing")


def put(source, target):
    os.makedirs(os.path.dirname(target), exist_ok=True)
    shutil.copyfile(os.path.realpath(source), target)
    os.chmod(target, 0o755)


def adapt(path):
    """Takes the paths of the toolchain out of a file, without moving anything in it."""
    with open(path, "rb") as file:
        data = file.read()

    def real(found):
        text = found.group(2)
        for start in sorted(PLACES, key=len, reverse=True):
            if text.startswith(start.encode()):
                place = PLACES[start].encode() + text[len(start):]
                break
        else:
            place = b"/usr" + text
        for more in OURS:  # a list of options can have several
            place = place.replace(more, b"/usr")
        if len(place) > len(found.group(0)):
            sys.exit(f"{path}: no room for {place.decode()}")
        return place.ljust(len(found.group(0)), b"\0")

    changed = re.sub(b"(" + b"|".join(map(re.escape, OURS)) + rb")([^\0]*)", real, data)
    if changed != data:
        assert len(changed) == len(data)
        with open(path, "wb") as file:
            file.write(changed)


files = []     # in the AppImage
sources = set()  # where they come from
waiting = []


def add(source, target):
    put(source, target)
    files.append(target)
    sources.add(os.path.realpath(source))
    waiting.append(target)


def write_licences():
    """The licence texts of everything that is in the AppImage, and a list of it."""
    folder = os.path.join(appdir, "usr/share/licenses")
    packages = []
    meta = os.path.join(toolchain, "conda-meta")
    for name in sorted(os.listdir(meta)):
        if name.endswith(".json"):
            with open(os.path.join(meta, name)) as file:
                package = json.load(file)
            if sources & {os.path.join(toolchain, path) for path in package["files"]}:
                packages.append((package["name"], package["version"], package["license"], os.path.join(package["extracted_package_dir"], "info/licenses")))
    for name in sorted(os.listdir(os.path.join(build, "src"))):
        path = os.path.join(build, "src", name)
        if name.startswith(("ffmpeg-", "layer-shell-qt-")) and os.path.isdir(path):
            title, _, version = name.rpartition("-")
            packages.append((title, version, "GPL-3.0-or-later, with x264" if title == "ffmpeg" else "LGPL-3.0-or-later", path))
    for name, _, _, place in packages:
        texts = [os.path.join(at, text) for at, _, texts in os.walk(place) for text in texts] if place.endswith("info/licenses") else \
            [os.path.join(place, text) for text in ("COPYING.GPLv3", "LICENSE.md", "LICENSES/LGPL-3.0-or-later.txt") if os.path.exists(os.path.join(place, text))]
        # the libraries of the compiler come without the text, which is the one of Symbolon
        if not texts and name not in ("libgcc", "libstdcxx"):
            sys.exit(f"{name} has no licence")
        for text in texts:
            os.makedirs(os.path.join(folder, name), exist_ok=True)
            shutil.copyfile(text, os.path.join(folder, name, os.path.basename(text)))
    with open(os.path.join(folder, "COMPONENTS.txt"), "w") as file:
        file.write("What this AppImage contains besides Symbolon. The folders next to this file have the licences.\n\n")
        file.writelines(f"{name} {version.removeprefix('1!')}: {licence}\n" for name, version, licence, _ in packages)
    print(f"{len(packages)} components")


shutil.rmtree(appdir, ignore_errors=True)
add(os.path.join(build, "program/symbolon"), os.path.join(appdir, "usr/bin/symbolon"))

plugins = os.path.join(toolchain, "lib/qt6/plugins")
for name in PLUGINS:
    add(os.path.join(plugins, name), os.path.join(appdir, "usr/plugins", name))
add(os.path.join(build, "own/lib/qt6/plugins/wayland-shell-integration/liblayer-shell.so"), os.path.join(appdir, "usr/plugins/wayland-shell-integration/liblayer-shell.so"))

# the parts of QML that the window uses, without the files that only editors need
scanned = json.loads(subprocess.run([os.path.join(toolchain, "lib/qt6/qmlimportscanner"), "-rootPath", os.path.join(DESKTOP, "qml"),
                                     "-importPath", os.path.join(toolchain, "lib/qt6/qml"), "-importPath", os.path.join(build, "own/lib/qt6/qml")],
                                    check=True, capture_output=True, text=True).stdout)
for part in scanned:
    folder = part.get("path")
    if part["type"] != "module" or not folder:
        continue
    relative = part["relativePath"]
    # no other style than Basic is used
    if relative.startswith("QtQuick/Controls/") and not relative.startswith(("QtQuick/Controls/Basic", "QtQuick/Controls/impl")):
        continue
    for name in sorted(os.listdir(folder)):
        path = os.path.join(folder, name)
        if name.endswith(".so"):
            add(path, os.path.join(appdir, "usr/qml", relative, name))
        elif os.path.isfile(path) and not name.endswith((".qmltypes", ".metainfo", ".qmlc")):
            put(path, os.path.join(appdir, "usr/qml", relative, name))
            os.chmod(os.path.join(appdir, "usr/qml", relative, name), 0o644)

for folder, names in SPARE.items():
    for name in names:
        real = os.path.basename(os.path.realpath(find(name)))
        add(find(name), os.path.join(LIB, "spare", folder, real))
        if real != name:
            os.symlink(real, os.path.join(LIB, "spare", folder, name))

spare = {name for names in SPARE.values() for name in names}
done = set()
while waiting:
    path = waiting.pop()
    home = os.path.dirname(path) if "/spare/" in path else LIB
    for name in needed(path):
        if OF_SYSTEM.match(name) or name in spare or (home, name) in done:
            continue
        done.add((home, name))
        # what only a spare one needs stays with it
        if home != LIB and (LIB, name) in done:
            continue
        add(find(name), os.path.join(home, name))

strip = os.path.join(toolchain, "bin/x86_64-conda-linux-gnu-strip")
for path in files:
    adapt(path)
    subprocess.run([strip, "--strip-unneeded", path], check=True)
    if "ayer" in os.path.basename(path):  # LayerShellQt asks for these and uses nothing of them, and not every system has the first
        subprocess.run([os.path.join(toolchain, "bin/patchelf"), "--remove-needed", "libOpenGL.so.0", "--remove-needed", "libGLX.so.0", path], check=True)
    here = os.path.dirname(path)
    way ="$ORIGIN" + ("" if here == LIB else "/" + os.path.relpath(LIB, here))
    subprocess.run([os.path.join(toolchain, "bin/patchelf"), "--set-rpath", way if "/spare/" not in path else "$ORIGIN:" + way, path], check=True)

with open(os.path.join(appdir, "usr/bin/qt.conf"), "w") as file:
    file.write("[Paths]\nPrefix = ..\nPlugins = plugins\nQmlImports = qml\n")

left = [path for path in files if build.encode() in open(path, "rb").read()]
if left:
    sys.exit(f"paths of the toolchain are left in {left}")
write_licences()
print(f"{len(files)} files, {sum(os.path.getsize(path) for path in files) / 1e6:.0f} MB")
