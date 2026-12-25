// The programs that are installed on this PC, from their .desktop files.
#pragma once

#include <QUrl>
#include <QVariantList>

namespace symbolon {

// Maps with id ("org.kde.dolphin.desktop") and name, sorted by name. What is hidden in the menus is not in it.
QVariantList installedPrograms();
// What such a program is started with, or nothing if it is not there any more. With an address, it opens that, and nothing comes back
// from a program that only takes files.
QStringList programCommand(const QString &id, const QUrl &address = {});

}  // namespace symbolon
