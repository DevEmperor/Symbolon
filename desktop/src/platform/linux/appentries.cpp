#include "appentries.h"

#include "dolphin.h"
#include "installation.h"

#include <QDir>
#include <QFile>
#include <QRegularExpression>
#include <QSaveFile>
#include <QStandardPaths>

namespace symbolon {

namespace {
const auto kPrefix = QStringLiteral("net.devemperor.Symbolon.app.");

QString data() { return QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation); }

// One line of an entry. A backslash begins a special character there.
QString line(QString text) { return text.simplified().replace(u'\\', QStringLiteral("\\\\")); }
}  // namespace

// tests leave the menu of this PC alone
QString AppEntries::folder() const { return m_services.dryRun ? m_services.settings->folder() + QStringLiteral("/menu") : data() + QStringLiteral("/applications"); }
QString AppEntries::pictures() const { return m_services.dryRun ? folder() : data() + QStringLiteral("/symbolon/menu"); }

// The id comes from the phone, and here it becomes the name of a file.
QString AppEntries::nameOf(const Phone *phone, const QString &app)
{
    static const QRegularExpression strange(QStringLiteral("[^A-Za-z0-9._]"));
    return kPrefix + Dolphin::host(phone) + u'.' + QString(app).replace(strange, QStringLiteral("_"));
}

bool AppEntries::has(const Phone *phone, const QString &app) const { return QFile::exists(folder() + u'/' + nameOf(phone, app) + QStringLiteral(".desktop")); }

QString AppEntries::put(const Phone *phone, const QString &app, const QString &name, const QString &icon) const
{
    // "package/.Activity", for another profile with "#" and its number
    static const QRegularExpression id(QStringLiteral("\\A[A-Za-z][A-Za-z0-9._/$#]*\\z"));
    if (!id.match(app).hasMatch())
        return Phone::tr("This app has no place in the menu");
    QDir().mkpath(folder());
    QDir().mkpath(pictures());
    const QString picture = pictures() + u'/' + nameOf(phone, app) + QStringLiteral(".png");
    QFile image(picture);
    const QByteArray drawn = QByteArray::fromBase64(icon.section(u',', 1).toLatin1());
    const bool painted = !drawn.isEmpty() && image.open(QIODevice::WriteOnly) && image.write(drawn) == drawn.size();
    QSaveFile file(folder() + u'/' + nameOf(phone, app) + QStringLiteral(".desktop"));
    const QString text = QStringLiteral("[Desktop Entry]\nType=Application\nName=%1\nComment=%2\nExec=%3 --phone %4 app %5\nIcon=%6\nTerminal=false\nCategories=Utility;\nKeywords=phone;android;symbolon;\n")
                             .arg(line(name), line(Phone::tr("App on %1").arg(phone->name())), Installation::quoted(Installation::program()), Dolphin::host(phone), Installation::quoted(app),
                                  painted ? line(picture) : QStringLiteral("net.devemperor.Symbolon"));
    if (!file.open(QIODevice::WriteOnly) || file.write(text.toUtf8()) < 0 || !file.commit())
        return Phone::tr("The entry could not be written. %1").arg(file.errorString());
    return {};
}

void AppEntries::remove(const Phone *phone, const QString &app) const
{
    QFile::remove(folder() + u'/' + nameOf(phone, app) + QStringLiteral(".desktop"));
    QFile::remove(pictures() + u'/' + nameOf(phone, app) + QStringLiteral(".png"));
}

void AppEntries::moved() const
{
    const QStringList found = QDir(folder()).entryList({kPrefix + QStringLiteral("*.desktop")}, QDir::Files);
    for (const QString &name : found) {
        QFile old(folder() + u'/' + name);
        if (!old.open(QIODevice::ReadOnly))
            continue;
        QString text = QString::fromUtf8(old.readAll());
        const qsizetype from = text.indexOf(QLatin1String("\nExec=")) + 6, to = text.indexOf(QLatin1String(" --phone "), from);
        if (from < 6 || to < from)
            continue;
        text.replace(from, to - from, Installation::quoted(Installation::program()));
        if (QSaveFile file(old.fileName()); file.open(QIODevice::WriteOnly) && file.write(text.toUtf8()) > 0)
            file.commit();
    }
}

void AppEntries::clear(const Phone *phone) const
{
    const QString mine = phone ? nameOf(phone, QString()) : kPrefix;
    for (const auto &[where, ending] : {std::pair{folder(), QStringLiteral(".desktop")}, std::pair{pictures(), QStringLiteral(".png")}}) {
        const QStringList found = QDir(where).entryList({mine + u'*' + ending}, QDir::Files);
        for (const QString &name : found)
            QFile::remove(where + u'/' + name);
    }
}

}  // namespace symbolon
