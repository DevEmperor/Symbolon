#include "commands.h"

#include "dialogs.h"
#include "settings.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDir>
#include <QImageReader>
#include <QJsonArray>
#include <QPainter>
#include <QPainterPath>
#include <QPointer>
#include <QProcess>
#include <QRandomGenerator>
#include <QRegularExpression>
#include <QSaveFile>
#include <QSocketNotifier>
#include <QStandardPaths>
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

QString kindOf(const QVariantMap &entry)
{
    static const QStringList kinds{QStringLiteral("command"), QStringLiteral("keys"), QStringLiteral("text"), QStringLiteral("open"),
                                   QStringLiteral("do"), QStringLiteral("several"), QStringLiteral("switch")};
    const QString kind = entry.value(QStringLiteral("kind")).toString();
    return kinds.contains(kind) ? kind : kinds.first();
}

QString newId()
{
    return QString::number(QRandomGenerator::global()->generate64() >> 1, 36);
}

constexpr qsizetype kMostSteps = 20;
constexpr qsizetype kMostPages = 10;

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

Commands::Commands(const Services &services, Phones *phones, Deed deed, QObject *parent) : QObject(parent), m_services(services), m_phones(phones), m_deed(std::move(deed))
{
    updateLit();
    // pictures that no button has any more
    QStringList unused = QDir(pictureFolder()).entryList({QStringLiteral("*.png")}, QDir::Files);
    for (const QVariant &value : list())
        unused.removeAll(value.toMap()[QStringLiteral("picture")].toString() + QStringLiteral(".png"));
    for (const QString &name : std::as_const(unused))
        QFile::remove(pictureFolder() + u'/' + name);
    connect(phones, &Phones::connected, this, &Commands::tell);
    connect(phones, &Phones::received, this, [this](Phone *phone, const Message &message) {
        if (message.type() == QLatin1String("run-command")) {
            run(phone, message.text("id"));
        } else if (message.type() == QLatin1String("stop-command")) {
            stop(phone->hexId() + message.text("id"));
        } else if (message.type() == QLatin1String("deck-pictures")) {
            // the ones it does not have yet
            for (const QJsonValue value : message.body[QStringLiteral("names")].toArray()) {
                const QString name = value.toString();
                if (const QByteArray data = picture(name); !data.isEmpty())
                    phone->send(QStringLiteral("deck-picture"), {{QStringLiteral("name"), name}}, data);
            }
        }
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
    QJsonArray buttons, pages;
    for (const QVariant &value : list()) {
        const QVariantMap entry = value.toMap();
        QJsonObject button{{QStringLiteral("ask"), entry[QStringLiteral("ask")].toBool()}, {QStringLiteral("kind"), kindOf(entry)}};
        for (const QString &key : {QStringLiteral("id"), QStringLiteral("name"), QStringLiteral("icon"), QStringLiteral("hue"), QStringLiteral("page")})
            button[key] = entry[key].toString();
        if (const QString picture = entry[QStringLiteral("picture")].toString(); !picture.isEmpty())
            button[QStringLiteral("picture")] = picture;
        buttons.append(button);
    }
    for (const QVariant &page : m_services.settings->value(QStringLiteral("deckPages")).toList())
        pages.append(QJsonObject::fromVariantMap(page.toMap()));
    phone->send(QStringLiteral("commands"), {{QStringLiteral("commands"), buttons}, {QStringLiteral("pages"), pages}});
    phone->send(QStringLiteral("lit"), {{QStringLiteral("on"), QJsonArray::fromStringList(m_lit)}});
}

QVariantList Commands::list() const
{
    return m_services.settings->value(QStringLiteral("commands")).toList();
}

void Commands::keep(const QVariantList &list)
{
    m_services.settings->set(QStringLiteral("commands"), list);
    updateLit();
    tellAll();
}

void Commands::renew()
{
    updateLit();
    tellAll();
}

QString Commands::pictureFolder() const { return m_services.settings->folder() + QStringLiteral("/deck"); }

QUrl Commands::pictureUrl(const QString &name) const { return QUrl::fromLocalFile(pictureFolder() + u'/' + name + QStringLiteral(".png")); }

QByteArray Commands::picture(const QString &name) const
{
    // the name comes from the phone or from a file
    static const QRegularExpression ours(QStringLiteral("\\A[0-9a-f]{32}\\z"));
    QFile file(pictureUrl(name).toLocalFile());
    return ours.match(name).hasMatch() && file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

QHash<QString, QByteArray> Commands::pictures() const
{
    QHash<QString, QByteArray> all;
    for (const QVariant &value : list()) {
        const QString name = value.toMap()[QStringLiteral("picture")].toString();
        if (const QByteArray data = picture(name); !data.isEmpty())
            all[name] = data;
    }
    return all;
}

void Commands::addPictures(const QHash<QString, QByteArray> &pictures)
{
    // Under the name that belongs to the content, whatever the file says. One that no button has goes with the next start.
    for (const QByteArray &png : pictures) {
        if (png.size() < 1'000'000 && !QImage::fromData(png, "PNG").isNull())
            keepPicture(png);
    }
}

QString Commands::keepPicture(const QByteArray &png) const
{
    const QString name = QString::fromLatin1(QCryptographicHash::hash(png, QCryptographicHash::Sha256).toHex().first(32));
    QDir().mkpath(pictureFolder());
    QSaveFile file(pictureUrl(name).toLocalFile());
    return file.open(QIODevice::WriteOnly) && file.write(png) == png.size() && file.commit() ? name : QString();
}

void Commands::choosePicture()
{
    auto *dialog = new QFileDialog(nullptr, tr("Picture for the button"), QStandardPaths::writableLocation(QStandardPaths::PicturesLocation));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFile);
    dialog->setNameFilter(tr("Pictures (%1)").arg(QStringLiteral("*.png *.jpg *.jpeg *.webp *.svg *.gif *.bmp *.ico")));
    connect(dialog, &QFileDialog::fileSelected, this, [this](const QString &file) {
        if (const QString name = addPicture(QUrl::fromLocalFile(file)); !name.isEmpty())
            emit pictureChosen(name);
        else
            m_services.warn(tr("This file cannot be used"), tr("It is not a picture that this program can open"));
    });
    openDialog(dialog);
}

QString Commands::addPicture(const QUrl &from)
{
    constexpr int side = 144;
    QImageReader reader(from.toLocalFile());
    reader.setAutoTransform(true);
    if (const QSize size = reader.size(); size.isValid() && reader.supportsOption(QImageIOHandler::ScaledSize))
        reader.setScaledSize(size.scaled(side, side, Qt::KeepAspectRatioByExpanding));
    QImage image = reader.read();
    if (image.isNull())
        return {};
    const bool photo = !image.hasAlphaChannel();
    image = image.scaled(side, side, photo ? Qt::KeepAspectRatioByExpanding : Qt::KeepAspectRatio, Qt::SmoothTransformation);
    if (photo) {
        // a square with round corners, a sign with a clear background stays as it is
        QImage round(side, side, QImage::Format_ARGB32_Premultiplied);
        round.fill(Qt::transparent);
        QPainter painter(&round);
        painter.setRenderHint(QPainter::Antialiasing);
        QPainterPath path;
        path.addRoundedRect(round.rect(), side * 0.22, side * 0.22);
        painter.setClipPath(path);
        painter.drawImage((side - image.width()) / 2, (side - image.height()) / 2, image);
        painter.end();
        image = round;
    }
    QByteArray png;
    QBuffer buffer(&png);
    buffer.open(QIODevice::WriteOnly);
    return image.save(&buffer, "PNG") ? keepPicture(png) : QString();
}

void Commands::save(const QString &id, const QVariantMap &from)
{
    QVariantList buttons = list();
    const QString kind = kindOf(from);
    QVariantMap entry{
        {QStringLiteral("id"), id.isEmpty() ? newId() : id}, {QStringLiteral("name"), from[QStringLiteral("name")].toString().trimmed()}, {QStringLiteral("kind"), kind},
        {QStringLiteral("ask"), from[QStringLiteral("ask")].toBool()}, {QStringLiteral("page"), from[QStringLiteral("page")].toString()},
        {QStringLiteral("icon"), from.value(QStringLiteral("icon"), QStringLiteral("command")).toString()},
        {QStringLiteral("hue"), from[QStringLiteral("hue")].toString()},
    };
    if (const QString picture = from[QStringLiteral("picture")].toString(); !picture.isEmpty())
        entry[QStringLiteral("picture")] = picture;
    if (kind == QLatin1String("several") || kind == QLatin1String("switch")) {
        QVariantList steps;
        for (const QVariant &value : from[QStringLiteral("steps")].toList().first(std::min<qsizetype>(kMostSteps, from[QStringLiteral("steps")].toList().size()))) {
            const QVariantMap step = value.toMap();
            steps.append(QVariantMap{{QStringLiteral("kind"), kindOf(step)}, {QStringLiteral("command"), step[QStringLiteral("command")].toString()},
                                     {QStringLiteral("wait"), std::clamp(step[QStringLiteral("wait")].toInt(), 0, 10'000)}});
        }
        entry[QStringLiteral("steps")] = steps;
    } else {
        const QString value = from[QStringLiteral("command")].toString();
        entry[QStringLiteral("command")] = kind == QLatin1String("text") ? value : value.trimmed();
    }
    if (const qsizetype at = indexOf(buttons, id); at >= 0)
        buttons[at] = entry;
    else
        buttons.append(entry);
    keep(buttons);
}

void Commands::remove(const QString &id)
{
    QVariantList buttons = list();
    if (const qsizetype at = indexOf(buttons, id); at >= 0)
        buttons.removeAt(at);
    keep(buttons);
}

void Commands::put(const QString &id, const QString &page, const QString &before)
{
    QVariantList buttons = list();
    const qsizetype from = indexOf(buttons, id);
    if (from < 0 || id == before)
        return;
    QVariantMap entry = buttons.takeAt(from).toMap();
    entry[QStringLiteral("page")] = page;
    const qsizetype to = indexOf(buttons, before);
    buttons.insert(to < 0 ? buttons.size() : to, entry);
    keep(buttons);
}

QString Commands::savePage(const QString &id, const QString &name)
{
    QVariantList pages = m_services.settings->value(QStringLiteral("deckPages")).toList();
    const qsizetype at = indexOf(pages, id);
    if (at < 0 && pages.size() >= kMostPages)
        return {};
    const QString mine = at < 0 ? newId() : id;
    const QVariantMap page{{QStringLiteral("id"), mine}, {QStringLiteral("name"), name.trimmed()}};
    if (at < 0)
        pages.append(page);
    else
        pages[at] = page;
    m_services.settings->set(QStringLiteral("deckPages"), pages);
    tellAll();
    return mine;
}

void Commands::removePage(const QString &id)
{
    QVariantList pages = m_services.settings->value(QStringLiteral("deckPages")).toList();
    const qsizetype at = indexOf(pages, id);
    if (at < 0 || pages.size() < 2)
        return;
    pages.removeAt(at);
    const QString next = pages[std::max<qsizetype>(0, at - 1)].toMap()[QStringLiteral("id")].toString();
    QVariantList buttons = list();
    for (QVariant &value : buttons) {
        QVariantMap entry = value.toMap();
        if (entry[QStringLiteral("page")].toString() == id) {
            entry[QStringLiteral("page")] = next;
            value = entry;
        }
    }
    m_services.settings->set(QStringLiteral("deckPages"), pages);
    keep(buttons);
}

void Commands::addUsual(const QString &page)
{
    static constexpr struct {
        const char *deed, *name, *icon;
    } kUsual[] = {
        {"play-pause", "Play or pause", "play"}, {"previous", "Previous", "previous"}, {"next", "Next", "next"},
        {"quieter", "Quieter", "minus"}, {"louder", "Louder", "plus"}, {"mute", "Sound off", "muted"},
        {"microphone", "Microphone off", "mic-off"}, {"show-desktop", "Show desktop", "monitor"}, {"overview", "All windows", "grid"},
        {"screenshot", "Screenshot", "crop"}, {"lock", "Lock", "lock"},
    };
    QVariantList buttons = list();
    for (const auto &usual : kUsual) {
        buttons.append(QVariantMap{{QStringLiteral("id"), newId()}, {QStringLiteral("kind"), QStringLiteral("do")}, {QStringLiteral("command"), QString::fromLatin1(usual.deed)},
                                   {QStringLiteral("name"), QString::fromLatin1(usual.name)}, {QStringLiteral("icon"), QString::fromLatin1(usual.icon)},
                                   {QStringLiteral("hue"), QString()}, {QStringLiteral("ask"), false}, {QStringLiteral("page"), page}});
    }
    keep(buttons);
}

void Commands::setGoing(const QString &deed, bool on)
{
    if (on == m_going.contains(deed))
        return;
    if (on)
        m_going.insert(deed);
    else
        m_going.remove(deed);
    updateLit();
}

void Commands::updateLit()
{
    const QStringList on = m_services.settings->value(QStringLiteral("deckOn")).toStringList();
    QStringList lit;
    for (const QVariant &value : list()) {
        const QVariantMap entry = value.toMap();
        const QString id = entry[QStringLiteral("id")].toString(), kind = kindOf(entry);
        if ((kind == QLatin1String("switch") && on.contains(id)) || (kind == QLatin1String("several") && m_inRow.contains(id))
            || (kind == QLatin1String("do") && m_going.contains(entry[QStringLiteral("command")].toString())))
            lit.append(id);
    }
    if (lit == m_lit)
        return;
    m_lit = lit;
    emit litChanged();
    m_phones->broadcast(QStringLiteral("lit"), {{QStringLiteral("on"), QJsonArray::fromStringList(m_lit)}});
}

void Commands::press(const QVariantMap &entry, const QString &id)
{
    const QString kind = kindOf(entry);
    const QVariantList steps = entry[QStringLiteral("steps")].toList();
    if (kind == QLatin1String("switch")) {
        if (steps.size() < 2)
            return;
        QStringList on = m_services.settings->value(QStringLiteral("deckOn")).toStringList();
        const bool was = on.removeAll(id) > 0;
        if (!was)
            on.append(id);
        step(steps[was ? 1 : 0].toMap());
        if (!id.isEmpty()) {
            m_services.settings->set(QStringLiteral("deckOn"), on);
            updateLit();
        }
    } else if (kind == QLatin1String("several")) {
        // pressed again while it is not through: it stops where it is
        if (!m_inRow.remove(id)) {
            m_inRow.insert(id);
            goOn(steps, 0, id);
        }
        updateLit();
    } else {
        step(entry);
    }
}

void Commands::goOn(const QVariantList &steps, qsizetype at, const QString &id)
{
    if (!m_inRow.contains(id))
        return;
    if (at >= steps.size()) {
        m_inRow.remove(id);
        return updateLit();
    }
    const QVariantMap now = steps[at].toMap();
    step(now);
    QTimer::singleShot(now[QStringLiteral("wait")].toInt(), this, [this, steps, at, id] { goOn(steps, at + 1, id); });
}

void Commands::step(const QVariantMap &step)
{
    const QString kind = kindOf(step), value = step[QStringLiteral("command")].toString();
    if (value.isEmpty())
        return;
    if (kind == QLatin1String("command"))
        QProcess::startDetached(QStringLiteral("/bin/sh"), {QStringLiteral("-c"), value}, QDir::homePath());
    else
        m_deed(kind, value);
}

void Commands::tryOut(const QVariantMap &entry)
{
    press(entry, {});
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
    const QVariantList commands = list();
    const qsizetype at = indexOf(commands, id);
    const QString key = (phone ? phone->hexId() : QString()) + id;
    if (at < 0 || m_running.contains(key))
        return;
    if (kindOf(commands[at].toMap()) != QLatin1String("command"))
        return press(commands[at].toMap(), id);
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
