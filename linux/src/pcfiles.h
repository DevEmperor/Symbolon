// Lets a phone look through the home folder of this PC.
#pragma once

#include "channel.h"

#include <QString>

namespace symbolon {

// The real path if it lies in the home folder, otherwise nothing. Links that lead out of it do not count.
QString insideHome(const QString &path);

// Thread of the connection: answers one question after the other until the phone has had enough.
void servePcFiles(SecureSocket &socket, bool allowed);

}  // namespace symbolon
