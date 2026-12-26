#include "phonehelper.h"

#include <QDir>
#include <QFileInfo>
#include <QProcess>
#include <QRegularExpression>
#include <QStandardPaths>
#include <QTcpSocket>

#include <algorithm>

namespace symbolon {

namespace {
constexpr int kLookAgain = 1500;         // ms
constexpr int kForTheCable = 180'000;
constexpr int kForThePhone = 15'000;
constexpr int kForTheWay = 25'000;       // over the Wi-Fi, without a question on the phone
constexpr int kForTheAnswer = 65'000;    // and with one
constexpr int kFirstRetry = 60'000;
constexpr int kLastRetry = 1'800'000;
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
        finish(m_waits == QLatin1String("phone") ? (m_remote.isEmpty() ? tr("The helper did not start on the phone. Unplug the phone, plug it in again and try once more.")
                                                                       : tr("The helper did not start on the phone. Try it with the cable."))
               : m_waits == QLatin1String("allow") ? tr("Nobody has allowed this PC on the phone")
               : m_waits == QLatin1String("wireless") ? tr("The phone did not let this PC in over the Wi-Fi. Try it with the cable.")
                                                      : tr("No phone was found on the cable. Some cables only charge, so another one may help."));
    });
    m_retry.setSingleShot(true);
    connect(&m_retry, &QTimer::timeout, this, [this] {
        if (m_state == QLatin1String("gone") && m_services.settings->on("helperByItself"))
            begin(true);
    });
    connect(phone, &Phone::changed, this, [this] {
        if (m_phone->connected() && !m_changes.isEmpty()) {
            const bool done = m_changes == QLatin1String("wireless") ? wireless() : m_phone->can()[QStringLiteral("helper-ends")].toString() == QLatin1String("no");
            if (done) {
                m_changes.clear();
                emit changed();
            }
        }
        const bool plugged = !std::exchange(m_charging, m_phone->charging()) && m_charging;
        const QString now = m_phone->connected() ? m_phone->can()[QStringLiteral("helper")].toString() : m_state;
        if (now == m_state) {
            // this may be the cable to this PC, which adb sees a moment later
            if (plugged && now == QLatin1String("gone") && !m_starting && m_services.settings->on("helperByItself")) {
                m_returns = true;
                begin(true);
            }
            return;
        }
        const bool came = now == QLatin1String("yes");
        m_returns = m_state == QLatin1String("yes");
        m_state = now;
        if (came) {
            m_tried = false;
            m_later = 0;
            m_retry.stop();
            finish();
        }
        emit changed();
        if (came)
            emit ready();
        // after a restart of the phone, it is enough that the phone is on the cable, or lets this PC in over the Wi-Fi
        if (now == QLatin1String("gone") && !m_tried && m_services.settings->on("helperByItself"))
            begin(true);
    });
}

bool PhoneHelper::wireless() const { return m_phone->can()[QStringLiteral("helper-wireless")].toString() == QLatin1String("yes"); }

void PhoneHelper::change(const QString &what)
{
    if (!m_phone->connected() || m_state != QLatin1String("yes") || !m_changes.isEmpty())
        return;
    m_changes = what;
    m_problem.clear();
    send(QStringLiteral("helper-change"), {{QStringLiteral("what"), what}, {QStringLiteral("on"), true}});
    emit changed();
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
    m_asked = false;
    m_remote.clear();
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
    if (message.type() == QLatin1String("helper-refused")) {
        if (std::exchange(m_changes, QString()).isEmpty())
            return true;
        m_problem = tr("Wireless debugging was not allowed on the phone, or this phone does not have it");
        emit changed();
        return true;
    }
    if (message.type() != QLatin1String("helper-secret"))
        return false;
    // it ends up in a command line on the phone
    static const QRegularExpression plain(QRegularExpression::anchoredPattern(QStringLiteral("[0-9a-f]{32}")));
    if (const QString secret = message.text("secret"); m_starting && m_secret.isEmpty() && plain.match(secret).hasMatch()) {
        m_secret = secret;
        look();
    } else if (m_starting && m_asked && m_remote.isEmpty() && m_waits == QLatin1String("wireless")) {
        if (const int port = message.body[QStringLiteral("port")].toInt(); port > 1023 && port < 65536 && !m_phone->outside()) {
            m_remote = m_phone->address() + QLatin1Char(':') + QString::number(port);
            reach(port, 0);
        } else if (m_quietly) {
            finish();
        } else {
            // the cable always works
            wait(QStringLiteral("cable"));
            m_patience.start(kForTheCable);
        }
    }
    return true;
}

// The phone has opened a door for this PC, for which it was allowed over the cable once.
void PhoneHelper::reach(int port, int tries)
{
    run({QStringLiteral("connect"), m_remote}, [this, port, tries](const QString &said) {
        if (said.contains(QLatin1String("connected to")))
            return look();
        if (said.contains(QLatin1String("authenticate")))
            return finish(tr("The phone does not know this PC any more. Connect it with the cable once."));
        if (tries < 5)
            QTimer::singleShot(kLookAgain, this, [this, port, tries, round = m_round] {
                if (m_starting && round == m_round)
                    reach(port, tries + 1);
            });
    });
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
        if (m_begun.isEmpty() && !asks && !m_asked && wireless()) {
            m_asked = true;
            wait(QStringLiteral("wireless"));
            m_patience.start(m_quietly ? kForTheWay : kForTheAnswer);
            send(QStringLiteral("helper-wanted"), {{QStringLiteral("wireless"), true}, {QStringLiteral("quiet"), m_quietly}});
        } else if (m_begun.isEmpty() && m_waits != QLatin1String("wireless")) {
            // what has ended the helper may also have ended the way to the phone, and only for a moment
            if (m_quietly && !m_returns)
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
    else if (!m_remote.isEmpty())
        QProcess::startDetached(m_adb, {QStringLiteral("disconnect"), m_remote});
    // the phone may just have been asleep, or on its way into the Wi-Fi
    if (m_quietly && m_state == QLatin1String("gone") && m_phone->connected() && wireless()) {
        m_later = std::clamp(m_later * 2, kFirstRetry, kLastRetry);
        m_retry.start(m_later);
    }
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
    m_later = 0;
    m_retry.stop();
    m_changes.clear();
    if (m_starting)
        finish(tr("The connection to the phone was interrupted"));
}

}  // namespace symbolon
