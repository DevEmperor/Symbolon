// How times and pictures get into the window, and codes out of messages.
#pragma once

#include <QByteArray>
#include <QString>

namespace symbolon {

// "14:05" today, "Yesterday", "3 December" or "3 December 2025".
QString timeText(qint64 milliseconds);

// The picture itself as the source of an Image.
QString dataUrl(const QByteArray &picture);

// The one-time code in a message such as "Your code is 123 456", or an empty string.
QString findCode(const QString &text);

}  // namespace symbolon
