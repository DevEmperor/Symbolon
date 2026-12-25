#include "systemparts.h"

#include "installation.h"

#include <QCoreApplication>
#include <QFile>
#include <QProcess>
#include <QStandardPaths>

#include <unistd.h>

namespace symbolon {

namespace {
const QString kPackaged = QStringLiteral("/usr/lib/symbolon/symbolon-camera");
const QString kOwn = QStringLiteral("/usr/local/lib/symbolon/symbolon-camera");
const QString kUnit = QStringLiteral("/etc/systemd/system/symbolon-camera.service");
const QString kRule = QStringLiteral("/etc/udev/rules.d/60-symbolon.rules");
const QString kModule = QStringLiteral("/etc/modules-load.d/symbolon.conf");

// The helper that travels with the AppImage. An administrator cannot read it there, so it has to be handed over.
QString carried() { return Installation::part(QStringLiteral("lib/symbolon/symbolon-camera")); }

QByteArray contents(const QString &path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

SystemParts::Call shell(const QString &script, const QStringList &values, const QByteArray &input = {})
{
    return {QStringList{QStringLiteral("/bin/sh"), QStringLiteral("-c"), script, QStringLiteral("symbolon")} + values, input};
}
}  // namespace

bool SystemParts::declined(int code, const QString &said)
{
    return code == 126 || (code == 127 && (said.contains(QLatin1String("Not authorized")) || said.contains(QLatin1String("incident has been reported"))));
}

bool SystemParts::canAsk() { return !QStandardPaths::findExecutable(QStringLiteral("pkexec")).isEmpty(); }

bool SystemParts::mouseAllowed() { return ::access("/dev/uinput", W_OK) == 0; }

SystemParts::Call SystemParts::allowMouse()
{
    return shell(QStringLiteral("set -e; umask 022; PATH=/usr/sbin:/usr/bin:/sbin:/bin; mkdir -p /etc/udev/rules.d /etc/modules-load.d; "
                                "printf '%s' \"$1\" >\"$2\"; echo uinput >\"$3\"; modprobe uinput || true; "
                                "udevadm control --reload; udevadm trigger --action=change --sysname-match=uinput; udevadm settle --timeout=5 || true"),
                 {QString::fromUtf8(contents(QStringLiteral(":/data/60-symbolon.rules"))), kRule, kModule});
}

QString SystemParts::cameraHelper()
{
    for (const QString &path : {kPackaged, kOwn}) {
        if (QFile::exists(path))
            return path;
    }
    return {};
}

bool SystemParts::cameraPossible() { return canAsk() && (!cameraHelper().isEmpty() || !carried().isEmpty()); }

SystemParts::Call SystemParts::camera(bool on)
{
    const QString word = on ? QStringLiteral("on") : QStringLiteral("off");
    if (const QString helper = cameraHelper(); !helper.isEmpty())
        return {{helper, word}, {}};
    QByteArray unit = contents(QStringLiteral(":/camera/symbolon-camera.service"));
    unit.replace(kPackaged.toUtf8(), kOwn.toUtf8());
    return shell(QStringLiteral("set -e; umask 022; PATH=/usr/sbin:/usr/bin:/sbin:/bin; mkdir -p \"${1%/*}\"; cat >\"$1.new\"; chmod 755 \"$1.new\"; mv -f \"$1.new\" \"$1\"; "
                                "if [ -d /run/systemd/system ]; then printf '%s' \"$3\" >\"$2\"; systemctl daemon-reload; fi; exec \"$1\" \"$4\""),
                 {kOwn, kUnit, QString::fromUtf8(unit), word}, contents(carried()));
}

bool SystemParts::anythingLeft()
{
    // the rule of a package lies in /usr/lib
    return QFile::exists(kOwn) || QFile::exists(kRule);
}

SystemParts::Call SystemParts::remove()
{
    return shell(QStringLiteral("PATH=/usr/sbin:/usr/bin:/sbin:/bin; if [ -x \"$1\" ]; then \"$1\" off; fi; rm -f \"$1\" \"$2\" \"$3\" \"$4\"; rmdir \"${1%/*}\" 2>/dev/null; "
                                "if [ -d /run/systemd/system ]; then systemctl daemon-reload; fi; udevadm control --reload; true"),
                 {kOwn, kUnit, kRule, kModule});
}

void SystemParts::run(const Call &call, const std::function<void(bool, const QString &)> &then)
{
    auto *process = new QProcess(qApp);
    QObject::connect(process, &QProcess::finished, process, [process, then](int code, QProcess::ExitStatus status) {
        process->deleteLater();
        const QString said = QString::fromUtf8(process->readAllStandardError()).trimmed().section(u'\n', -1).left(300);
        const bool done = status == QProcess::NormalExit && code == 0;
        then(done, done || (status == QProcess::NormalExit && declined(code, said)) ? QString() : said.isEmpty() ? QCoreApplication::translate("SystemParts", "The system did not allow it") : said);
    });
    QObject::connect(process, &QProcess::errorOccurred, process, [process, then](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart)
            return;
        process->deleteLater();
        then(false, process->errorString());
    });
    process->start(QStringLiteral("pkexec"), call.arguments);
    process->write(call.input);
    process->closeWriteChannel();
}

}  // namespace symbolon
