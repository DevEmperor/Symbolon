#include "transfers.h"

#include "dialogs.h"
#include "notifier.h"
#include "store.h"
#include "texts.h"

#include <QBuffer>
#include <QCoreApplication>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDesktopServices>
#include <QDir>
#include <QDirIterator>
#include <QFileInfo>
#include <QImageReader>
#include <QJsonArray>
#include <QJsonDocument>
#include <QLocale>
#include <QPointer>
#include <QProcess>
#include <QStorageInfo>
#include <QThreadPool>

#include <filesystem>

namespace symbolon {

namespace {
View viewOf(const QByteArray &bytes, qint64 length)
{
    return {reinterpret_cast<const uint8_t *>(bytes.constData()), static_cast<size_t>(length)};
}

void sendAll(const QList<LocalFile> &files, SecureSocket &socket, TransferJob &job)
{
    QJsonArray list;
    for (const LocalFile &file : files)
        list.append(QJsonObject{{QStringLiteral("name"), file.name}, {QStringLiteral("size"), file.size}, {QStringLiteral("time"), file.time}});
    // a phone that does not want them any more says why before it hangs up
    const auto lost = [&] {
        const auto answer = socket.readMessage();
        const QString reason = answer ? answer->text("error") : QString();
        reason.isEmpty() ? job.lose(QCoreApplication::translate("Transfer", "The connection was lost")) : job.finish(TransferJob::Failed, reason);
    };
    if (!socket.writeMessage({{{QStringLiteral("kind"), QStringLiteral("files")}, {QStringLiteral("files"), list}, {QStringLiteral("again"), job.tries > 1}}, {}}))
        return lost();
    QByteArray piece(SecureSocket::kPiece, Qt::Uninitialized);
    for (const LocalFile &entry : files) {
        QFile file(entry.path);
        if (!file.open(QIODevice::ReadOnly))
            return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "%1 cannot be read").arg(entry.name));
        // exactly as much as announced, even if the file is growing at the moment
        for (qint64 left = entry.size; left > 0;) {
            const qint64 n = file.read(piece.data(), std::min<qint64>(left, piece.size()));
            if (n <= 0)
                return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "%1 cannot be read").arg(entry.name));
            if (!socket.write(viewOf(piece, n)))
                return lost();
            left -= n;
            job.done += n;
        }
    }
    const auto answer = socket.readMessage();
    if (!answer)
        job.lose(QCoreApplication::translate("Transfer", "The connection was lost"));
    else if (answer->body[QStringLiteral("ok")].toBool())
        job.finish(TransferJob::Done);
    else
        job.finish(TransferJob::Failed, answer->text("error"));
}

// The same file, to the last byte?
bool same(const QString &one, const QString &other)
{
    QFile a(one);
    QFile b(other);
    if (!QFileInfo(other).isFile() || !a.open(QIODevice::ReadOnly) || !b.open(QIODevice::ReadOnly) || a.size() != b.size())
        return false;
    while (!a.atEnd()) {
        const QByteArray piece = a.read(1 << 20);
        if (piece.isEmpty() || piece != b.read(1 << 20))
            return false;
    }
    return true;
}

namespace fs = std::filesystem;

// The dates stay the same. Nothing that is there already is replaced.
bool copyEntry(const fs::path &source, const fs::path &target)
{
    std::error_code error;
    if (fs::is_directory(source, error)) {
        if (!fs::create_directory(target, error) || error)
            return false;
        for (auto child = fs::directory_iterator(source, error); !error && child != fs::directory_iterator(); child.increment(error)) {
            if (!copyEntry(child->path(), target / child->path().filename()))
                return false;
        }
        return !error;
    }
    const auto time = fs::last_write_time(source, error);
    if (error || !fs::copy_file(source, target, error))
        return false;
    fs::last_write_time(target, time, error);  // some sticks cannot keep it
    return true;
}

// Also to another disk. If that fails, everything is still where it was. `to` is a name that is free.
bool moveEntry(const QString &from, const QString &to)
{
    const fs::path source = from.toStdString();
    const fs::path target = to.toStdString();
    std::error_code error;
    if (fs::exists(fs::symlink_status(target, error)))
        return false;
    fs::rename(source, target, error);
    if (!error)
        return true;
    const bool copied = copyEntry(source, target);
    fs::remove_all(copied ? source : target, error);
    return copied;
}

QString noteOf(const Transfer *transfer) { return QStringLiteral("transfer-%1").arg(quintptr(transfer)); }
}  // namespace

// --- the shared part --------------------------------------------------------------------------------------

void TransferJob::cancel()
{
    const std::scoped_lock lock(mutex);
    int expected = Waiting;
    if (state.compare_exchange_strong(expected, Cancelled))
        return;
    expected = Running;
    if (!state.compare_exchange_strong(expected, Cancelled))
        return;
    if (socket)
        socket->shutdown();
    if (stop)
        stop();
}

void TransferJob::finish(State end, const QString &reason)
{
    const std::scoped_lock lock(mutex);
    socket = nullptr;
    stop = nullptr;
    int expected = Running;
    if (state.compare_exchange_strong(expected, end))
        error = reason;
}

void TransferJob::lose(const QString &reason)
{
    lost = true;
    finish(Failed, reason);
}

bool TransferJob::attach(SecureSocket *now)
{
    const std::scoped_lock lock(mutex);
    if (state != Running)
        return false;
    socket = now;
    return true;
}

// --- one transfer as the window shows it ------------------------------------------------------------------

Transfer::Transfer(std::shared_ptr<TransferJob> job, QObject *parent) : QObject(parent), m_job(std::move(job)) {}

QString Transfer::title() const
{
    const QStringList &names = m_job->names;
    if (!m_job->body.isEmpty())
        return names.value(0);
    if (names.size() == 1)
        return names.first().section(u'/', -1);
    const QString folder = this->folder();
    return folder.isEmpty() ? tr("%n files", nullptr, static_cast<int>(names.size())) : folder;
}

QString Transfer::folder() const
{
    const QStringList &names = m_job->names;
    const QString folder = names.value(0).section(u'/', 0, -2).section(u'/', 0, 0);
    const bool all = names.size() > 1 && !folder.isEmpty() && std::ranges::all_of(names, [&folder](const QString &name) { return name.startsWith(folder + u'/'); });
    return all ? folder : QString();
}

QString Transfer::state() const
{
    switch (m_state) {
    case TransferJob::Done: return QStringLiteral("done");
    case TransferJob::Failed: return QStringLiteral("failed");
    case TransferJob::Cancelled: return QStringLiteral("cancelled");
    case TransferJob::Waiting: return QStringLiteral("waiting");
    default: return QStringLiteral("running");
    }
}

double Transfer::progress() const { return m_job->total > 0 ? double(m_done) / double(m_job->total) : m_state == TransferJob::Done; }

QString Transfer::detail() const
{
    switch (m_state) {
    case TransferJob::Waiting:
        return tr("Waits for %1").arg(m_job->whom);
    case TransferJob::Done:
        if (!m_job->body.isEmpty())
            return tr("Sent, %1").arg(timeText(m_ended.toMSecsSinceEpoch()));
        return (incoming() ? tr("Received, %1") : tr("Sent, %1")).arg(sizeText(m_job->total)) + QStringLiteral(", ") + timeText(m_ended.toMSecsSinceEpoch());
    case TransferJob::Failed: {
        const std::scoped_lock lock(m_job->mutex);
        return m_job->error.isEmpty() ? tr("Did not work") : m_job->error;
    }
    case TransferJob::Cancelled:
        return tr("Cancelled");
    default:
        break;
    }
    if (m_job->total == 0)
        return tr("Waiting");
    QString text = tr("%1 of %2").arg(sizeText(m_done), sizeText(m_job->total));
    if (m_speed > 0) {
        const qint64 left = qRound64(double(m_job->total - m_done) / m_speed);
        text += QStringLiteral(", ") + (left > 90 ? tr("%1 min left").arg((left + 30) / 60) : tr("%1 s left").arg(std::max<qint64>(left, 1)));
    }
    return text;
}

QStringList Transfer::paths() const
{
    const std::scoped_lock lock(m_job->mutex);
    return m_job->paths;
}

QStringList Transfer::entries() const
{
    const std::scoped_lock lock(m_job->mutex);
    return m_job->entries;
}

bool Transfer::single() const
{
    const std::scoped_lock lock(m_job->mutex);
    return m_job->paths.size() == 1 && m_job->paths == m_job->entries;
}

void Transfer::moved(const QStringList &paths, const QStringList &entries)
{
    const std::scoped_lock lock(m_job->mutex);
    m_job->paths = paths;
    m_job->entries = entries;
}

void Transfer::refresh()
{
    if (!running())
        return;
    const int state = m_job->state;
    m_done = m_job->done;
    if (state == TransferJob::Waiting)
        return begin(TransferJob::Waiting);
    const qint64 time = m_began.msecsTo(QDateTime::currentDateTime());
    if (time - m_lastTime >= 700) {
        const double now = double(m_done - m_lastDone) * 1000 / double(time - m_lastTime);
        m_speed = m_speed > 0 ? 0.7 * m_speed + 0.3 * now : now;
        m_lastTime = time;
        m_lastDone = m_done;
    }
    if (state != TransferJob::Running) {
        m_state = state;
        m_ended = QDateTime::currentDateTime();
        emit ended();
    }
    emit changed();
}

void Transfer::begin(TransferJob::State state)
{
    m_job->state = state;
    m_state = state;
    m_done = m_lastDone = m_lastTime = 0;
    m_speed = 0;
    m_began = QDateTime::currentDateTime();
    emit changed();
}

void Transfer::restore(const QDateTime &ended)
{
    m_job->state = m_state = TransferJob::Done;
    m_ended = ended;
    m_done = m_job->total;
}

void Transfer::cancel()
{
    m_job->cancel();
    if (!waiting())
        return;
    m_state = TransferJob::Cancelled;
    emit ended();
}

void Transfer::open() const
{
    const QStringList files = paths();
    if (files.size() == 1)
        openWithDesktop(QUrl::fromLocalFile(files.first()));
    else if (!files.isEmpty())
        openWithDesktop(QUrl::fromLocalFile(QFileInfo(files.first()).absolutePath()));
}

void Transfer::showInFolder() const { showInFileManager(incoming() ? entries() : paths()); }

// --- all transfers of a phone -----------------------------------------------------------------------------

Transfers::Transfers(Phone *phone) : Feature(phone)
{
    m_timer.setInterval(100);
    connect(&m_timer, &QTimer::timeout, this, [this] {
        for (QObject *object : std::as_const(m_list))
            static_cast<Transfer *>(object)->refresh();
        emit progressed();
        if (!running()) {
            m_timer.stop();
            emit changed();
        }
    });
    m_newsTimer.setSingleShot(true);
    connect(&m_newsTimer, &QTimer::timeout, this, [this] { say({}); });
    m_flush.setSingleShot(true);
    connect(&m_flush, &QTimer::timeout, this, &Transfers::flush);
    m_hourly.setInterval(std::chrono::minutes(20));
    connect(&m_hourly, &QTimer::timeout, this, &Transfers::expire);
    m_hourly.start();
    loadHistory();
    load();
}

// --- what is already over ---------------------------------------------------------------------------------------

QString Transfers::historyFile() const { return m_services.settings->folder() + QStringLiteral("/transfers-%1.json").arg(m_phone->hexId()); }

void Transfers::loadHistory()
{
    QFile file(historyFile());
    if (!file.open(QIODevice::ReadOnly))
        return;
    for (const QJsonValue value : QJsonDocument::fromJson(file.readAll()).array()) {
        const auto job = std::make_shared<TransferJob>();
        job->names = {value[QStringLiteral("title")].toString()};
        job->incoming = value[QStringLiteral("incoming")].toBool();
        job->total = value[QStringLiteral("size")].toInteger();
        job->paths = value[QStringLiteral("paths")].toVariant().toStringList();
        job->entries = value[QStringLiteral("entries")].toVariant().toStringList();
        // what has been deleted meanwhile cannot be opened any more
        if (job->paths.isEmpty() || !QFileInfo::exists(job->paths.first()))
            continue;
        add(job)->restore(QDateTime::fromMSecsSinceEpoch(value[QStringLiteral("time")].toInteger()));
    }
}

void Transfers::saveHistory() const
{
    QJsonArray list;
    for (qsizetype i = m_list.size() - 1; i >= 0; --i) {
        const auto *transfer = static_cast<const Transfer *>(m_list[i]);
        // texts and links are nobody's business
        if (transfer->state() != QLatin1String("done") || !transfer->files())
            continue;
        list.append(QJsonObject{{QStringLiteral("title"), transfer->title()}, {QStringLiteral("incoming"), transfer->incoming()}, {QStringLiteral("size"), transfer->total()},
                                {QStringLiteral("time"), transfer->end().toMSecsSinceEpoch()}, {QStringLiteral("paths"), QJsonArray::fromStringList(transfer->paths().mid(0, 50))},
                                {QStringLiteral("entries"), QJsonArray::fromStringList(transfer->entries().mid(0, 50))}});
    }
    if (list.isEmpty()) {
        QFile::remove(historyFile());
        return;
    }
    QDir().mkpath(m_services.settings->folder());
    writePrivate(historyFile(), QJsonDocument(list).toJson(QJsonDocument::Compact));
}

// --- what waits until the phone is back -------------------------------------------------------------------------

namespace {
constexpr int kMostWaiting = 200;
constexpr int kMostTries = 5;
}  // namespace

QString Transfers::file() const { return m_services.settings->folder() + QStringLiteral("/waiting-%1.json").arg(m_phone->hexId()); }

bool Transfers::mayWait() const
{
    return m_services.settings->value(QStringLiteral("waitFor")).toInt() != 0
        && std::ranges::count_if(m_list, [](const QObject *object) { return static_cast<const Transfer *>(object)->waiting(); }) < kMostWaiting;
}

void Transfers::connected()
{
    // the phone first says who it is and what it can do
    m_flush.start(700);
}

void Transfers::flush()
{
    expire();
    if (!m_phone->connected())
        return;
    // files one after the other, the oldest first
    bool busy = std::ranges::any_of(m_list, [](const QObject *object) {
        const auto *transfer = static_cast<const Transfer *>(object);
        return transfer->running() && !transfer->incoming();
    });
    for (qsizetype i = m_list.size() - 1; i >= 0; --i) {
        auto *transfer = static_cast<Transfer *>(m_list[i]);
        if (!transfer->waiting())
            continue;
        const std::shared_ptr<TransferJob> &job = transfer->job();
        if (!job->body.isEmpty()) {
            m_phone->send(job->body[QStringLiteral("type")].toString(), job->body, job->blob);
            transfer->begin(TransferJob::Running);
            job->finish(TransferJob::Done);
        } else if (!busy) {
            busy = true;
            start(transfer);
        }
    }
    m_timer.start();
    emit changed();
}

void Transfers::start(Transfer *transfer)
{
    const std::shared_ptr<TransferJob> &job = transfer->job();
    QList<QUrl> urls;
    for (const QString &source : std::as_const(job->sources))
        urls += QUrl::fromLocalFile(source);
    const QList<LocalFile> files = localFiles(urls);
    transfer->begin(TransferJob::Running);
    job->names.clear();
    job->paths.clear();
    job->total = 0;
    job->done = 0;
    job->lost = false;
    ++job->tries;
    for (const LocalFile &file : files) {
        job->names += file.name;
        job->paths += file.path;
        job->total += file.size;
    }
    m_timer.start();
    if (job->since > 0)
        save();
    if (files.isEmpty()) {
        job->names = {QFileInfo(job->sources.value(0)).fileName()};
        return job->finish(TransferJob::Failed, tr("It is not there any more"));
    }
    m_services.channel->openStream(
        m_phone->id(),
        [files, job](SecureSocket &socket) {
            if (job->attach(&socket))
                sendAll(files, socket, *job);
        },
        [job] { job->lose(QCoreApplication::translate("Transfer", "The phone did not answer")); });
}

void Transfers::wait(Transfer *transfer)
{
    const std::shared_ptr<TransferJob> &job = transfer->job();
    job->whom = m_phone->name();
    transfer->begin(TransferJob::Waiting);
    save();
    emit changed();
    Notifier::Note note{.id = QStringLiteral("waiting-") + m_phone->hexId(),
                        .title = tr("%1 is not there").arg(m_phone->name()),
                        .body = tr("%1 is sent as soon as it is back").arg(transfer->title()),
                        .actions = {{QStringLiteral("cancel"), tr("Do not send")}},
                        .transient = true};
    note.activated = [transfer = QPointer(transfer)](const QString &, const QString &) {
        if (transfer && transfer->waiting())
            transfer->cancel();
    };
    m_services.notifier->show(note);
}

bool Transfers::sendMessage(const QString &title, const QString &type, QJsonObject body, const QByteArray &blob)
{
    if (m_phone->connected()) {
        send(type, body, blob);
        return true;
    }
    if (!mayWait()) {
        m_services.warn(tr("Nothing was sent"), tr("%1 is not connected").arg(m_phone->name()));
        return false;
    }
    if (type == QLatin1String("clipboard")) {
        // only what was copied last is of any use
        for (QObject *object : QObjectList(m_list)) {
            if (auto *old = static_cast<Transfer *>(object); old->waiting() && old->job()->body[QStringLiteral("type")].toString() == type)
                drop(old);
        }
    }
    const auto job = std::make_shared<TransferJob>();
    body[QStringLiteral("type")] = type;
    job->names = {title.simplified().left(120)};
    job->body = body;
    job->blob = blob;
    job->since = QDateTime::currentMSecsSinceEpoch();
    wait(add(job));
    return true;
}

void Transfers::drop(Transfer *transfer)
{
    m_list.removeOne(transfer);
    transfer->deleteLater();
    save();
    emit changed();
}

void Transfers::expire()
{
    const int hours = m_services.settings->value(QStringLiteral("waitFor")).toInt();
    if (hours < 0)
        return;
    const qint64 oldest = QDateTime::currentMSecsSinceEpoch() - hours * qint64(3'600'000);
    for (QObject *object : QObjectList(m_list)) {
        auto *transfer = static_cast<Transfer *>(object);
        if (!transfer->waiting() || transfer->job()->since >= oldest)
            continue;
        m_services.notifier->show({.id = noteOf(transfer), .title = tr("%1 was not sent").arg(transfer->title()), .body = tr("%1 was not there in time").arg(m_phone->name())});
        drop(transfer);
    }
}

void Transfers::load()
{
    QFile file(this->file());
    if (!file.open(QIODevice::ReadOnly))
        return;
    for (const QJsonValue value : QJsonDocument::fromJson(file.readAll()).array()) {
        const auto job = std::make_shared<TransferJob>();
        job->names = {value[QStringLiteral("title")].toString()};
        job->sources = value[QStringLiteral("files")].toVariant().toStringList();
        job->body = value[QStringLiteral("body")].toObject();
        job->blob = QByteArray::fromBase64(value[QStringLiteral("blob")].toString().toLatin1());
        job->since = value[QStringLiteral("since")].toInteger();
        job->tries = value[QStringLiteral("tries")].toInt();
        job->whom = m_phone->name();
        if (job->sources.isEmpty() == job->body.isEmpty())
            continue;
        add(job)->begin(TransferJob::Waiting);
    }
    // some of it may be too old by now
    m_flush.start(1500);
}

void Transfers::save() const
{
    QJsonArray list;
    for (qsizetype i = m_list.size() - 1; i >= 0; --i) {
        const auto *transfer = static_cast<const Transfer *>(m_list[i]);
        const std::shared_ptr<TransferJob> &job = transfer->job();
        if (job->since == 0 || (!transfer->waiting() && !transfer->running()))
            continue;
        QJsonObject entry{{QStringLiteral("title"), transfer->title()}, {QStringLiteral("since"), job->since}, {QStringLiteral("tries"), job->tries}};
        if (job->body.isEmpty())
            entry[QStringLiteral("files")] = QJsonArray::fromStringList(job->sources);
        else
            entry[QStringLiteral("body")] = job->body;
        if (!job->blob.isEmpty())
            entry[QStringLiteral("blob")] = QString::fromLatin1(job->blob.toBase64());
        list.append(entry);
    }
    if (list.isEmpty()) {
        QFile::remove(file());
        return;
    }
    QDir().mkpath(m_services.settings->folder());
    writePrivate(file(), QJsonDocument(list).toJson(QJsonDocument::Compact));
}

void Transfers::forget()
{
    QFile::remove(file());
    QFile::remove(historyFile());
}

// --- photos and scans the phone is asked for ------------------------------------------------------------------

void Transfers::ask(const QString &what)
{
    if (!m_phone->connected())
        return;
    m_wanted.setRemainingTime(std::chrono::minutes(30));
    send(QStringLiteral("ask-picture"), {{QStringLiteral("what"), what}});
}

bool Transfers::received(const Message &message)
{
    if (message.type() != QLatin1String("picture-asked"))
        return false;
    const QString how = message.text("how");
    if (how == QLatin1String("open"))
        say(tr("The camera is open on %1").arg(m_phone->name()));
    else if (how == QLatin1String("waiting"))
        say(tr("Tap the notification on %1 to open its camera").arg(m_phone->name()));
    else
        say(tr("Asking for the camera is switched off on %1").arg(m_phone->name()));
    return true;
}

void Transfers::say(const QString &news)
{
    if (!news.isEmpty())
        m_newsTimer.start(news.contains(m_phone->name()) ? 12000 : 8000);
    if (news == m_news)
        return;
    m_news = news;
    emit newsChanged();
}

QByteArray asPng(const QString &picture)
{
    QImageReader reader(picture);
    reader.setAutoTransform(true);  // many phones leave the picture lying and only say which side is up
    QImage image = reader.read();
    if (std::max(image.width(), image.height()) > 2560)
        image = image.scaled(2560, 2560, Qt::KeepAspectRatio, Qt::SmoothTransformation);
    QByteArray png;
    QBuffer buffer(&png);
    if (!image.isNull())
        image.save(&buffer, "PNG", 80);
    return png;
}

void Transfers::copyPicture(const QString &path)
{
    QThreadPool::globalInstance()->start([self = QPointer(this), path] {
        const QByteArray png = asPng(path);
        if (png.isEmpty())
            return;
        QMetaObject::invokeMethod(qApp, [self, path, png] {
            if (!self)
                return;
            self->m_services.copyFile(path, png);
            self->say(tr("The photo is on the clipboard"));
        });
    });
}

double Transfers::progress() const
{
    qint64 done = 0;
    qint64 total = 0;
    for (const QObject *object : m_list) {
        if (const auto *transfer = static_cast<const Transfer *>(object); transfer->running()) {
            done += transfer->done();
            total += transfer->total();
        }
    }
    return total > 0 ? double(done) / double(total) : 0;
}

bool Transfers::running() const
{
    return std::ranges::any_of(m_list, [](const QObject *object) { return static_cast<const Transfer *>(object)->running(); });
}

void Transfers::sendFiles(const QList<QUrl> &urls)
{
    const QList<LocalFile> files = localFiles(urls);
    if (urls.isEmpty())
        return;
    if (files.isEmpty())
        return m_services.warn(tr("Nothing was sent"), tr("There are no files in it"));
    if (!m_phone->connected() && !mayWait())
        return m_services.warn(tr("Nothing was sent"), tr("%1 is not connected").arg(m_phone->name()));
    const auto job = std::make_shared<TransferJob>();
    for (const LocalFile &file : files)
        job->names += file.name;
    for (const QUrl &url : urls)
        job->sources += QFileInfo(url.toLocalFile()).absoluteFilePath();
    if (mayWait())
        job->since = QDateTime::currentMSecsSinceEpoch();
    Transfer *transfer = add(job);
    if (!m_phone->connected())
        return wait(transfer);
    start(transfer);
}

void Transfers::chooseFiles()
{
    auto *dialog = new QFileDialog(nullptr, tr("Send files to %1").arg(m_phone->name()), QDir::homePath());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::accepted, this, [this, dialog] { sendFiles(dialog->selectedUrls()); });
    openDialog(dialog);
}

void Transfers::chooseFolder()
{
    auto *dialog = new QFileDialog(nullptr, tr("Send a folder to %1").arg(m_phone->name()), QDir::homePath());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::Directory);
    connect(dialog, &QFileDialog::accepted, this, [this, dialog] { sendFiles(dialog->selectedUrls()); });
    openDialog(dialog);
}

void Transfers::clear()
{
    for (QObject *object : std::exchange(m_list, {})) {
        if (const auto *transfer = static_cast<Transfer *>(object); transfer->running() || transfer->waiting())
            m_list.append(object);
        else
            object->deleteLater();
    }
    saveHistory();
    emit changed();
}

void Transfers::receiveFiles(const Message &request, SecureSocket &socket, const std::shared_ptr<TransferJob> &job, const QString &folder)
{
    if (!job->attach(&socket))
        return;
    const auto refuse = [&](const QString &reason) {
        socket.writeMessage({{{QStringLiteral("ok"), false}, {QStringLiteral("error"), reason}}, {}});
        job->finish(TransferJob::Failed, reason);
    };
    if (!QDir().mkpath(folder))
        return refuse(QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder));
    if (QStorageInfo(folder).bytesAvailable() < job->total)
        return refuse(QCoreApplication::translate("Transfer", "There is not enough space on the PC"));

    // the connection was lost the first time: what has arrived by then does not need to be there twice
    const bool again = request.body[QStringLiteral("again")].toBool();
    QHash<QString, QString> folders;  // a folder that exists already gets a new name, once for all its files
    for (const QJsonValue value : request.body[QStringLiteral("files")].toArray()) {
        const QJsonObject entry = value.toObject();
        QString name = harmless(entry[QStringLiteral("name")].toString());
        if (const qsizetype slash = name.indexOf(u'/'); slash > 0) {
            const QString top = name.left(slash);
            if (!folders.contains(top))
                folders[top] = again ? top : freeName(folder, top);
            name = folders[top] + name.mid(slash);
            QDir().mkpath(QFileInfo(folder + u'/' + name).path());
        }
        const QString known = folder + u'/' + name;
        if (again || !name.contains(u'/'))
            name = freeName(folder, name);
        const QString path = folder + u'/' + name;
        QFile file(path + QStringLiteral(".part"));
        if (!file.open(QIODevice::WriteOnly))
            return refuse(QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder));
        qint64 left = entry[QStringLiteral("size")].toInteger();
        bool arrived = true;
        bool written = true;
        while (arrived && written && left > 0) {
            socket.expect(true);
            const auto piece = socket.read();
            socket.expect(false);
            const auto size = piece ? static_cast<qint64>(piece->size()) : 0;
            arrived = size > 0 && size <= left;
            written = !arrived || file.write(reinterpret_cast<const char *>(piece->data()), size) == size;
            if (arrived && written) {
                left -= size;
                job->done += size;
            }
        }
        written = written && file.flush();
        if (const qint64 time = entry[QStringLiteral("time")].toInteger(); time > 0)
            file.setFileTime(QDateTime::fromMSecsSinceEpoch(time), QFileDevice::FileModificationTime);
        file.close();
        if (again && arrived && written && path != known && same(file.fileName(), known)) {
            file.remove();
            name = known.mid(folder.size() + 1);
        } else if (!arrived || !written || !file.rename(path)) {
            file.remove();
            if (!arrived)
                return job->lose(QCoreApplication::translate("Transfer", "The connection was lost"));
            return refuse(written ? QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder)
                                  : QCoreApplication::translate("Transfer", "There is not enough space on the PC"));
        }
        const std::scoped_lock lock(job->mutex);
        job->paths += folder + u'/' + name;
        if (const QString entry = folder + u'/' + name.section(u'/', 0, 0); !job->entries.contains(entry))
            job->entries += entry;
    }
    socket.writeMessage({{{QStringLiteral("ok"), true}}, {}});
    job->finish(TransferJob::Done);
}

Transfer *Transfers::add(std::shared_ptr<TransferJob> job)
{
    // the first try is no longer worth a word
    const auto first = std::ranges::find_if(m_list, [&](const QObject *object) {
        const auto &old = static_cast<const Transfer *>(object)->job();
        return job->again && old->incoming && old->lost && old->names == job->names;
    });
    if (first != m_list.end()) {
        auto *old = static_cast<Transfer *>(*first);
        m_services.notifier->close(noteOf(old));
        m_list.erase(first);
        old->deleteLater();
    }
    auto *transfer = new Transfer(std::move(job), this);
    connect(transfer, &Transfer::ended, this, [this, transfer] { announce(transfer); });
    m_list.prepend(transfer);
    for (qsizetype i = m_list.size() - 1; i > 0 && m_list.size() > 40; --i) {
        if (const auto *old = static_cast<Transfer *>(m_list[i]); !old->running() && !old->waiting())
            m_list.takeAt(i)->deleteLater();
    }
    m_timer.start();
    emit changed();
    return transfer;
}

void Transfers::announce(Transfer *transfer)
{
    if (const std::shared_ptr<TransferJob> &job = transfer->job(); job->since > 0) {
        if (transfer->state() == QLatin1String("failed") && job->lost && job->tries < kMostTries && mayWait()) {
            // it goes on as soon as the phone is back, perhaps in a moment
            m_flush.start(3000);
            return wait(transfer);
        }
        job->since = 0;
        // the next one that has waited
        m_flush.start(0);
        if (transfer->state() == QLatin1String("cancelled") && job->tries == 0)
            return drop(transfer);
        save();
    }
    if (transfer->state() == QLatin1String("failed")) {
        m_services.notifier->show({.id = noteOf(transfer), .title = tr("%1 was not transferred").arg(transfer->title()), .body = transfer->detail()});
        return;
    }
    if (transfer->state() != QLatin1String("done"))
        return;
    saveHistory();
    if (!transfer->incoming() || transfer->quiet())
        return;
    show(transfer, false);
    if (transfer->asked() && !m_wanted.hasExpired()) {
        m_wanted.setRemainingTime(0);
        say({});
        if (transfer->single() && !transfer->paths().first().endsWith(QLatin1String(".pdf")))
            copyPicture(transfer->paths().first());
    }
    if (m_services.settings->on("askWhereToSave"))
        saveAs(transfer);
}

// Says what has arrived and where it lies. `quiet` after it has been moved.
void Transfers::show(Transfer *transfer, bool quiet)
{
    const QStringList paths = transfer->paths();
    const QString folder = QFileInfo(transfer->entries().value(0)).path();
    Notifier::Note note{.id = noteOf(transfer),
                        .title = paths.size() == 1 || !transfer->folder().isEmpty() ? transfer->title() : tr("%n files received", nullptr, static_cast<int>(paths.size())),
                        .body = quiet ? tr("Saved in %1").arg(QDir(folder).dirName()) : tr("From %1, saved in %2").arg(m_phone->name(), QDir(folder).dirName()),
                        .actions = {{QStringLiteral("default"), tr("Open")}, {QStringLiteral("open"), tr("Open")}},
                        .transient = quiet};
    QString recent;
    if (!quiet) {
        note.actions.append({QStringLiteral("save"), tr("Save to…")});
        // the folder that was chosen last, so that a series of files does not need the dialog every time
        for (const QString &candidate : m_services.settings->list("recentFolders")) {
            if (recent.isEmpty() && candidate != folder && QFileInfo(candidate).isDir())
                recent = candidate;
        }
        if (!recent.isEmpty())
            note.actions.append({QStringLiteral("recent"), tr("Save to %1").arg(QDir(recent).dirName())});
    }
    note.actions.append({QStringLiteral("folder"), tr("Show in folder")});
    note.activated = [this, transfer = QPointer(transfer), recent](const QString &action, const QString &) {
        if (!transfer)
            return;
        if (action == QLatin1String("save"))
            saveAs(transfer);
        else if (action == QLatin1String("recent"))
            store(transfer, recent);
        else if (action == QLatin1String("folder") || !transfer->single())
            transfer->showInFolder();
        else
            transfer->open();
    };
    if (paths.size() == 1) {
        QImageReader reader(paths.first());
        reader.setAutoTransform(true);
        if (reader.canRead() && reader.size().isValid()) {
            reader.setScaledSize(reader.size().scaled(256, 256, Qt::KeepAspectRatio));
            note.image = reader.read();
        }
    }
    m_services.notifier->show(note);
}

void Transfers::saveAs(Transfer *transfer)
{
    if (!transfer || transfer->entries().isEmpty())
        return;
    const QString now = QFileInfo(transfer->entries().first()).path();
    const QString start = m_services.settings->list("recentFolders").value(0, now);
    auto *dialog = new QFileDialog(nullptr, tr("Save %1 to").arg(transfer->title()), QFileInfo(start).isDir() ? start : now);
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    if (transfer->single()) {
        // one file can get another name at the same time
        dialog->setAcceptMode(QFileDialog::AcceptSave);
        dialog->setFileMode(QFileDialog::AnyFile);
        // nothing is ever overwritten, and the file itself may be in this folder already
        dialog->setOption(QFileDialog::DontConfirmOverwrite);
        dialog->selectFile(QFileInfo(transfer->entries().first()).fileName());
    } else {
        dialog->setFileMode(QFileDialog::Directory);
    }
    connect(dialog, &QFileDialog::fileSelected, this, [this, transfer = QPointer(transfer)](const QString &target) {
        if (transfer)
            store(transfer, target);
    });
    openDialog(dialog);
}

void Transfers::remember(const QString &folder)
{
    QStringList folders = m_services.settings->list("recentFolders");
    folders.removeAll(folder);
    folders.prepend(folder);
    m_services.settings->set(QStringLiteral("recentFolders"), QStringList(folders.mid(0, 4)));
}

void Transfers::store(Transfer *transfer, const QString &target)
{
    const QStringList entries = transfer->entries();
    if (entries.isEmpty())
        return;
    const bool renamed = transfer->single() && !QFileInfo(target).isDir();
    const QString folder = renamed ? QFileInfo(target).path() : target;
    remember(folder);
    if (target == entries.first() || (!renamed && QFileInfo(entries.first()).path() == folder))
        return;
    const QString name = renamed ? QFileInfo(target).fileName() : QString();
    // to another disk this takes a while
    QThreadPool::globalInstance()->start([self = QPointer(this), transfer = QPointer(transfer), entries, paths = transfer->paths(), folder, name] {
        QStringList newEntries;
        QStringList newPaths = paths;
        QString failed;
        for (const QString &entry : entries) {
            const QString place = folder + u'/' + freeName(folder, name.isEmpty() ? QFileInfo(entry).fileName() : name);
            if (!moveEntry(entry, place)) {
                failed = QFileInfo(entry).fileName();
                newEntries += entry;
                continue;
            }
            newEntries += place;
            for (QString &path : newPaths) {
                if (path == entry || path.startsWith(entry + u'/'))
                    path = place + path.mid(entry.size());
            }
        }
        QMetaObject::invokeMethod(qApp, [self, transfer, newEntries, newPaths, failed, folder] {
            if (!self || !transfer)
                return;
            transfer->moved(newPaths, newEntries);
            self->saveHistory();
            if (failed.isEmpty())
                self->show(transfer, true);
            else
                self->m_services.notifier->show({.id = noteOf(transfer), .title = tr("%1 could not be saved there").arg(failed),
                                                 .body = tr("The folder %1 cannot be written. The file is still where it was.").arg(folder)});
        });
    });
}

// --- small helpers ----------------------------------------------------------------------------------------

QList<LocalFile> localFiles(const QList<QUrl> &urls)
{
    QList<LocalFile> files;
    const auto take = [&files](const QFileInfo &info, const QString &name) {
        files.append({info.absoluteFilePath(), name, info.size(), info.lastModified().toMSecsSinceEpoch()});
    };
    for (const QUrl &url : urls) {
        const QFileInfo info(url.toLocalFile());
        if (info.isFile()) {
            take(info, info.fileName());
        } else if (info.isDir()) {
            const QDir above = info.dir();
            QDirIterator below(info.absoluteFilePath(), QDir::Files | QDir::Hidden, QDirIterator::Subdirectories);
            while (below.hasNext()) {
                below.next();
                take(below.fileInfo(), above.relativeFilePath(below.filePath()));
            }
        }
    }
    return files;
}

QString harmless(const QString &name)
{
    QStringList parts;
    for (QString part : name.split(u'/', Qt::SkipEmptyParts)) {
        part.remove(QChar(0));
        while (part.toUtf8().size() > 240)
            part.remove(part.size() / 2, 1);
        if (part != QLatin1String(".") && part != QLatin1String(".."))
            parts += part;
    }
    return parts.isEmpty() ? QStringLiteral("file") : parts.join(u'/');
}

QString freeName(const QString &folder, const QString &name)
{
    const QDir dir(folder);
    return freeName(name, [&dir](const QString &candidate) { return dir.exists(candidate) || dir.exists(candidate + QStringLiteral(".part")); });
}

QString freeName(const QString &name, const std::function<bool(const QString &)> &taken)
{
    if (!taken(name))
        return name;
    const QFileInfo info(name);
    QString suffix = info.suffix();
    if (info.fileName().endsWith(QLatin1String(".tar.") + suffix))
        suffix.prepend(QStringLiteral("tar."));
    const QString end = suffix.isEmpty() || info.baseName().isEmpty() ? QString() : u'.' + suffix;
    const QString base = name.chopped(end.size());
    for (int i = 2;; ++i) {
        const QString next = QStringLiteral("%1 (%2)%3").arg(base).arg(i).arg(end);
        if (!taken(next))
            return next;
    }
}

std::function<void(const QString &)> pretendToOpen;

void openWithDesktop(const QUrl &url)
{
    if (pretendToOpen)
        return pretendToOpen(QStringLiteral("open ") + url.toString());
    // Qt asks the portal, and that asks the user which program it should be, even if there is one for this kind of file
    if (QProcess::startDetached(QStringLiteral("xdg-open"), {QString::fromLatin1(url.toEncoded())}))
        return;
    QDesktopServices::openUrl(url);
}

static void askFileManager(const QString &method, const QStringList &urls, const QUrl &otherwise)
{
    QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.FileManager1"), QStringLiteral("/org/freedesktop/FileManager1"),
                                                       QStringLiteral("org.freedesktop.FileManager1"), method);
    call << urls << qEnvironmentVariable("XDG_ACTIVATION_TOKEN");
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call, 5000));
    QObject::connect(watcher, &QDBusPendingCallWatcher::finished, watcher, [watcher, otherwise] {
        if (watcher->isError())
            openWithDesktop(otherwise);
        watcher->deleteLater();
    });
}

void showInFileManager(const QStringList &paths)
{
    if (paths.isEmpty())
        return;
    if (pretendToOpen)
        return pretendToOpen(QStringLiteral("show ") + paths.join(u' '));
    QStringList urls;
    for (const QString &path : paths)
        urls += QUrl::fromLocalFile(path).toString(QUrl::FullyEncoded);
    askFileManager(QStringLiteral("ShowItems"), urls, QUrl::fromLocalFile(QFileInfo(paths.first()).absolutePath()));
}

void openInFileManager(const QUrl &folder)
{
    if (pretendToOpen)
        return pretendToOpen(QStringLiteral("folder ") + folder.toString(QUrl::FullyEncoded));
    askFileManager(QStringLiteral("ShowFolders"), {folder.toString(QUrl::FullyEncoded)}, folder);
}

QString sizeText(qint64 bytes) { return QLocale().formattedDataSize(bytes, 1, QLocale::DataSizeSIFormat); }

}  // namespace symbolon
