#include "far.h"

#include <QCoreApplication>
#include <QFileInfo>
#include <QProcess>
#include <QRegularExpression>
#include <QUrl>

#include <algorithm>
#include <utility>

namespace symbolon {

namespace {
// Next to this program when it was just built, in its usual place otherwise.
QString findProgram(bool test)
{
    if (test && qEnvironmentVariableIsSet("SYMBOLON_TEST_FAR"))
        return qEnvironmentVariable("SYMBOLON_TEST_FAR");
    const QString here = QCoreApplication::applicationDirPath();
    for (const QString &path : {here + QStringLiteral("/symbolon-far"), here + QStringLiteral("/../lib/symbolon/symbolon-far")}) {
        if (QFileInfo(path).isExecutable())
            return QFileInfo(path).canonicalFilePath();
    }
    return {};
}

// It goes into a line for the other program.
bool isId(const QString &text)
{
    static const QRegularExpression pattern(QRegularExpression::anchoredPattern(QStringLiteral("[0-9a-f]{64}")));
    return pattern.match(text).hasMatch();
}
}  // namespace

Far::Far(const Services &services, Phones *phones, Around around, QObject *parent)
    : QObject(parent), m_services(services), m_phones(phones), m_around(std::move(around)), m_program(findProgram(services.dryRun))
{
    m_again.setSingleShot(true);
    connect(&m_again, &QTimer::timeout, this, &Far::refresh);
    connect(phones, &Phones::received, this, &Far::received);
    connect(phones, &Phones::connected, this, &Far::tell);
    // a copy of the settings may bring it along as well
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key != QLatin1String("far") && key != QLatin1String("farRelays"))
            return;
        m_problem.clear();
        m_failed = 0;
        if (key == QLatin1String("farRelays") && tellAhead()) {
            // the message is still on its way to them
            QTimer::singleShot(1000, this, [this] {
                stop();
                refresh();
            });
            return;
        }
        if (key == QLatin1String("farRelays"))
            stop();
        refresh();
        tellAll();
    });
}

Far::~Far() { stop(true); }

QString Far::state() const
{
    if (!on())
        return QStringLiteral("off");
    if (allowed().isEmpty())
        return QStringLiteral("waiting");
    if (!m_problem.isEmpty() && !m_process)
        return QStringLiteral("failed");
    return m_offline ? QStringLiteral("offline") : m_relay.isEmpty() ? QStringLiteral("starting") : QStringLiteral("ready");
}

void Far::set(bool on)
{
    for (Device &device : m_around.store->devices)
        device.farFollows = true;
    m_around.save();
    m_services.settings->set(QStringLiteral("far"), on);
}

void Far::welcome(const Id &phone)
{
    if (const auto device = std::ranges::find(m_around.store->devices, phone, &Device::id); device != m_around.store->devices.end()) {
        device->farFollows = true;
        m_around.save();
    }
}

bool Far::setRelays(const QString &relays)
{
    const QString given = relays.simplified();
    for (const QString &relay : given.split(u' ', Qt::SkipEmptyParts)) {
        const QUrl url(relay, QUrl::StrictMode);
        if (!url.isValid() || url.host().isEmpty() || (url.scheme() != QLatin1String("https") && url.scheme() != QLatin1String("http")))
            return false;
    }
    m_services.settings->set(QStringLiteral("farRelays"), given);
    return true;
}

// The phones that may come in. One that was disconnected by hand has to hear about that.
QString Far::allowed() const
{
    QStringList ids;
    for (const Device &device : m_around.store->devices) {
        if (!device.far.empty())
            ids += QString::fromStdString(device.far);
    }
    return ids.join(u' ');
}

void Far::refresh()
{
    if (!on() || allowed().isEmpty()) {
        stop();
    } else if (m_process) {
        say(QStringLiteral("allow ") + allowed());
    } else {
        start();
    }
    for (const Device &device : m_around.store->devices) {
        if (Phone *phone = m_phones->find(device.id))
            phone->setReachable(on() && !device.far.empty());
    }
    emit changed();
}

void Far::start()
{
    QString secret = m_around.store->secrets[QStringLiteral("far")].toString();
    if (!isId(secret)) {
        secret = toHex(randomArray<16>()) + toHex(randomArray<16>());
        m_around.store->secrets[QStringLiteral("far")] = secret;
        m_around.save();
    }
    m_again.stop();
    m_relay.clear();
    m_offline = false;
    m_process = new QProcess(this);
    m_process->setProcessChannelMode(QProcess::SeparateChannels);
    m_process->setStandardErrorFile(QProcess::nullDevice());
    connect(m_process, &QProcess::readyReadStandardOutput, this, [this, process = m_process.data()] {
        while (m_process == process && process->canReadLine())
            heard(QString::fromUtf8(process->readLine()).trimmed());
    });
    const auto ended = [this, process = m_process.data()] {
        process->deleteLater();
        if (m_process != process)
            return;
        m_process.clear();
        m_relay.clear();
        m_ways.clear();
        m_problem = tr("The program for it has ended. It is started again.");
        m_again.start(m_services.dryRun ? 300 : std::min(5000 << std::min(m_failed++, 6), 300'000));
        emit changed();
    };
    connect(m_process, &QProcess::finished, this, ended);
    connect(m_process, &QProcess::errorOccurred, this, [ended](QProcess::ProcessError error) {
        if (error == QProcess::FailedToStart)
            ended();
    });
    m_process->start(m_program, {QString::number(m_around.port)});
    say(QStringLiteral("secret %1 %2").arg(secret, m_services.settings->text("farRelays")));
    say(QStringLiteral("allow ") + allowed());
}

void Far::stop(bool patiently)
{
    m_again.stop();
    m_relay.clear();
    m_offline = false;
    m_ways.clear();
    if (QProcess *process = m_process.data()) {
        // it says goodbye to the phones and ends when nobody talks to it any more
        m_process.clear();
        process->closeWriteChannel();
        if (patiently)
            process->waitForFinished(1500);
        else
            QTimer::singleShot(4000, process, &QProcess::kill);
    }
}

void Far::say(const QString &line)
{
    if (m_process)
        m_process->write(line.toUtf8() + '\n');
}

void Far::heard(const QString &line)
{
    const QStringList words = line.split(u' ', Qt::SkipEmptyParts);
    const QString what = words.value(0);
    if (what == QLatin1String("id") && isId(words.value(1))) {
        m_id = words[1];
    } else if (what == QLatin1String("relay")) {
        m_relay = words.value(1);
        m_offline = false;
        m_failed = 0;
        m_problem.clear();
        tellAll();
    } else if (what == QLatin1String("offline")) {
        m_offline = true;
    } else if (what == QLatin1String("phone")) {
        const QString id = words.value(1);
        const QString way = words.value(2) == QLatin1String("gone") ? QString() : words.value(2);
        if (way.isEmpty())
            m_ways.remove(id);
        else
            m_ways[id] = way;
        for (const Device &device : m_around.store->devices) {
            if (Phone *phone = device.far == id.toStdString() ? m_phones->find(device.id) : nullptr)
                phone->setWay(way);
        }
    }
    emit changed();
}

void Far::received(Phone *phone, const Message &message)
{
    if (message.type() != QLatin1String("far"))
        return;
    Device *known = device(phone);
    if (!known)
        return;
    const bool wanted = message.body[QStringLiteral("on")].toBool();
    const QString id = wanted && isId(message.text("id")) ? message.text("id") : QString();
    // it knows this message, so it also does what it has been told
    if (std::exchange(known->farFollows, false) || known->far != id.toStdString()) {
        known->far = id.toStdString();
        m_around.save();
        phone->setWay(m_ways.value(id));
    }
    refresh();
    // somebody has just switched it over there, and does not have to do it here as well
    if (message.body[QStringLiteral("now")].toBool()) {
        if (possible() && (wanted || allowed().isEmpty()))
            m_services.settings->set(QStringLiteral("far"), wanted);
        tell(phone);
    }
}

Device *Far::device(const Phone *phone)
{
    const auto found = std::ranges::find(m_around.store->devices, phone->id(), &Device::id);
    return found == m_around.store->devices.end() ? nullptr : &*found;
}

void Far::tell(Phone *phone)
{
    QJsonObject body{{QStringLiteral("on"), on()}, {QStringLiteral("possible"), possible()}};
    if (on() && !m_id.isEmpty() && !m_relay.isEmpty()) {
        body[QStringLiteral("id")] = m_id;
        body[QStringLiteral("relay")] = m_relay;
        body[QStringLiteral("own")] = m_services.settings->text("farRelays");
    }
    if (const Device *known = device(phone); known && known->farFollows)
        body[QStringLiteral("now")] = true;
    phone->send(QStringLiteral("far"), body);
}

// A phone that comes over the internet at this moment would look for this PC in vain where it was before.
bool Far::tellAhead()
{
    bool any = false;
    for (Phone *phone : m_phones->all()) {
        if (!phone->outside() || !on() || m_id.isEmpty())
            continue;
        phone->send(QStringLiteral("far"), {{QStringLiteral("on"), true}, {QStringLiteral("possible"), true}, {QStringLiteral("id"), m_id},
                                            {QStringLiteral("own"), m_services.settings->text("farRelays")}});
        any = true;
    }
    return any;
}

void Far::tellAll()
{
    for (Phone *phone : m_phones->all()) {
        if (phone->connected())
            tell(phone);
    }
}

}  // namespace symbolon
