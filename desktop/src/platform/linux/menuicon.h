// The icon of the program in the menu, the task bar and the file manager, painted in the colour of the theme.
#pragma once

#include <QByteArray>
#include <QString>

namespace symbolon {

// Puts the picture in front of the one that was installed, for this user only. Without one, the installed one is seen
// again. False if nothing had to be changed. The folder is the one for the data of all programs.
bool setMenuIcon(const QByteArray &svg, const QString &data);

// Desktops keep the icons they have read. This tells them to look again.
void tellIconsChanged();

}  // namespace symbolon
