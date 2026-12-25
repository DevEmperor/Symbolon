#include "programs.h"

#include <QCollator>
#include <QDirIterator>
#include <QHash>
#include <QLocale>
#include <QProcess>
#include <QStandardPaths>

namespace symbolon {

namespace {
QHash<QString, QString> readEntry(const QString &path)
{
    QHash<QString, QString> entry;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return entry;
    bool inside = false;
    for (const QByteArray &raw : file.read(512 * 1024).split('\n')) {
        const QByteArray line = raw.trimmed();
        if (line.startsWith('[')) {
            if (inside)
                break;
            inside = line == "[Desktop Entry]";
        } else if (const qsizetype at = line.indexOf('='); inside && at > 0 && !line.startsWith('#')) {
            entry[QString::fromUtf8(line.first(at).trimmed())] = QString::fromUtf8(line.sliced(at + 1).trimmed());
        }
    }
    return entry;
}

QString named(const QHash<QString, QString> &entry)
{
    const QString locale = QLocale().name();  // de_DE
    for (const QString &key : {QStringLiteral("Name[%1]").arg(locale), QStringLiteral("Name[%1]").arg(locale.section(QLatin1Char('_'), 0, 0)), QStringLiteral("Name")}) {
        if (const QString name = entry.value(key); !name.isEmpty())
            return name;
    }
    return {};
}

bool isTrue(const QString &value)
{
    return value.compare(QLatin1String("true"), Qt::CaseInsensitive) == 0;
}

bool shown(const QHash<QString, QString> &entry)
{
    if (entry.value(QStringLiteral("Type")) != QLatin1String("Application") || entry.value(QStringLiteral("Exec")).isEmpty() || isTrue(entry.value(QStringLiteral("NoDisplay")))
        || isTrue(entry.value(QStringLiteral("Hidden"))) || isTrue(entry.value(QStringLiteral("Terminal"))))
        return false;
    const QStringList desktops = qEnvironmentVariable("XDG_CURRENT_DESKTOP").split(QLatin1Char(':'), Qt::SkipEmptyParts);
    const auto here = [&desktops](const QString &list) {
        return std::ranges::any_of(list.split(QLatin1Char(';'), Qt::SkipEmptyParts), [&](const QString &name) { return desktops.contains(name, Qt::CaseInsensitive); });
    };
    const QString only = entry.value(QStringLiteral("OnlyShowIn"));
    return (only.isEmpty() || here(only)) && !here(entry.value(QStringLiteral("NotShowIn")));
}

// The id is the path below "applications", with "-" instead of "/". The first folder counts.
void each(const std::function<bool(const QString &id, const QString &path)> &visit)
{
    for (const QString &folder : QStandardPaths::standardLocations(QStandardPaths::ApplicationsLocation)) {
        QDirIterator files(folder, {QStringLiteral("*.desktop")}, QDir::Files, QDirIterator::Subdirectories);
        while (files.hasNext()) {
            const QString path = files.next();
            if (!visit(path.mid(folder.size() + 1).replace(QLatin1Char('/'), QLatin1Char('-')), path))
                return;
        }
    }
}
}  // namespace

QVariantList installedPrograms()
{
    QHash<QString, QString> names;
    each([&names](const QString &id, const QString &path) {
        if (!names.contains(id)) {
            const auto entry = readEntry(path);
            names[id] = shown(entry) ? named(entry) : QString();
        }
        return true;
    });
    QList<std::pair<QString, QString>> sorted;
    for (auto it = names.cbegin(); it != names.cend(); ++it) {
        if (!it.value().isEmpty())
            sorted.append({it.value(), it.key()});
    }
    QCollator order;
    order.setCaseSensitivity(Qt::CaseInsensitive);
    std::ranges::sort(sorted, [&order](const auto &a, const auto &b) { const int c = order.compare(a.first, b.first); return c ? c < 0 : a.second < b.second; });
    QVariantList list;
    for (const auto &[name, id] : std::as_const(sorted))
        list.append(QVariantMap{{QStringLiteral("id"), id}, {QStringLiteral("name"), name}});
    return list;
}

QStringList programCommand(const QString &id, const QUrl &address)
{
    QString found;
    each([&](const QString &there, const QString &path) {
        if (there == id)
            found = path;
        return found.isEmpty();
    });
    if (found.isEmpty())
        return {};
    QStringList words;
    bool given = address.isEmpty();
    for (QString word : QProcess::splitCommand(readEntry(found).value(QStringLiteral("Exec")))) {
        // places for files, addresses and icons
        if (word.size() == 2 && word[0] == QLatin1Char('%') && word[1] != QLatin1Char('%')) {
            if (!given && word[1].toLower() == QLatin1Char('u')) {
                words.append(address.toString(QUrl::FullyEncoded));
                given = true;
            }
            continue;
        }
        words.append(word.replace(QLatin1String("%%"), QLatin1String("%")));
    }
    return given ? words : QStringList();
}

}  // namespace symbolon
