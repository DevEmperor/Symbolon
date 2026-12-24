#include "phonehelper.h"

#include <QDir>
#include <QFileInfo>
#include <QProcess>
#include <QRegularExpression>
#include <QStandardPaths>
#include <QTcpSocket>

namespace symbolon {

namespace {
constexpr int kLookAgain = 1500;         // ms
constexpr int kForTheCable = 180'000;
constexpr int kForThePhone = 15'000;
constexpr quint16 kAdbPort = 5037;

// It goes on without the cable. A phone without the app says so.
const QString kStart = QStringLiteral("P=$(pm path net.devemperor.symbolon | head -n 1 | cut -d: -f2); if [ -z \"$P\" ]; then echo missing; else "
                                      "CLASSPATH=\"$P\" setsid app_process /system/bin net.devemperor.symbolon.helper.HelperMain %1 </dev/null >/dev/null 2>&1 & echo begun; fi");
}  // namespace

PhoneHelper::PhoneHelper(Phone *phone) : Feature(phone)
{
    m_again.setSingleShot(true);
    m_again.setInterval(kLookAgain);
    connect(&m_again, &QTimer::timeout, this, &PhoneHelper::look);
    m_patience.setSingleShot(true);
    connect(&m_patience, &QTimer::timeout, this, [this] {
        finish(m_waits == QLatin1String("phone") ? tr("The helper did not start on the phone. Unplug the phone, plug it in again and try once more.")
               : m_waits == QLatin1String("allow") ? tr("Nobody has allowed this PC on the phone")
                                                   : tr("No phone was found on the cable. Some cables only charge, so another one may help."));
    });
    connect(phone, &Phone::changed, this, [this] {
        const QString now = m_phone->connected() ? m_phone->can()[QStringLiteral("helper")].toString() : m_state;
        if (now == m_state)
            return;
        const bool came = now == QLatin1String("yes");
        m_state = now;
        if (came) {
            m_tried = false;
            finish();
        }
        emit changed();
        if (came)
            emit ready();
        // after a restart of the phone, it is enough that the phone is on the cable
        if (now == QLatin1String("gone") && !m_tried && m_services.settings->on("helperByItself"))
            begin(true);
    });
}

// Whoever builds apps for Android often has it, but not where other programs look.
QString PhoneHelper::findAdb()
{
    if (const QString found = QStandardPaths::findExecutable(QStringLiteral("adb")); !found.isEmpty())
        return found;
    for (const QString &sdk : {qEnvironmentVariable("ANDROID_HOME"), qEnvironmentVariable("ANDROID_SDK_ROOT"), QDir::homePath() + QStringLiteral("/Android/Sdk")}) {
        if (const QString path = sdk + QStringLiteral("/platform-tools/adb"); !sdk.isEmpty() && QFileInfo(path).isExecutable())
            return path;
    }
    return {};
}

void PhoneHelper::start() { begin(false); }

void PhoneHelper::begin(bool quietly)
{
    if (m_starting || !m_phone->connected() || m_state == QLatin1String("yes"))
        return;
    m_tried = true;
    // tests must not reach a phone that happens to be on the cable
    m_adb = m_services.dryRun ? qEnvironmentVariable("SYMBOLON_TEST_ADB") : findAdb();
    if (m_adb.isEmpty()) {
        if (quietly)
            return;
        m_problem = tr("This PC needs the program adb for it. On Arch, Manjaro and Fedora it is in the package android-tools, on Debian and Ubuntu in the package adb.");
        emit changed();
        return;
    }
    m_quietly = quietly;
    m_starting = true;
    m_begun.clear();
    m_secret.clear();
    ++m_round;
    m_problem.clear();
    if (!m_services.dryRun) {
        QTcpSocket socket;
        socket.connectToHost(QStringLiteral("127.0.0.1"), kAdbPort);
        m_ownServer = !socket.waitForConnected(200);
    }
    wait(QStringLiteral("cable"));
    m_patience.start(quietly ? 8000 : kForTheCable);
    send(QStringLiteral("helper-wanted"));
}

bool PhoneHelper::received(const Message &message)
{
    if (message.type() != QLatin1String("helper-secret"))
        return false;
    // it ends up in a command line on the phone
    static const QRegularExpression plain(QRegularExpression::anchoredPattern(QStringLiteral("[0-9a-f]{32}")));
    if (const QString secret = message.text("secret"); m_starting && m_secret.isEmpty() && plain.match(secret).hasMatch()) {
        m_secret = secret;
        look();
    }
    return true;
}

void PhoneHelper::run(const QStringList &arguments, std::function<void(const QString &)> done)
{
    auto *process = new QProcess(this);
    process->setProcessChannelMode(QProcess::MergedChannels);
    process->setStandardInputFile(QProcess::nullDevice());
    const int round = m_round;
    connect(process, &QProcess::finished, this, [this, process, round, done = std::move(done)] {
        process->deleteLater();
        if (m_starting && round == m_round)
            done(QString::fromUtf8(process->readAll()));
    });
    connect(process, &QProcess::errorOccurred, this, [this, process, round](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart)
            return;
        process->deleteLater();
        if (m_starting && round == m_round)
            finish(tr("The program adb does not start on this PC"));
    });
    QTimer::singleShot(20'000, process, &QProcess::kill);
    process->start(m_adb, arguments);
}

void PhoneHelper::look()
{
    if (!m_starting)
        return;
    run({QStringLiteral("devices")}, [this](const QString &said) {
        bool forbidden = false;
        bool asks = false;
        for (const QString &line : said.split(QLatin1Char('\n'))) {
            const QStringList parts = line.trimmed().split(QLatin1Char('\t'));
            if (parts.size() < 2 || m_begun.contains(parts[0]))
                continue;
            if (parts[1] == QLatin1String("device"))
                launch(parts[0]);
            else if (parts[1] == QLatin1String("unauthorized") || parts[1] == QLatin1String("authorizing"))
                asks = true;
            else if (parts[1].startsWith(QLatin1String("no permissions")))
                forbidden = true;
        }
        if (forbidden && m_begun.isEmpty())
            return finish(tr("This PC may not talk to the phone on the cable. On Debian and Ubuntu, the package android-sdk-platform-tools-common helps, and then plugging the phone in again."));
        if (m_begun.isEmpty()) {
            if (m_quietly)
                return finish();
            wait(asks ? QStringLiteral("allow") : QStringLiteral("cable"));
        }
        // there may be more than one phone, and the right one may come later
        m_again.start();
    });
}

void PhoneHelper::launch(const QString &serial)
{
    m_begun.insert(serial);
    run({QStringLiteral("-s"), serial, QStringLiteral("shell"), kStart.arg(m_secret)}, [this, serial](const QString &said) {
        if (said.contains(QLatin1String("missing")))
            return;
        // a wrong phone does not know the secret, and there the helper ends by itself
        wait(QStringLiteral("phone"));
        m_patience.start(m_services.dryRun ? kForThePhone / 5 : kForThePhone);
    });
}

void PhoneHelper::wait(const QString &what)
{
    if (what == m_waits)
        return;
    m_waits = what;
    emit changed();
}

void PhoneHelper::finish(const QString &problem)
{
    if (!m_starting)
        return;
    m_starting = false;
    m_waits.clear();
    m_problem = m_quietly ? QString() : problem;
    m_again.stop();
    m_patience.stop();
    // the helper does not need it any more, and nobody else has asked for it
    if (std::exchange(m_ownServer, false))
        QProcess::startDetached(m_adb, {QStringLiteral("kill-server")});
    emit changed();
}

void PhoneHelper::cancel()
{
    finish();
    if (m_problem.isEmpty())
        return;
    m_problem.clear();
    emit changed();
}

void PhoneHelper::disconnected()
{
    m_tried = false;
    if (m_starting)
        finish(tr("The connection to the phone was interrupted"));
}

}  // namespace symbolon
