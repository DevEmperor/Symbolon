#include "menuicon.h"

#include <QDBusConnection>
#include <QDBusMessage>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QSaveFile>

namespace symbolon {

bool setMenuIcon(const QByteArray &svg, const QString &data)
{
    const QString theme = data + QStringLiteral("/icons/hicolor");
    const QString place = theme + QStringLiteral("/scalable/apps");
    const QString path = place + QStringLiteral("/net.devemperor.Symbolon.svg");
    QFile old(path);
    if (svg.isEmpty()) {
        if (!old.exists() || !old.remove())
            return false;
    } else {
        if (old.open(QIODevice::ReadOnly) && old.readAll() == svg)
            return false;
        QSaveFile file(path);
        if (!QDir().mkpath(place) || !file.open(QIODevice::WriteOnly) || file.write(svg) != svg.size() || !file.commit())
            return false;
    }
    // GTK only looks at the time of the topmost folder
    QFile folder(theme);
    if (folder.open(QIODevice::ReadOnly))
        folder.setFileTime(QDateTime::currentDateTime(), QFileDevice::FileModificationTime);
    return true;
}

void tellIconsChanged()
{
    QDBusMessage signal = QDBusMessage::createSignal(QStringLiteral("/KIconLoader"), QStringLiteral("org.kde.KIconLoader"), QStringLiteral("iconChanged"));
    signal << 0;
    QDBusConnection::sessionBus().send(signal);
}

}  // namespace symbolon
