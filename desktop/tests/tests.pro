TEMPLATE = app
TARGET = tests
QT = core testlib
CONFIG += c++20 release link_pkgconfig console
PKGCONFIG += xkbcommon libcrypto
QMAKE_CXXFLAGS += -Wall -Wextra
INCLUDEPATH += ../src ../src/platform/linux
HEADERS += ../src/wire.h ../src/crypto.h ../src/playback.h ../src/platform/linux/keymap.h ../src/seam.h ../src/syncedlist.h ../src/texts.h
SOURCES += main.cpp ../src/crypto.cpp ../src/platform/linux/keymap.cpp ../src/seam.cpp ../src/syncedlist.cpp ../src/texts.cpp
DEFINES += SEAM_CASES=\\\"$$PWD/../../design/seam-cases.json\\\"
