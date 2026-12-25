# Build: ./build.sh (or: mkdir build && cd build && qmake6 .. && make)
#
# src/ is the same for every system. What only one system knows lies in src/platform/<system>: devices, media players,
# notifications, the clipboard in the background, and what src/platform/platform.h asks for.
TEMPLATE = app
TARGET = symbolon
VERSION = $$cat($$PWD/../VERSION)
DEFINES += SYMBOLON_VERSION=\\\"$$VERSION\\\"

QT += core gui widgets network qml quick quickcontrols2 svg
CONFIG += c++20 release link_pkgconfig
CONFIG -= debug_and_release
PKGCONFIG += libcrypto libssl libavcodec libavformat libavutil libswscale
QMAKE_CXXFLAGS += -Wall -Wextra -Wno-missing-field-initializers

# a new number is built in without a clean start
number.target = obj/main.o
number.depends = $$PWD/../VERSION
QMAKE_EXTRA_TARGETS += number

OBJECTS_DIR = obj
MOC_DIR = moc
RCC_DIR = rcc

INCLUDEPATH += src src/platform $$OUT_PWD
HEADERS += $$files(src/*.h) $$files(src/platform/*.h)
SOURCES += $$files(src/*.cpp)
OTHER_FILES += $$files(qml/*.qml)

# The window, its icons, and the colours and the font that the phone uses as well
window.prefix = /
window.base = $$PWD
window.files = $$files($$PWD/qml/*) $$files($$PWD/icons/*.svg) $$PWD/data/net.devemperor.Symbolon.svg $$PWD/web/page.html
design.prefix = /
design.base = $$PWD/..
design.files = $$PWD/../design/themes.json $$files($$PWD/../design/fonts/commissioner-*.ttf)
release.prefix = /
release.base = $$PWD
release.files = $$PWD/data/release-key.pem
news.prefix = /
news.base = $$PWD/..
news.files = $$PWD/../CHANGELOG.md
RESOURCES += window design release news

linux {
    QT += dbus
    PKGCONFIG += xkbcommon wayland-client libpulse libpulse-simple dbus-1 libpipewire-0.3
    INCLUDEPATH += src/platform/linux
    HEADERS += $$files(src/platform/linux/*.h)
    SOURCES += $$files(src/platform/linux/*.cpp)

    # what the AppImage writes by itself, because no package does it
    entries.prefix = /
    entries.base = $$PWD
    entries.files = $$files($$PWD/data/*.desktop) $$files($$PWD/data/filemanagers/*) $$PWD/data/60-symbolon.rules $$PWD/camera/symbolon-camera.service
    RESOURCES += entries

    # Wayland: the clipboard in the background, and the light spot above all windows
    PROTOCOLS = $$files(protocols/*.xml)
    scannerHeader.input = PROTOCOLS
    scannerHeader.output = ${QMAKE_FILE_BASE}-client-protocol.h
    scannerHeader.commands = wayland-scanner client-header ${QMAKE_FILE_IN} ${QMAKE_FILE_OUT}
    scannerHeader.variable_out = HEADERS
    scannerHeader.CONFIG = target_predeps no_link
    scannerCode.input = PROTOCOLS
    scannerCode.output = ${QMAKE_FILE_BASE}-protocol.c
    scannerCode.commands = wayland-scanner private-code ${QMAKE_FILE_IN} ${QMAKE_FILE_OUT}
    scannerCode.variable_out = SOURCES
    QMAKE_EXTRA_COMPILERS += scannerHeader scannerCode
}
