# Build: ./build.sh (or: mkdir build && cd build && qmake6 .. && make)
TEMPLATE = app
TARGET = symbolon
VERSION = $$cat($$PWD/../VERSION)
DEFINES += SYMBOLON_VERSION=\\\"$$VERSION\\\"

QT += core gui widgets network dbus qml quick quickcontrols2 svg
CONFIG += c++20 release link_pkgconfig
CONFIG -= debug_and_release
PKGCONFIG += xkbcommon wayland-client libcrypto libpulse libpulse-simple dbus-1
QMAKE_CXXFLAGS += -Wall -Wextra -Wno-missing-field-initializers

OBJECTS_DIR = obj
MOC_DIR = moc
RCC_DIR = rcc

HEADERS += $$files(src/*.h)
SOURCES += $$files(src/*.cpp)
RESOURCES += resources.qrc
OTHER_FILES += $$files(qml/*.qml)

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
INCLUDEPATH += $$OUT_PWD
