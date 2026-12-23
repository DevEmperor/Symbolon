#include "pcfiles.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QFileInfo>
#include <QJsonArray>

namespace symbolon {

QString insideHome(const QString &path)
{
    const QString home = QFileInfo(QDir::homePath()).canonicalFilePath();
    const QString real = QFileInfo(path.isEmpty() ? home : path).canonicalFilePath();
    return real == home || real.startsWith(home + u'/') ? real : QString();
}

void servePcFiles(SecureSocket &socket, bool allowed)
{
    const auto wrong = [&socket](const QString &reason) { return socket.writeMessage({{{QStringLiteral("ok"), false}, {QStringLiteral("error"), reason}}, {}}); };
    if (!allowed) {
        wrong(QCoreApplication::translate("Files", "The PC does not allow this"));
        return;
    }
    if (!socket.writeMessage({{{QStringLiteral("ok"), true}}, {}}))
        return;
    const QString home = insideHome({});
    while (const auto question = socket.readMessage()) {
        const QString path = insideHome(question->text("path"));
        const QDir folder(path);
        if (question->text("op") != QLatin1String("list") || path.isEmpty() || !folder.exists()) {
            if (!wrong(QCoreApplication::translate("Files", "Not found")))
                return;
            continue;
        }
        if (!folder.isReadable()) {
            if (!wrong(QCoreApplication::translate("Files", "This folder cannot be read")))
                return;
            continue;
        }
        QJsonArray entries;
        for (const QFileInfo &info : folder.entryInfoList(QDir::Dirs | QDir::Files | QDir::NoDotAndDotDot)) {
            entries.append(QJsonObject{{QStringLiteral("name"), info.fileName()}, {QStringLiteral("path"), info.filePath()}, {QStringLiteral("folder"), info.isDir()},
                                       {QStringLiteral("size"), info.isDir() ? 0 : info.size()}, {QStringLiteral("time"), info.lastModified().toMSecsSinceEpoch()}});
        }
        if (!socket.writeMessage({{{QStringLiteral("ok"), true}, {QStringLiteral("path"), path}, {QStringLiteral("root"), home}, {QStringLiteral("entries"), entries}}, {}}))
            return;
    }
}

}  // namespace symbolon
