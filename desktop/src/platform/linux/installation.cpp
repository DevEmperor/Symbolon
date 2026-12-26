#include "installation.h"

#include "phones.h"
#include "systemparts.h"

#include <QCoreApplication>
#include <QDBusArgument>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusMetaType>
#include <QDBusPendingCall>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QProcess>
#include <QSaveFile>
#include <QStandardPaths>
#include <QThread>
#include <QVersionNumber>

#include <csignal>
#include <cstdio>
#include <fcntl.h>
#include <unistd.h>
#include <vector>

namespace symbolon {

namespace {
QString image;   // the file, if it is one
QString inside;  // what is in it
std::optional<QString> older;  // the version that is installed, if this one is newer. Empty if it does not start

QString place() { return QDir::homePath() + QStringLiteral("/.local/bin/symbolon"); }

// The home folder may be a link, and the start of an AppImage follows it.
bool inPlace()
{
    const QString there = QFileInfo(place()).canonicalFilePath();
    return !image.isEmpty() && (image == place() || (!there.isEmpty() && QFileInfo(image).canonicalFilePath() == there));
}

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

bool isImage(const QString &path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) && file.read(11).mid(8) == "AI\x02";
}

QByteArray content(const QString &path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

// The process that gives this one its files: it runs the same AppImage and is where this one is, so whatever ends one ends both.
uint holder()
{
    const QByteArray here = content(QStringLiteral("/proc/self/cgroup"));
    for (const QString &number : QDir(QStringLiteral("/proc")).entryList(QDir::Dirs)) {
        const uint process = number.toUInt();
        const QString folder = QStringLiteral("/proc/") + number;
        if (process == 0 || QFile::symLinkTarget(folder + QStringLiteral("/exe")) != image || content(folder + QStringLiteral("/cgroup")) != here)
            continue;
        const QFileInfoList open = QDir(folder + QStringLiteral("/fd")).entryInfoList(QDir::Files | QDir::System);
        if (std::ranges::any_of(open, [](const QFileInfo &file) { return file.symLinkTarget() == QLatin1String("/dev/fuse"); }))
            return process;
    }
    return 0;
}

// What systemd takes for a new unit
struct Property {
    QString name;
    QDBusVariant value;
};
struct Extra {
    QString name;
    QList<Property> properties;
};

QDBusArgument &operator<<(QDBusArgument &out, const Property &one)
{
    out.beginStructure();
    out << one.name << one.value;
    out.endStructure();
    return out;
}

const QDBusArgument &operator>>(const QDBusArgument &in, Property &one)
{
    in.beginStructure();
    in >> one.name >> one.value;
    in.endStructure();
    return in;
}

QDBusArgument &operator<<(QDBusArgument &out, const Extra &one)
{
    out.beginStructure();
    out << one.name << one.properties;
    out.endStructure();
    return out;
}

const QDBusArgument &operator>>(const QDBusArgument &in, Extra &one)
{
    in.beginStructure();
    in >> one.name >> one.properties;
    in.endStructure();
    return in;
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
        // One of the open files tells the AppImage that it is still needed. Whatever is started from here would keep it open as well
        for (const QString &number : QDir(QStringLiteral("/proc/self/fd")).entryList(QDir::Files | QDir::System))
            if (const int fd = number.toInt(); fd > STDERR_FILENO)
                ::fcntl(fd, F_SETFD, FD_CLOEXEC);
    }
}

void Installation::handOver(const QStringList &arguments)
{
    if (!portable() || inPlace() || !isImage(place()) || !QFile::exists(entries().constFirst().target))
        return;
    QProcess other;
    other.start(place(), {QStringLiteral("--version")});
    const bool runs = other.waitForFinished(15'000) && other.exitStatus() == QProcess::NormalExit && other.exitCode() == 0;
    const QString version = runs ? QString::fromUtf8(other.readAllStandardOutput()).trimmed().section(u' ', -1) : QString();
    if (QVersionNumber::fromString(version) >= QVersionNumber::fromString(QCoreApplication::applicationVersion())) {
        std::vector<QByteArray> words{QFile::encodeName(place())};
        for (const QString &argument : arguments)
            words.push_back(argument.toLocal8Bit());
        std::vector<char *> list;
        for (QByteArray &word : words)
            list.push_back(word.data());
        list.push_back(nullptr);
        ::execv(list.front(), list.data());
    }
    older = version;
}

QString Installation::program() { return image.isEmpty() ? QCoreApplication::applicationFilePath() : image; }
bool Installation::portable() { return !image.isEmpty(); }

// Quotes are only for paths that need them, not every file manager knows them.
QString Installation::quoted(const QString &path)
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

QString Installation::part(const QString &path)
{
    const QString file = inside + QStringLiteral("/usr/") + path;
    return !inside.isEmpty() && QFile::exists(file) ? file : QString();
}

void Installation::outlast()
{
    const uint process = portable() ? holder() : 0;
    if (process == 0)
        return;
    qDBusRegisterMetaType<QList<uint>>();
    qDBusRegisterMetaType<Property>();
    qDBusRegisterMetaType<QList<Property>>();
    qDBusRegisterMetaType<Extra>();
    qDBusRegisterMetaType<QList<Extra>>();
    // It ends by itself as soon as nobody needs the files any more. So systemd only wakes it, which does nothing, and waits a little.
    const auto property = [](const char *name, const QVariant &value) { return Property{QString::fromLatin1(name), QDBusVariant(value)}; };
    const QList<Property> properties{property("Description", QStringLiteral("Files of Symbolon")), property("PIDs", QVariant::fromValue(QList<uint>{process})),
                                     property("KillSignal", int(SIGCONT)), property("TimeoutStopUSec", QVariant::fromValue<qulonglong>(5'000'000)),
                                     property("CollectMode", QStringLiteral("inactive-or-failed"))};
    QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.systemd1"), QStringLiteral("/org/freedesktop/systemd1"),
                                                       QStringLiteral("org.freedesktop.systemd1.Manager"), QStringLiteral("StartTransientUnit"));
    call << QStringLiteral("symbolon-files-%1.scope").arg(process) << QStringLiteral("fail") << QVariant::fromValue(properties) << QVariant::fromValue(QList<Extra>());
    call.setAutoStartService(false);
    QDBusConnection::sessionBus().asyncCall(call);
}

Installation::Installation(const Services &services, QObject *parent) : QObject(parent), m_services(services) {}

QString Installation::folder() const { return QStringLiteral("~/.local/bin"); }
QString Installation::file() const { return image.startsWith(QDir::homePath() + u'/') ? u'~' + image.sliced(QDir::homePath().size()) : image; }

bool Installation::settled() const { return inPlace() && QFile::exists(entries().constFirst().target); }
bool Installation::outdated() const { return older.has_value(); }
QString Installation::installed() const { return older.value_or(QString()); }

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

bool Installation::settle(bool keep)
{
    m_problem.clear();
    if (!portable())
        return false;
    if (!inPlace()) {
        const QString target = place(), fresh = target + QStringLiteral(".new");
        // an older Symbolon may go, but nothing else that has this name
        if (QFileInfo::exists(target) && !isImage(target)) {
            m_problem = tr("There is another program at %1").arg(folder() + QStringLiteral("/symbolon"));
        } else {
            QDir().mkpath(QFileInfo(target).path());
            QFile::remove(fresh);
            QFile source(image);
            if (!source.copy(fresh))
                m_problem = tr("%1 cannot be written: %2").arg(target, source.errorString());
            else if (QFile::setPermissions(fresh, QFile::permissions(fresh) | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
                     ::rename(QFile::encodeName(fresh).constData(), QFile::encodeName(target).constData()) != 0)
                m_problem = tr("%1 cannot be written: %2").arg(target, qt_error_string(errno));
        }
        if (!m_problem.isEmpty()) {
            QFile::remove(fresh);
            emit changed();
            return false;
        }
        const QString before = std::exchange(image, target);
        older.reset();
        emit moved();
        if (!keep && !QFile::remove(before))
            m_problem = tr("%1 could not be deleted").arg(before);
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
        if (inPlace())
            QFile::remove(place());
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

QStringList Installation::argumentsAgain(bool background)
{
    QStringList arguments = QCoreApplication::arguments().mid(1);
    if (const qsizetype at = arguments.indexOf(QStringLiteral("--after")); at >= 0)
        arguments.remove(at, std::min<qsizetype>(2, arguments.size() - at));
    arguments.removeAll(QStringLiteral("--again"));
    arguments.removeAll(QStringLiteral("--background"));
    // it was started for an app of the phone, which is open by now
    if (const qsizetype at = arguments.indexOf(QStringLiteral("app")); at >= 0)
        arguments = arguments.first(at);
    if (background)
        arguments += QStringLiteral("--background");
    return arguments + QStringList{QStringLiteral("--after"), QString::number(QCoreApplication::applicationPid())};
}

bool Installation::startAfterwards(bool background)
{
    return QProcess::startDetached(program(), argumentsAgain(background), QDir::homePath());
}

// After a crash, the system may need a moment to write down what this process had in its memory.
void Installation::waitFor(qint64 process)
{
    // One that has ended may stay in the list until somebody asks how, which is the business of whoever started it. But the first of its threads
    // looks like that a little earlier, while the last one still holds the port and the name on the bus.
    const auto runs = [folder = QStringLiteral("/proc/%1/").arg(process)] {
        const QByteArray state = content(folder + QStringLiteral("stat"));
        const bool over = state.mid(state.lastIndexOf(')') + 2, 1) == "Z" && QDir(folder + QStringLiteral("task")).entryList(QDir::Dirs | QDir::NoDotAndDotDot).size() < 2;
        return !state.isEmpty() && !over;
    };
    QElapsedTimer time;
    time.start();
    while (runs() && time.elapsed() < 60'000)
        QThread::msleep(100);
}

}  // namespace symbolon
