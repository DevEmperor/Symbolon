#include "installation.h"

#include "phones.h"
#include "systemparts.h"

#include <QCoreApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QProcess>
#include <QSaveFile>
#include <QStandardPaths>
#include <QThread>

#include <csignal>
#include <cstdio>
#include <unistd.h>

namespace symbolon {

namespace {
QString image;   // the file, if it is one
QString inside;  // what is in it

QString data() { return QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation); }

struct Entry {
    QString source;
    QString target;
    bool runs = false;  // KDE only trusts entries in the home folder that may be executed
};

QList<Entry> entries()
{
    const QString manager = QStringLiteral(":/data/filemanagers/");
    return {{QStringLiteral(":/data/net.devemperor.Symbolon.desktop"), data() + QStringLiteral("/applications/net.devemperor.Symbolon.desktop")},
            {QStringLiteral(":/data/net.devemperor.Symbolon.open.desktop"), data() + QStringLiteral("/applications/net.devemperor.Symbolon.open.desktop")},
            {manager + QStringLiteral("kio-symbolon.desktop"), data() + QStringLiteral("/kio/servicemenus/symbolon.desktop"), true},
            {manager + QStringLiteral("thunar-symbolon.desktop"), data() + QStringLiteral("/Thunar/sendto/symbolon.desktop")},
            {manager + QStringLiteral("symbolon.nemo_action"), data() + QStringLiteral("/nemo/actions/symbolon.nemo_action")},
            {manager + QStringLiteral("nautilus-symbolon.py"), data() + QStringLiteral("/nautilus-python/extensions/symbolon.py")}};
}

// The program in the command of a menu entry. Quotes are only for paths that need them, not every file manager knows them.
QString quoted(const QString &path)
{
    static const QString special = QStringLiteral(" \t\"'\\><~|&;$*?#()`");
    if (std::ranges::none_of(path, [](QChar c) { return special.contains(c); }))
        return path;
    QString text = path;
    for (const char c : {'\\', '"', '`', '$'})
        text.replace(QLatin1Char(c), QStringLiteral("\\") + QLatin1Char(c));
    // and a backslash is one of the special characters of these files as well
    return u'"' + text.replace(u'\\', QStringLiteral("\\\\")) + u'"';
}

bool isImage(const QString &path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) && file.read(11).sliced(8) == "AI\x02";
}

QString failure(const QFileDevice &file) { return QCoreApplication::translate("Installation", "%1 cannot be written: %2").arg(QDir::toNativeSeparators(file.fileName()), file.errorString()); }
}  // namespace

void Installation::begin()
{
    const QString file = qEnvironmentVariable("APPIMAGE");
    const QString folder = qEnvironmentVariable("APPDIR");
    // a terminal may be an AppImage itself, and whatever is started in it inherits these two
    if (!file.isEmpty() && !folder.isEmpty() && QFile::symLinkTarget(QStringLiteral("/proc/self/exe")).startsWith(QFileInfo(folder).canonicalFilePath() + u'/')) {
        image = QFileInfo(file).absoluteFilePath();
        inside = folder;
        for (const char *name : {"APPIMAGE", "APPDIR", "ARGV0", "OWD"})
            qunsetenv(name);
        // see packaging/appimage/launcher.c
        if (qEnvironmentVariableIsSet("SYMBOLON_LIBRARY_PATH"))
            qputenv("LD_LIBRARY_PATH", qgetenv("SYMBOLON_LIBRARY_PATH"));
        else
            qunsetenv("LD_LIBRARY_PATH");
        qunsetenv("SYMBOLON_LIBRARY_PATH");
    }
}

QString Installation::program() { return image.isEmpty() ? QCoreApplication::applicationFilePath() : image; }
bool Installation::portable() { return !image.isEmpty(); }

QString Installation::part(const QString &path)
{
    const QString file = inside + QStringLiteral("/usr/") + path;
    return !inside.isEmpty() && QFile::exists(file) ? file : QString();
}

Installation::Installation(const Services &services, QObject *parent) : QObject(parent), m_services(services) {}

QString Installation::place() const { return QDir::homePath() + QStringLiteral("/.local/bin/symbolon"); }
QString Installation::folder() const { return QStringLiteral("~/.local/bin"); }

bool Installation::settled() const { return portable() && image == place() && QFile::exists(entries().constFirst().target); }

bool Installation::write(QString *problem) const
{
    const QString program = quoted(place());
    for (const Entry &entry : entries()) {
        QFile source(entry.source);
        if (!source.open(QIODevice::ReadOnly))
            continue;
        QByteArray text = source.readAll();
        text.replace("Exec=symbolon", "Exec=" + program.toUtf8());
        text.replace("[\"symbolon\", ", "[\"" + place().replace(u'\\', QStringLiteral("\\\\")).replace(u'"', QStringLiteral("\\\"")).toUtf8() + "\", ");
        QDir().mkpath(QFileInfo(entry.target).path());
        QSaveFile target(entry.target);
        if (!target.open(QIODevice::WriteOnly) || target.write(text) != text.size() || !target.commit()) {
            if (problem)
                *problem = failure(target);
            return false;
        }
        if (entry.runs)
            QFile::setPermissions(entry.target, QFile::permissions(entry.target) | QFileDevice::ExeUser);
    }
    // so that links to phone numbers find the way here. Without this program, the desktop does it a little later
    if (!m_services.dryRun)
        QProcess::startDetached(QStringLiteral("/bin/sh"), {QStringLiteral("-c"), QStringLiteral("command -v update-desktop-database >/dev/null && exec update-desktop-database -q \"$1\""), QStringLiteral("sh"), data() + QStringLiteral("/applications")});
    return true;
}

bool Installation::settle()
{
    m_problem.clear();
    if (!portable())
        return false;
    const QString target = place();
    if (image != target) {
        // an older Symbolon may go, but nothing else that has this name
        if (QFileInfo::exists(target) && !isImage(target)) {
            m_problem = tr("There is another program at %1").arg(folder() + QStringLiteral("/symbolon"));
        } else if (QDir().mkpath(QFileInfo(target).path()); ::rename(QFile::encodeName(image).constData(), QFile::encodeName(target).constData()) != 0) {
            // it lies on another disk
            QFile::remove(target + QStringLiteral(".new"));
            QFile copy(image);
            if (!copy.copy(target + QStringLiteral(".new")) || ::rename(QFile::encodeName(target + QStringLiteral(".new")).constData(), QFile::encodeName(target).constData()) != 0)
                m_problem = tr("%1 cannot be written: %2").arg(target, copy.errorString());
            else
                QFile::remove(image);
        }
        if (!m_problem.isEmpty()) {
            emit changed();
            return false;
        }
        QFile::setPermissions(target, QFile::permissions(target) | QFileDevice::ExeUser);
        image = target;
        emit moved();
    }
    const bool good = write(&m_problem);
    emit changed();
    return good;
}

void Installation::refresh()
{
    if (settled())
        write(nullptr);
}

void Installation::leave(const std::function<void()> &done)
{
    const auto rest = [this, done] {
        for (const Entry &entry : entries())
            QFile::remove(entry.target);
        if (portable() && image == place())
            QFile::remove(image);
        emit changed();
        done();
    };
    if (m_services.dryRun || !SystemParts::anythingLeft() || !SystemParts::canAsk())
        return rest();
    SystemParts::run(SystemParts::remove(), [this, rest](bool gone, const QString &problem) {
        m_problem = problem;
        if (gone)
            rest();
        else
            emit changed();
    });
}

QString Installation::replace(const QString &file, const QString &version)
{
    QFile::setPermissions(file, QFile::permissions(image) | QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
    QProcess trial;
    trial.start(file, {QStringLiteral("--version")});
    if (!trial.waitForFinished(30'000) || trial.exitStatus() != QProcess::NormalExit || trial.exitCode() != 0 || !QString::fromUtf8(trial.readAllStandardOutput()).contains(version))
        return tr("The new version does not start on this system. %1").arg(QString::fromUtf8(trial.readAllStandardError()).trimmed().section(u'\n', -1).left(300)).trimmed();
    if (::rename(QFile::encodeName(file).constData(), QFile::encodeName(image).constData()) != 0)
        return tr("%1 cannot be replaced: %2").arg(image, qt_error_string(errno));
    return {};
}

bool Installation::startAfterwards(const QStringList &arguments)
{
    return QProcess::startDetached(program(), arguments + QStringList{QStringLiteral("--after"), QString::number(QCoreApplication::applicationPid())}, QDir::homePath());
}

void Installation::waitFor(qint64 process)
{
    QElapsedTimer time;
    time.start();
    while (process > 1 && ::kill(static_cast<pid_t>(process), 0) == 0 && time.elapsed() < 20'000)
        QThread::msleep(100);
}

}  // namespace symbolon
