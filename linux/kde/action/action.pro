include(../plugin.pri)
QT += widgets
TARGET = symbolonsend
DESTDIR = ../kf6/kfileitemaction
SOURCES = action.cpp
OTHER_FILES = symbolonsend.json
LIBS += -lKF6KIOWidgets -lKF6KIOCore -lKF6CoreAddons
