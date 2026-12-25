#include "phonefiles.h"

#include "dav.h"
#include "dialogs.h"
#include "dolphin.h"
#include "programs.h"
#include "texts.h"
#include "transfers.h"

#include <QCollator>
#include <QCoreApplication>
#include <QDir>
#include <QFileInfo>
#include <QJsonArray>
#include <QMimeDatabase>
#include <QPointer>
#include <QProcess>
#include <QQuickTextureFactory>
#include <QStandardPaths>
#include <QStorageInfo>

#include <algorithm>

namespace symbolon {

namespace {
std::mutex thumbMutex;
QHash<QString, std::pair<std::weak_ptr<PhoneDisk>, std::weak_ptr<PhoneDisk>>> thumbDisks;  // for small and for large pictures

QJsonObject question(const char *op, const QString &path) { return {{QStringLiteral("op"), QLatin1StringView(op)}, {QStringLiteral("path"), path}}; }

struct Remote {
    QString path;
    QString name;  // with the folders below the one that was chosen
    qint64 size;
    qint64 time;
};

// Everything in a folder of the phone. Returns the reason if something cannot be read.
QString collect(PhoneDisk &disk, const QJsonObject &entry, const QString &name, QList<Remote> &files, const TransferJob &job, int depth = 0)
{
    if (job.state != TransferJob::Running)
        return {};
    const QString path = entry[QStringLiteral("path")].toString();
    if (!entry[QStringLiteral("folder")].toBool()) {
        files.append({path, name, entry[QStringLiteral("size")].toInteger(), entry[QStringLiteral("time")].toInteger()});
        return {};
    }
    if (depth > 40)
        return {};
    QJsonObject list = question("list", path);
    list[QStringLiteral("hidden")] = true;
    const QJsonObject answer = disk.ask(list);
    if (!answer[QStringLiteral("ok")].toBool())
        return answer[QStringLiteral("error")].toString();
    for (const QJsonValue child : answer[QStringLiteral("entries")].toArray()) {
        if (const QString error = collect(disk, child.toObject(), name + u'/' + child[QStringLiteral("name")].toString(), files, job, depth + 1); !error.isEmpty())
            return error;
    }
    return {};
}

void download(PhoneDisk &disk, const QList<Remote> &files, const QString &folder, TransferJob &job)
{
    if (!QDir().mkpath(folder))
        return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder));
    if (QStorageInfo(folder).bytesAvailable() < job.total)
        return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "There is not enough space on the PC"));
    QHash<QString, QString> tops;
    for (const Remote &entry : files) {
        if (job.state != TransferJob::Running)
            return;
        const QString wanted = harmless(entry.name);
        const QString top = wanted.section(u'/', 0, 0);
        if (!tops.contains(top) || !wanted.contains(u'/'))
            tops[top] = freeName(folder, top);
        const QString path = folder + u'/' + tops[top] + wanted.mid(top.size());
        const QString error = disk.save(entry.path, path, entry.time, [&job](qint64 length) {
            job.done += length;
            return job.state == TransferJob::Running;
        });
        if (!error.isEmpty())
            return job.finish(TransferJob::Failed, error);
        const std::scoped_lock lock(job.mutex);
        job.paths += path;
        if (const QString first = folder + u'/' + tops[top]; !job.entries.contains(first))
            job.entries += first;
    }
    job.finish(TransferJob::Done);
}

void uploadTo(PhoneDisk &disk, const QList<LocalFile> &files, const QString &folder, TransferJob &job)
{
    // cancelled while it was waiting for its turn
    if (job.state != TransferJob::Running)
        return;
    const QJsonObject there = disk.ask({{QStringLiteral("op"), QStringLiteral("list")}, {QStringLiteral("path"), folder}, {QStringLiteral("hidden"), true}});
    if (!there[QStringLiteral("ok")].toBool())
        return job.finish(TransferJob::Failed, there[QStringLiteral("error")].toString());
    QStringList names;
    for (const QJsonValue entry : there[QStringLiteral("entries")].toArray())
        names += entry[QStringLiteral("name")].toString();
    QHash<QString, QString> tops;
    QStringList made;
    QByteArray piece(SecureSocket::kPiece, Qt::Uninitialized);
    for (const LocalFile &entry : files) {
        if (job.state != TransferJob::Running)
            return;
        const QString top = entry.name.section(u'/', 0, 0);
        if (!tops.contains(top) || !entry.name.contains(u'/')) {
            tops[top] = freeName(top, [&names](const QString &name) { return names.contains(name, Qt::CaseInsensitive); });
            names += tops[top];
        }
        const QString name = tops[top] + entry.name.mid(top.size());
        for (qsizetype slash = name.indexOf(u'/'); slash > 0; slash = name.indexOf(u'/', slash + 1)) {
            const QString below = folder + u'/' + name.left(slash);
            if (made.contains(below))
                continue;
            made += below;
            disk.ask(question("mkdir", below));
        }
        QFile file(entry.path);
        if (!file.open(QIODevice::ReadOnly))
            return job.finish(TransferJob::Failed, QCoreApplication::translate("Transfer", "%1 cannot be read").arg(entry.name));
        qint64 left = entry.size;
        const QString error = disk.write(folder + u'/' + name, entry.size, entry.time, [&]() -> QByteArray {
            const qint64 n = job.state == TransferJob::Running ? file.read(piece.data(), std::min<qint64>(left, piece.size())) : 0;
            if (n <= 0)
                return {};
            left -= n;
            job.done += n;
            return piece.first(n);
        });
        if (!error.isEmpty())
            return job.finish(TransferJob::Failed, error);
    }
    job.finish(TransferJob::Done);
}

bool isPicture(const QString &name)
{
    static const QStringList kinds = {
        QStringLiteral("jpg"), QStringLiteral("jpeg"), QStringLiteral("png"), QStringLiteral("webp"), QStringLiteral("gif"), QStringLiteral("heic"), QStringLiteral("heif"),
        QStringLiteral("bmp"), QStringLiteral("avif"), QStringLiteral("mp4"), QStringLiteral("mkv"), QStringLiteral("webm"), QStringLiteral("3gp"), QStringLiteral("mov"),
    };
    return kinds.contains(name.section(u'.', -1).toLower());
}
}  // namespace

PhoneFiles::PhoneFiles(Phone *phone)
    : Feature(phone), m_disk(std::make_shared<PhoneDisk>(m_services.channel, phone->id())), m_thumbs(std::make_shared<PhoneDisk>(m_services.channel, phone->id())),
      m_pictures(std::make_shared<PhoneDisk>(m_services.channel, phone->id()))
{
    m_pool.setMaxThreadCount(1);
    m_transferPool.setMaxThreadCount(2);
    // threads that have nothing to do go away again
    m_pool.setExpiryTimeout(10'000);
    m_transferPool.setExpiryTimeout(10'000);
    const std::scoped_lock lock(thumbMutex);
    thumbDisks[phone->hexId()] = {m_thumbs, m_pictures};
}

PhoneFiles::~PhoneFiles()
{
    disconnected();
    m_pool.clear();
    m_transferPool.clear();
    for (QObject *object : m_phone->transfers()->list())
        static_cast<Transfer *>(object)->job()->cancel();  // what waits for the phone goes on waiting the next time
    m_pool.waitForDone();
    m_transferPool.waitForDone();
}

std::shared_ptr<PhoneDisk> PhoneFiles::thumbDisk(const QString &phone, bool large)
{
    const std::scoped_lock lock(thumbMutex);
    const auto disks = thumbDisks.value(phone);
    return (large ? disks.second : disks.first).lock();
}

void PhoneFiles::disconnected()
{
    m_disk->close();
    m_thumbs->close();
    m_pictures->close();
}

void PhoneFiles::work(std::function<void()> task)
{
    ++m_loading;
    emit loadingChanged();
    m_pool.start([this, task = std::move(task)] {
        task();
        QMetaObject::invokeMethod(this, [this] {
            --m_loading;
            emit loadingChanged();
        });
    });
}

void PhoneFiles::begin()
{
    if (!m_phone->connected())
        return;
    if (m_places.isEmpty()) {
        work([this, disk = m_disk] {
            const QJsonObject answer = disk->ask(question("roots", {}));
            QMetaObject::invokeMethod(this, [this, answer] {
                m_places.clear();
                for (const QJsonValue value : answer[QStringLiteral("entries")].toArray()) {
                    m_places.append(QVariantMap{
                        {QStringLiteral("name"), value[QStringLiteral("name")].toString()}, {QStringLiteral("path"), value[QStringLiteral("path")].toString()},
                        {QStringLiteral("free"), tr("%1 free").arg(sizeText(value[QStringLiteral("free")].toInteger()))},
                    });
                }
                emit placesChanged();
                if (m_places.isEmpty()) {
                    m_error = answer[QStringLiteral("error")].toString();
                    emit changed();
                } else if (m_path.isEmpty()) {
                    open(m_places.first().toMap()[QStringLiteral("path")].toString());
                }
            });
        });
    } else {
        refresh();
    }
}

QString PhoneFiles::thumb(const QString &phone, const QString &path)
{
    return QStringLiteral("image://phone/%1/%2").arg(phone, QString::fromLatin1(QUrl::toPercentEncoding(path)));
}

void PhoneFiles::open(const QString &path) { show(path); }
void PhoneFiles::refresh() { show(m_path); }

void PhoneFiles::show(const QString &path)
{
    const int number = ++m_shown;
    if (path != m_path) {
        m_path = path;
        m_entries.clear();
        m_error.clear();
        emit changed();
    }
    work([this, disk = m_disk, path, number, phone = m_phone->hexId()] {
        const QJsonObject answer = disk->ask(question("list", path));
        QList<QJsonObject> found;
        for (const QJsonValue value : answer[QStringLiteral("entries")].toArray())
            found.append(value.toObject());
        QCollator order;
        order.setNumericMode(true);
        order.setCaseSensitivity(Qt::CaseInsensitive);
        std::ranges::sort(found, [&order](const QJsonObject &a, const QJsonObject &b) {
            const bool folderA = a[QStringLiteral("folder")].toBool();
            const bool folderB = b[QStringLiteral("folder")].toBool();
            return folderA != folderB ? folderA : order.compare(a[QStringLiteral("name")].toString(), b[QStringLiteral("name")].toString()) < 0;
        });
        QVariantList entries;
        for (const QJsonObject &entry : std::as_const(found)) {
            const QString name = entry[QStringLiteral("name")].toString();
            const QString file = entry[QStringLiteral("path")].toString();
            const bool folder = entry[QStringLiteral("folder")].toBool();
            entries.append(QVariantMap{
                {QStringLiteral("name"), name}, {QStringLiteral("path"), file}, {QStringLiteral("folder"), folder},
                {QStringLiteral("size"), folder ? QString() : sizeText(entry[QStringLiteral("size")].toInteger())},
                {QStringLiteral("time"), timeText(entry[QStringLiteral("time")].toInteger())},
                {QStringLiteral("thumb"), !folder && isPicture(name) ? thumb(phone, file) : QString()},
            });
        }
        const QString error = answer[QStringLiteral("ok")].toBool() ? QString() : answer[QStringLiteral("error")].toString();
        QMetaObject::invokeMethod(this, [this, entries, error, number] {
            if (number != m_shown || (entries == m_entries && error == m_error))
                return;
            m_entries = entries;
            m_error = error;
            emit changed();
        });
    });
}

QVariantList PhoneFiles::trail() const
{
    QVariantList trail;
    for (const QVariant &value : m_places) {
        const QVariantMap place = value.toMap();
        const QString root = place[QStringLiteral("path")].toString();
        if (m_path != root && !m_path.startsWith(root + u'/'))
            continue;
        trail.append(QVariantMap{{QStringLiteral("name"), place[QStringLiteral("name")]}, {QStringLiteral("path"), root}});
        QString path = root;
        for (const QString &part : m_path.mid(root.size()).split(u'/', Qt::SkipEmptyParts)) {
            path += u'/' + part;
            trail.append(QVariantMap{{QStringLiteral("name"), part}, {QStringLiteral("path"), path}});
        }
        break;
    }
    return trail;
}

void PhoneFiles::change(const QJsonObject &body)
{
    work([this, disk = m_disk, body] {
        const QJsonObject answer = disk->ask(body);
        QMetaObject::invokeMethod(this, [this, answer] {
            if (!answer[QStringLiteral("ok")].toBool())
                m_services.warn(tr("That did not work"), answer[QStringLiteral("error")].toString());
        });
    });
}

void PhoneFiles::newFolder(const QString &name)
{
    if (m_path.isEmpty() || name.trimmed().isEmpty() || name.contains(u'/'))
        return;
    change(question("mkdir", m_path + u'/' + name.trimmed()));
    refresh();
}

void PhoneFiles::rename(const QString &path, const QString &name)
{
    const QString to = path.section(u'/', 0, -2) + u'/' + name.trimmed();
    if (name.trimmed().isEmpty() || name.contains(u'/') || to == path)
        return;
    QJsonObject body = question("move", path);
    body[QStringLiteral("to")] = to;
    change(body);
    refresh();
}

void PhoneFiles::remove(const QStringList &paths)
{
    for (const QString &path : paths)
        change(question("delete", path));
    refresh();
}

void PhoneFiles::fetch(const QStringList &paths) { get(paths, m_services.settings->downloadFolder(), false); }

Transfer *PhoneFiles::fetchInto(const QStringList &paths, const QString &folder) { return get(paths, folder, false); }

void PhoneFiles::fetchTo(const QStringList &paths)
{
    auto *dialog = new QFileDialog(nullptr, tr("Save on this PC"), m_services.settings->downloadFolder());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::Directory);
    connect(dialog, &QFileDialog::fileSelected, this, [this, paths](const QString &folder) { get(paths, folder, false); });
    openDialog(dialog);
}

void PhoneFiles::openFile(const QString &path)
{
    borrow(path, [](const QString &copy) { openWithDesktop(QUrl::fromLocalFile(copy)); });
}

void PhoneFiles::play(const QString &path)
{
    const QString kind = QMimeDatabase().mimeTypeForFile(path, QMimeDatabase::MatchExtension).name();
    if ((!kind.startsWith(QLatin1String("video/")) && !kind.startsWith(QLatin1String("audio/"))) || !m_phone->connected())
        return openFile(path);
    work([this, disk = m_disk, path, kind] {
        // the server knows the storage by its name, not by where Android keeps it
        QString served;
        for (const QJsonValue root : disk->ask(question("roots", {}))[QStringLiteral("entries")].toArray()) {
            if (const QString place = root[QStringLiteral("path")].toString(); path.startsWith(place + u'/'))
                served = root[QStringLiteral("name")].toString() + path.sliced(place.size());
        }
        QMetaObject::invokeMethod(this, [this, path, kind, served] {
            QUrl address = served.isEmpty() ? QUrl() : serve(served);
            if (!address.isValid())
                return openFile(path);
            address.setScheme(QStringLiteral("http"));
            address.setPath(address.path().chopped(1));
            if (m_services.dryRun)
                return m_services.note(QStringLiteral("play ") + address.toString(QUrl::FullyEncoded));
            // the player that the desktop has for it, if it takes addresses
            auto *asked = new QProcess(this);
            connect(asked, &QProcess::errorOccurred, this, [this, asked, path](QProcess::ProcessError error) {
                if (error != QProcess::FailedToStart)
                    return;  // it ends as well
                asked->deleteLater();
                openFile(path);
            });
            connect(asked, &QProcess::finished, this, [this, asked, path, address] {
                asked->deleteLater();
                const QStringList words = programCommand(QString::fromUtf8(asked->readAllStandardOutput()).trimmed(), address);
                if (words.isEmpty() || !QProcess::startDetached(words.first(), words.sliced(1), QDir::homePath()))
                    openFile(path);
            });
            asked->start(QStringLiteral("xdg-mime"), {QStringLiteral("query"), QStringLiteral("default"), kind});
        });
    });
}

void PhoneFiles::borrow(const QString &path, std::function<void(const QString &)> done)
{
    // a folder of its own for every file, so that names do not get in each other's way
    const QDir opened(QStandardPaths::writableLocation(QStandardPaths::CacheLocation) + QStringLiteral("/opened"));
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    for (const QString &old : opened.entryList(QDir::Dirs | QDir::NoDotAndDotDot)) {
        if (now - old.toLongLong() > 24 * 3600 * 1000)
            QDir(opened.filePath(old)).removeRecursively();
    }
    const Transfer *transfer = get({path}, opened.filePath(QString::number(now)), true);
    if (!transfer)
        return;
    connect(transfer, &Transfer::ended, this, [transfer, done = std::move(done)] {
        if (transfer->state() == QLatin1String("done") && !transfer->paths().isEmpty())
            done(transfer->paths().first());
    });
}

Transfer *PhoneFiles::get(const QStringList &paths, const QString &folder, bool borrowed)
{
    if (paths.isEmpty())
        return nullptr;
    if (!m_phone->connected()) {
        m_services.warn(tr("That did not work"), tr("%1 is not connected").arg(m_phone->name()));
        return nullptr;
    }
    const auto disk = std::make_shared<PhoneDisk>(m_services.channel, m_phone->id());
    const auto job = std::make_shared<TransferJob>();
    job->incoming = true;
    job->quiet = borrowed;
    job->stop = [disk] { disk->close(); };
    for (const QString &path : paths)
        job->names += path.section(u'/', -1);
    Transfer *transfer = m_phone->transfers()->add(job);
    m_transferPool.start([disk, job, paths, folder, borrowed] {
        QList<Remote> files;
        QString error;
        for (const QString &path : paths) {
            if (job->state != TransferJob::Running)
                return;
            const QJsonObject answer = disk->ask(question("stat", path));
            error = answer[QStringLiteral("ok")].toBool() ? collect(*disk, answer[QStringLiteral("entry")].toObject(), path.section(u'/', -1), files, *job)
                                                          : answer[QStringLiteral("error")].toString();
            if (!error.isEmpty())
                break;
        }
        qint64 total = 0;
        for (const Remote &file : std::as_const(files))
            total += file.size;
        job->total = total;
        if (error.isEmpty() && files.isEmpty())
            error = QCoreApplication::translate("Transfer", "There are no files in it");
        if (error.isEmpty())
            download(*disk, files, folder, *job);
        else
            job->finish(TransferJob::Failed, error);
        if (borrowed) {
            // it is only a copy; programs say so if somebody wants to change it
            const std::scoped_lock lock(job->mutex);
            for (const QString &path : std::as_const(job->paths))
                QFile::setPermissions(path, QFileDevice::ReadOwner);
        }
    });
    return transfer;
}

void PhoneFiles::chooseUpload()
{
    auto *dialog = new QFileDialog(nullptr, tr("Copy files to %1").arg(m_path.section(u'/', -1)), QDir::homePath());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    // the folder may be another one by the time the files are chosen
    connect(dialog, &QFileDialog::accepted, this, [this, dialog, folder = m_path] { uploadInto(dialog->selectedUrls(), folder); });
    openDialog(dialog);
}

QUrl PhoneFiles::serve(const QString &path)
{
    if (!m_dav)
        m_dav = std::make_unique<DavServer>(m_services.channel, m_phone->id(), nullptr);
    QUrl address = m_dav->address(path);
    if (address.isValid())
        // KDE has a name of its own for WebDAV
        address.setScheme(qEnvironmentVariable("XDG_CURRENT_DESKTOP").contains(QLatin1String("KDE")) ? QStringLiteral("webdav") : QStringLiteral("dav"));
    return address;
}

void PhoneFiles::showInFileManager()
{
    // the server knows the storage by its name, not by where Android keeps it
    QString path;
    for (const QVariant &place : std::as_const(m_places)) {
        const QString root = place.toMap()[QStringLiteral("path")].toString();
        if ((m_path + u'/').startsWith(root + u'/'))
            path = place.toMap()[QStringLiteral("name")].toString() + m_path.sliced(root.size());
    }
    QUrl address;
    if (Dolphin::installed()) {
        address.setScheme(QStringLiteral("symbolon"));
        address.setHost(Dolphin::host(m_phone));
        address.setPath(u'/' + path);
    } else {
        address = serve(path);
    }
    if (address.isValid())
        openInFileManager(address);
}

void PhoneFiles::upload(const QList<QUrl> &urls) { uploadInto(urls, m_path); }

void PhoneFiles::uploadInto(const QList<QUrl> &urls, const QString &folder)
{
    const QList<LocalFile> files = localFiles(urls);
    if (urls.isEmpty() || folder.isEmpty())
        return;
    if (files.isEmpty())
        return m_services.warn(tr("Nothing was copied"), tr("There are no files in it"));
    if (!m_phone->connected())
        return m_services.warn(tr("Nothing was copied"), tr("%1 is not connected").arg(m_phone->name()));
    const auto disk = std::make_shared<PhoneDisk>(m_services.channel, m_phone->id());
    const auto job = std::make_shared<TransferJob>();
    job->stop = [disk] { disk->close(); };
    for (const LocalFile &file : files) {
        job->names += file.name;
        job->paths += file.path;
        job->total += file.size;
    }
    const Transfer *transfer = m_phone->transfers()->add(job);
    connect(transfer, &Transfer::ended, this, [this, folder] {
        if (m_path == folder)
            refresh();
    });
    m_transferPool.start([disk, files, folder, job] { uploadTo(*disk, files, folder, *job); });
}

// --- small pictures ---------------------------------------------------------------------------------------

namespace {
constexpr int kSmall = 512;  // up to this size, Android has them ready

class ThumbResponse : public QQuickImageResponse, public QRunnable {
public:
    ThumbResponse(const QString &id, int size) : m_phone(id.section(u'/', 0, 0)), m_path(QUrl::fromPercentEncoding(id.section(u'/', 1).toLatin1())), m_size(size)
    {
        setAutoDelete(false);
    }
    QQuickTextureFactory *textureFactory() const override { return QQuickTextureFactory::textureFactoryForImage(m_image); }
    QString errorString() const override { return m_image.isNull() ? QStringLiteral("no picture") : QString(); }
    // the picture has been scrolled away
    void cancel() override { m_cancelled = true; }

    void run() override
    {
        const auto disk = m_cancelled ? nullptr : PhoneFiles::thumbDisk(m_phone, m_size > kSmall);
        if (disk) {
            QByteArray picture;
            QJsonObject body = question("thumb", m_path);
            body[QStringLiteral("size")] = m_size;
            if (disk->ask(body, &picture)[QStringLiteral("ok")].toBool())
                m_image.loadFromData(picture);
        }
        emit finished();
    }

private:
    const QString m_phone;
    const QString m_path;
    const int m_size;
    std::atomic<bool> m_cancelled = false;
    QImage m_image;
};
}  // namespace

ThumbProvider::ThumbProvider()
{
    for (QThreadPool *pool : {&m_pool, &m_largePool}) {
        pool->setMaxThreadCount(1);
        pool->setExpiryTimeout(10'000);
    }
}

ThumbProvider::~ThumbProvider()
{
    for (QThreadPool *pool : {&m_pool, &m_largePool}) {
        pool->clear();
        pool->waitForDone();
    }
}

QQuickImageResponse *ThumbProvider::requestImageResponse(const QString &id, const QSize &size)
{
    const int wanted = size.width() > 0 ? std::clamp(size.width(), 64, 4096) : 256;
    auto *response = new ThumbResponse(id, wanted);
    (wanted > kSmall ? m_largePool : m_pool).start(response);
    return response;
}

}  // namespace symbolon
