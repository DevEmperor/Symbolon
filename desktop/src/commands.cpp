#include "commands.h"

#include <QDir>
#include <QJsonArray>
#include <QPointer>
#include <QProcess>
#include <QRandomGenerator>
#include <QSocketNotifier>
#include <QTimer>

#include <csignal>

#include <fcntl.h>
#include <poll.h>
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

// What a command says, as long as somebody wants to know. A program that is still running afterwards would end with its next
// word if nobody read it any more, so a small helper goes on reading.
class Output : public QObject {
public:
    explicit Output(QObject *parent) : QObject(parent)
    {
        if (::pipe2(m_ends, O_CLOEXEC) != 0)
            return;
        m_notifier = new QSocketNotifier(m_ends[0], QSocketNotifier::Read, this);
        connect(m_notifier, &QSocketNotifier::activated, this, [this] {
            read();
            if (m_over)
                m_notifier->setEnabled(false);
            if (!m_text.isEmpty())
                arrived();
        });
    }

    ~Output() override
    {
        delete m_notifier;
        closeWriter();
        if (m_ends[0] < 0)
            return;
        if (!m_over) {
            QProcess reader;
            reader.setProgram(QStringLiteral("cat"));
            reader.setStandardOutputFile(QProcess::nullDevice());
            reader.setStandardErrorFile(QProcess::nullDevice());
            reader.setChildProcessModifier([from = m_ends[0]] { ::dup2(from, STDIN_FILENO); });
            reader.startDetached();
        }
        ::close(m_ends[0]);
    }

    std::function<void()> arrived = [] {};

    int writer() const { return m_ends[1]; }
    void closeWriter()
    {
        if (m_ends[1] >= 0)
            ::close(std::exchange(m_ends[1], -1));
    }

    QByteArray take()
    {
        read();
        return std::exchange(m_text, {});
    }

private:
    void read()
    {
        pollfd wait{m_ends[0], POLLIN, 0};
        // not more at once than fits into the pipe, or a program that never stops would keep everything else waiting
        for (int i = 0; i < 4 && !m_over && ::poll(&wait, 1, 0) > 0; ++i) {
            char buffer[65536];
            const ssize_t n = ::read(m_ends[0], buffer, sizeof buffer);
            if (n > 0)
                m_text = (m_text + QByteArrayView(buffer, n)).right(kMostOutput);
            else
                m_over = true;
        }
    }

    static constexpr qsizetype kMostOutput = 60'000;
    int m_ends[2] = {-1, -1};
    QSocketNotifier *m_notifier = nullptr;
    QByteArray m_text;
    bool m_over = false;
};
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
        qDeleteAll(process->children());  // the timer and the output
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
                                {QStringLiteral("ask"), entry[QStringLiteral("ask")].toBool()}, {QStringLiteral("icon"), entry[QStringLiteral("icon")].toString()},
                                {QStringLiteral("hue"), entry[QStringLiteral("hue")].toString()}});
    }
    phone->send(QStringLiteral("commands"), {{QStringLiteral("commands"), list}});
}

void Commands::save(const QString &id, const QString &name, const QString &command, bool ask, const QString &icon, const QString &hue)
{
    QVariantList commands = m_services.settings->value(QStringLiteral("commands")).toList();
    const QVariantMap entry{
        {QStringLiteral("id"), id.isEmpty() ? QString::number(QRandomGenerator::global()->generate(), 36) : id},
        {QStringLiteral("name"), name.trimmed()}, {QStringLiteral("command"), command.trimmed()}, {QStringLiteral("ask"), ask},
        {QStringLiteral("icon"), icon.isEmpty() ? QStringLiteral("command") : icon}, {QStringLiteral("hue"), hue.isEmpty() ? QStringLiteral("rose") : hue},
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

void Commands::start(const QString &id, bool toggle)
{
    if (toggle && m_running.contains(id))
        stop(id);
    else
        run(nullptr, id);
}

void Commands::run(Phone *phone, const QString &id)
{
    const QVariantList commands = m_services.settings->value(QStringLiteral("commands")).toList();
    const qsizetype at = indexOf(commands, id);
    const QString key = (phone ? phone->hexId() : QString()) + id;
    if (at < 0 || m_running.contains(key))
        return;
    if (!phone) {
        m_here[id] = QVariantMap{{QStringLiteral("running"), true}, {QStringLiteral("text"), QString()}, {QStringLiteral("code"), 0}};
        emit hereChanged();
    }
    auto *process = new QProcess(this);
    m_running[key] = process;
    process->setWorkingDirectory(QDir::homePath());
    process->setStandardInputFile(QProcess::nullDevice());
    process->setStandardOutputFile(QProcess::nullDevice());
    process->setStandardErrorFile(QProcess::nullDevice());
    auto *output = new Output(process);
    // a group of its own, so that stopping reaches everything the command has started
    process->setChildProcessModifier([to = output->writer()] {
        ::setpgid(0, 0);
        ::dup2(to, STDOUT_FILENO);
        ::dup2(to, STDERR_FILENO);
    });
    const auto tellOutput = [this, phone = QPointer(phone), mine = phone == nullptr, output, id](bool over, int code) {
        const QString text = QString::fromUtf8(output->take());
        if (mine) {
            const QString all = m_here[id].toMap()[QStringLiteral("text")].toString() + text;
            m_here[id] = QVariantMap{{QStringLiteral("running"), !over}, {QStringLiteral("text"), all.right(20'000)}, {QStringLiteral("code"), code}};
            emit hereChanged();
        }
        if (phone && (over || !text.isEmpty()))
            phone->send(QStringLiteral("command-output"), {{QStringLiteral("id"), id}, {QStringLiteral("text"), text}, {QStringLiteral("over"), over}, {QStringLiteral("code"), code}});
    };
    // much output comes in many small pieces
    auto *collect = new QTimer(process);
    collect->setSingleShot(true);
    collect->setInterval(100);
    connect(collect, &QTimer::timeout, process, [tellOutput] { tellOutput(false, 0); });
    output->arrived = [collect] {
        if (!collect->isActive())
            collect->start();
    };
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
    output->closeWriter();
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
