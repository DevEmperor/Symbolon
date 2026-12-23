# Both parts are plugins that KDE finds in its own folders.
TEMPLATE = lib
CONFIG += plugin c++20 release no_plugin_name_prefix
CONFIG -= debug_and_release
QT += core dbus network
DEFINES += QT_NO_KEYWORDS
QMAKE_CXXFLAGS += -Wall -Wextra -fvisibility=hidden
KF = /usr/include/KF6
for (part, $$list(KIO KIOCore KIOGui KIOWidgets KCoreAddons KService KConfig KConfigCore KBookmarks KJobWidgets KWidgetsAddons)): INCLUDEPATH += $$KF/$$part
