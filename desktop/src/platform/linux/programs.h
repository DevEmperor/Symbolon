// The programs that are installed on this PC, from their .desktop files.
#pragma once

#include <QVariantList>

namespace symbolon {

// Maps with id ("org.kde.dolphin.desktop") and name, sorted by name. What is hidden in the menus is not in it.
QVariantList installedPrograms();
// What such a program is started with, or nothing if it is not there any more.
QStringList programCommand(const QString &id);

}  // namespace symbolon
