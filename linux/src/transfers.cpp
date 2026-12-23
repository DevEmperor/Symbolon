#include "transfers.h"

#include "notifier.h"

#include <QCoreApplication>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDesktopServices>
#include <QDir>
#include <QDirIterator>
#include <QFileDialog>
#include <QFileInfo>
#include <QImageReader>
#include <QJsonArray>
#include <QLocale>
#include <QStorageInfo>

namespace symbolon {

namespace {
struct Outgoing {
    QString path;
    QString name;  // with the folders below the one that was chosen
    qint64 size;
    qint64 time;
};

View viewOf(const QByteArray &bytes, qint64 length)
{
    return {reinterpret_cast<const uint8_t *>(bytes.constData()), static_cast<size_t>(length)};
}

// Whatever the phone says, the file ends up below the folder.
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

void sendAll(const QList<Outgoing> &files, SecureSocket &socket, TransferJob &job)
{
    QJsonArray list;
    for (const Outgoing &file : files)
        list.append(QJsonObject{{QStringLiteral("name"), file.name}, {QStringLiteral("size"), file.size}, {QStringLiteral("time"), file.time}});
    if (!socket.writeMessage({{{QStringLiteral("kind"), QStringLiteral("files")}, {QStringLiteral("files"), list}}, {}}))
        return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "The connection was lost"));
    QByteArray piece(SecureSocket::kPiece, Qt::Uninitialized);
    for (const Outgoing &entry : files) {
        QFile file(entry.path);
        if (!file.open(QIODevice::ReadOnly))
            return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "%1 cannot be read").arg(entry.name));
        // exactly as much as announced, even if the file is growing at the moment
        for (qint64 left = entry.size; left > 0;) {
            const qint64 n = file.read(piece.data(), std::min<qint64>(left, piece.size()));
            if (n <= 0)
                return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "%1 cannot be read").arg(entry.name));
            if (!socket.write(viewOf(piece, n)))
                return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "The connection was lost"));
            left -= n;
            job.done += n;
        }
    }
    const auto answer = socket.readMessage();
    if (answer && answer->body[QStringLiteral("ok")].toBool())
        job.finish(TransferJob::Done);
    else
        job.finish(TransferJob::Failed, answer ? answer->text("error") : QCoreApplication::translate("Transfer", "The connection was lost"));
}
}  // namespace

// --- the shared part --------------------------------------------------------------------------------------

void TransferJob::cancel()
{
    const std::scoped_lock lock(mutex);
    int expected = Running;
    if (state.compare_exchange_strong(expected, Cancelled) && socket)
        socket->shutdown();
}

void TransferJob::finish(State end, const QString &reason)
{
    const std::scoped_lock lock(mutex);
    socket = nullptr;
    int expected = Running;
    if (state.compare_exchange_strong(expected, end))
        error = reason;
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
    return names.size() == 1 ? names.first().section(u'/', -1) : tr("%n files", nullptr, static_cast<int>(names.size()));
}

QString Transfer::state() const
{
    switch (m_state) {
    case TransferJob::Done: return QStringLiteral("done");
    case TransferJob::Failed: return QStringLiteral("failed");
    case TransferJob::Cancelled: return QStringLiteral("cancelled");
    default: return QStringLiteral("running");
    }
}

double Transfer::progress() const { return m_job->total > 0 ? double(m_done) / double(m_job->total) : m_state == TransferJob::Done; }

QString Transfer::detail() const
{
    switch (m_state) {
    case TransferJob::Done:
        return (incoming() ? tr("Received, %1") : tr("Sent, %1")).arg(sizeText(m_job->total)) + QStringLiteral(", ") + QLocale().toString(m_ended.time(), QLocale::ShortFormat);
    case TransferJob::Failed: {
        const std::scoped_lock lock(m_job->mutex);
        return m_job->error.isEmpty() ? tr("Did not work") : m_job->error;
    }
    case TransferJob::Cancelled:
        return tr("Cancelled");
    default:
        break;
    }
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

void Transfer::refresh()
{
    if (!running())
        return;
    const int state = m_job->state;
    m_done = m_job->done;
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

void Transfer::open() const
{
    const QStringList files = paths();
    if (files.size() == 1)
        openWithDesktop(QUrl::fromLocalFile(files.first()));
    else if (!files.isEmpty())
        openWithDesktop(QUrl::fromLocalFile(QFileInfo(files.first()).absolutePath()));
}

void Transfer::showInFolder() const { showInFileManager(paths()); }

// --- all transfers of a phone -----------------------------------------------------------------------------

Transfers::Transfers(Phone *phone) : Feature(phone)
{
    m_timer.setInterval(100);
    connect(&m_timer, &QTimer::timeout, this, [this] {
        for (QObject *object : std::as_const(m_list))
            static_cast<Transfer *>(object)->refresh();
        if (!running()) {
            m_timer.stop();
            emit changed();
        }
    });
}

bool Transfers::running() const
{
    return std::ranges::any_of(m_list, [](const QObject *object) { return static_cast<const Transfer *>(object)->running(); });
}

void Transfers::sendFiles(const QList<QUrl> &urls)
{
    QList<Outgoing> files;
    const auto job = std::make_shared<TransferJob>();
    const auto take = [&](const QFileInfo &info, const QString &name) {
        files.append({info.absoluteFilePath(), name, info.size(), info.lastModified().toMSecsSinceEpoch()});
        job->names += name;
        job->paths += info.absoluteFilePath();
        job->total += info.size();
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
    if (files.isEmpty() || !m_phone->connected())
        return;
    m_services.channel->openStream(
        m_phone->id(),
        [files, job](SecureSocket &socket) {
            if (job->attach(&socket))
                sendAll(files, socket, *job);
        },
        [job] { job->finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "The phone did not answer")); });
    add(job);
}

void Transfers::chooseFiles()
{
    auto *dialog = new QFileDialog(nullptr, tr("Send files to %1").arg(m_phone->name()), QDir::homePath());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::accepted, this, [this, dialog] { sendFiles(dialog->selectedUrls()); });
    dialog->open();
}

void Transfers::clear()
{
    for (QObject *object : std::exchange(m_list, {})) {
        if (static_cast<Transfer *>(object)->running())
            m_list.append(object);
        else
            object->deleteLater();
    }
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

    QHash<QString, QString> folders;  // a folder that exists already gets a new name, once for all its files
    for (const QJsonValue value : request.body[QStringLiteral("files")].toArray()) {
        const QJsonObject entry = value.toObject();
        QString name = harmless(entry[QStringLiteral("name")].toString());
        if (const qsizetype slash = name.indexOf(u'/'); slash > 0) {
            const QString top = name.left(slash);
            if (!folders.contains(top))
                folders[top] = freeName(folder, top);
            name = folders[top] + name.mid(slash);
            QDir().mkpath(QFileInfo(folder + u'/' + name).path());
        } else {
            name = freeName(folder, name);
        }
        const QString path = folder + u'/' + name;
        QFile file(path + QStringLiteral(".part"));
        if (!file.open(QIODevice::WriteOnly))
            return refuse(QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder));
        qint64 left = entry[QStringLiteral("size")].toInteger();
        bool good = true;
        while (good && left > 0) {
            const auto piece = socket.read();
            good = piece && !piece->empty() && static_cast<qint64>(piece->size()) <= left
                && file.write(reinterpret_cast<const char *>(piece->data()), static_cast<qint64>(piece->size())) == static_cast<qint64>(piece->size());
            if (good) {
                left -= static_cast<qint64>(piece->size());
                job->done += static_cast<qint64>(piece->size());
            }
        }
        const qint64 time = entry[QStringLiteral("time")].toInteger();
        if (good && file.flush() && time > 0)
            file.setFileTime(QDateTime::fromMSecsSinceEpoch(time), QFileDevice::FileModificationTime);
        file.close();
        if (!good || !file.rename(path)) {
            file.remove();
            return job->finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "The connection was lost"));
        }
        const std::scoped_lock lock(job->mutex);
        job->paths += path;
    }
    socket.writeMessage({{{QStringLiteral("ok"), true}}, {}});
    job->finish(TransferJob::Done);
}

void Transfers::add(std::shared_ptr<TransferJob> job)
{
    auto *transfer = new Transfer(std::move(job), this);
    connect(transfer, &Transfer::ended, this, [this, transfer] { announce(transfer); });
    m_list.prepend(transfer);
    while (m_list.size() > 40 && !static_cast<Transfer *>(m_list.last())->running())
        m_list.takeLast()->deleteLater();
    m_timer.start();
    emit changed();
}

void Transfers::announce(const Transfer *transfer)
{
    const QString id = QStringLiteral("transfer-%1").arg(quintptr(transfer));
    if (transfer->state() == QLatin1String("failed")) {
        m_services.notifier->show({.id = id, .title = tr("%1 was not transferred").arg(transfer->title()), .body = transfer->detail()});
        return;
    }
    if (!transfer->incoming() || transfer->state() != QLatin1String("done"))
        return;
    const QStringList paths = transfer->paths();
    Notifier::Note note{.id = id,
                        .title = paths.size() == 1 ? transfer->title() : tr("%n files received", nullptr, static_cast<int>(paths.size())),
                        .body = tr("From %1, saved in %2").arg(m_phone->name(), QFileInfo(paths.value(0)).dir().dirName()),
                        .actions = {{QStringLiteral("default"), tr("Open")}, {QStringLiteral("open"), tr("Open")}, {QStringLiteral("folder"), tr("Show in folder")}},
                        .activated = [paths](const QString &action, const QString &) {
                            if (action == QLatin1String("folder") || paths.size() != 1)
                                showInFileManager(paths);
                            else
                                openWithDesktop(QUrl::fromLocalFile(paths.first()));
                        }};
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

// --- small helpers ----------------------------------------------------------------------------------------

QString freeName(const QString &folder, const QString &name)
{
    const QDir dir(folder);
    if (!dir.exists(name) && !dir.exists(name + QStringLiteral(".part")))
        return name;
    const QFileInfo info(name);
    QString suffix = info.suffix();
    if (info.fileName().endsWith(QLatin1String(".tar.") + suffix))
        suffix.prepend(QStringLiteral("tar."));
    const QString end = suffix.isEmpty() || info.baseName().isEmpty() ? QString() : u'.' + suffix;
    const QString base = name.chopped(end.size());
    for (int i = 2;; ++i) {
        const QString next = QStringLiteral("%1 (%2)%3").arg(base).arg(i).arg(end);
        if (!dir.exists(next) && !dir.exists(next + QStringLiteral(".part")))
            return next;
    }
}

void openWithDesktop(const QUrl &url) { QDesktopServices::openUrl(url); }

void showInFileManager(const QStringList &paths)
{
    if (paths.isEmpty())
        return;
    QStringList urls;
    for (const QString &path : paths)
        urls += QUrl::fromLocalFile(path).toString(QUrl::FullyEncoded);
    QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.FileManager1"), QStringLiteral("/org/freedesktop/FileManager1"),
                                                       QStringLiteral("org.freedesktop.FileManager1"), QStringLiteral("ShowItems"));
    call << urls << qEnvironmentVariable("XDG_ACTIVATION_TOKEN");
    auto *watcher = new QDBusPendingCallWatcher(QDBusConnection::sessionBus().asyncCall(call, 5000));
    QObject::connect(watcher, &QDBusPendingCallWatcher::finished, watcher, [watcher, folder = QFileInfo(paths.first()).absolutePath()] {
        if (watcher->isError())
            openWithDesktop(QUrl::fromLocalFile(folder));
        watcher->deleteLater();
    });
}

QString sizeText(qint64 bytes) { return QLocale().formattedDataSize(bytes, 1, QLocale::DataSizeSIFormat); }

}  // namespace symbolon
