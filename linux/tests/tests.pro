TEMPLATE = app
TARGET = tests
QT = core
CONFIG += c++20 release link_pkgconfig console
PKGCONFIG += xkbcommon libcrypto
QMAKE_CXXFLAGS += -Wall -Wextra
HEADERS += ../src/wire.h ../src/crypto.h ../src/playback.h ../src/keymap.h ../src/texts.h
SOURCES += main.cpp ../src/crypto.cpp ../src/keymap.cpp ../src/texts.cpp
