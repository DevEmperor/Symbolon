include(../plugin.pri)
TARGET = symbolon
DESTDIR = ../kf6/kio
SOURCES = worker.cpp
OTHER_FILES = symbolon.json
LIBS += -lKF6KIOCore -lKF6CoreAddons
