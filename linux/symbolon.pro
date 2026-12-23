# Build: ./build.sh (or: mkdir build && cd build && qmake6 .. && make)
TEMPLATE = app
TARGET = symbolon
VERSION = $$cat($$PWD/../VERSION)
DEFINES += SYMBOLON_VERSION=\\\"$$VERSION\\\"

QT += core gui widgets network dbus qml quick quickcontrols2 svg
CONFIG += c++20 release link_pkgconfig lrelease embed_translations
CONFIG -= debug_and_release
PKGCONFIG += xkbcommon wayland-client libcrypto
INCLUDEPATH += /usr/include/KF6/KGuiAddons
LIBS += -lKF6GuiAddons
QMAKE_CXXFLAGS += -Wall -Wextra

OBJECTS_DIR = obj
MOC_DIR = moc
RCC_DIR = rcc

HEADERS += src/wire.h src/crypto.h src/playback.h src/output.h src/keymap.h src/store.h src/engine.h src/desktop.h src/app.h
SOURCES += src/crypto.cpp src/output.cpp src/keymap.cpp src/store.cpp src/engine.cpp src/desktop.cpp src/app.cpp src/main.cpp
RESOURCES += resources.qrc
TRANSLATIONS += i18n/symbolon_de.ts
