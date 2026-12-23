#include "commands.h"

#include <QDir>
#include <QJsonArray>
#include <QPointer>
#include <QProcess>
#include <QRandomGenerator>
#include <QTimer>

#include <csignal>

#include <unistd.h>

namespace symbolon {

namespace {
qsizetype indexOf(const QVariantList &commands, const QString &id)
{
    for (qsizetype i = 0; i < commands.size(); ++i) {
        if (commands[i].toMap()[QStringLiteral("id")].toString() == id)
            return i;
    }
    return -1;
}
}  // namespace

Commands::Commands(const Services &services, Phones *phones, QObject *parent) : QObject(parent), m_services(services), m_phones(phones)
{
    connect(phones, &Phones::connected, this, &Commands::tell);
    connect(phones, &Phones::received, this, [this](Phone *phone, const Message &message) {
        if (message.type() == QLatin1String("run-command"))
            run(phone, message.text("id"));
        else if (message.type() == QLatin1String("stop-command"))
            stop(phone->hexId() + message.text("id"));
    });
}

Commands::~Commands()
{
    // A program that was opened from the phone shall not close together with this one. QProcess would end it, so its
    // object is left alone.
    for (QProcess *process : std::as_const(m_running)) {
        process->disconnect();
        process->setParent(nullptr);
    }
}

void Commands::tellAll()
{
    for (Phone *phone : m_phones->all())
        tell(phone);
}

void Commands::tell(Phone *phone)
{
    // the phone sees the names, not what is behind them
    QJsonArray list;
    for (const QVariant &value : m_services.settings->value(QStringLiteral("commands")).toList()) {
        const QVariantMap entry = value.toMap();
        list.append(QJsonObject{{QStringLiteral("id"), entry[QStringLiteral("id")].toString()}, {QStringLiteral("name"), entry[QStringLiteral("name")].toString()},
                                {QStringLiteral("ask"), entry[QStringLiteral("ask")].toBool()}});
    }
    phone->send(QStringLiteral("commands"), {{QStringLiteral("commands"), list}});
}

void Commands::save(const QString &id, const QString &name, const QString &command, bool ask)
{
    QVariantList commands = m_services.settings->value(QStringLiteral("commands")).toList();
    const QVariantMap entry{
        {QStringLiteral("id"), id.isEmpty() ? QString::number(QRandomGenerator::global()->generate(), 36) : id},
        {QStringLiteral("name"), name.trimmed()}, {QStringLiteral("command"), command.trimmed()}, {QStringLiteral("ask"), ask},
    };
    if (const qsizetype at = indexOf(commands, id); at >= 0)
        commands[at] = entry;
    else
        commands.append(entry);
    m_services.settings->set(QStringLiteral("commands"), commands);
    tellAll();
}

void Commands::remove(const QString &id)
{
    QVariantList commands = m_services.settings->value(QStringLiteral("commands")).toList();
    if (const qsizetype at = indexOf(commands, id); at >= 0)
        commands.removeAt(at);
    m_services.settings->set(QStringLiteral("commands"), commands);
    tellAll();
}

void Commands::move(const QString &id, int by)
{
    QVariantList commands = m_services.settings->value(QStringLiteral("commands")).toList();
    const qsizetype at = indexOf(commands, id);
    if (at < 0 || at + by < 0 || at + by >= commands.size())
        return;
    commands.move(at, at + by);
    m_services.settings->set(QStringLiteral("commands"), commands);
    tellAll();
}

void Commands::run(Phone *phone, const QString &id)
{
    const QVariantList commands = m_services.settings->value(QStringLiteral("commands")).toList();
    const qsizetype at = indexOf(commands, id);
    const QString key = phone->hexId() + id;
    if (at < 0 || m_running.contains(key))
        return;
    auto *process = new QProcess(this);
    m_running[key] = process;
    process->setWorkingDirectory(QDir::homePath());
    process->setProcessChannelMode(QProcess::MergedChannels);
    process->setStandardInputFile(QProcess::nullDevice());
    // a group of its own, so that stopping reaches everything the command has started
    process->setChildProcessModifier([] { ::setpgid(0, 0); });
    const auto tellOutput = [phone = QPointer(phone), process, id](bool over, int code) {
        const QString text = QString::fromUtf8(process->readAll().right(60'000));
        if (phone && (over || !text.isEmpty()))
            phone->send(QStringLiteral("command-output"), {{QStringLiteral("id"), id}, {QStringLiteral("text"), text}, {QStringLiteral("over"), over}, {QStringLiteral("code"), code}});
    };
    // much output comes in many small pieces
    auto *collect = new QTimer(process);
    collect->setSingleShot(true);
    collect->setInterval(100);
    connect(collect, &QTimer::timeout, process, [tellOutput] { tellOutput(false, 0); });
    connect(process, &QProcess::readyRead, collect, [collect] {
        if (!collect->isActive())
            collect->start();
    });
    const auto end = [this, process, key, tellOutput](int code) {
        if (m_running.value(key) != process)
            return;
        m_running.remove(key);
        tellOutput(true, code);
        process->deleteLater();
    };
    connect(process, &QProcess::finished, this, [end](int code, QProcess::ExitStatus status) { end(status == QProcess::NormalExit ? code : -1); });
    connect(process, &QProcess::errorOccurred, this, [end](QProcess::ProcessError error) {
        if (error == QProcess::FailedToStart)
            end(127);
    });
    process->start(QStringLiteral("/bin/sh"), {QStringLiteral("-c"), commands[at].toMap()[QStringLiteral("command")].toString()});
}

void Commands::stop(const QString &key)
{
    QProcess *process = m_running.value(key);
    if (!process || process->processId() <= 0)
        return;
    const auto group = static_cast<pid_t>(process->processId());
    ::kill(-group, SIGTERM);
    QTimer::singleShot(3000, process, [group] { ::kill(-group, SIGKILL); });
}

}  // namespace symbolon
