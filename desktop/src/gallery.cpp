#include "gallery.h"

#include "notifier.h"
#include "phonefiles.h"
#include "texts.h"
#include "transfers.h"

#include <QBuffer>
#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QImage>
#include <QJsonArray>
#include <QLocale>
#include <QSet>
#include <QStandardPaths>
#include <QStorageInfo>

#include <algorithm>
#include <ranges>

namespace symbolon {

namespace {
constexpr int kPage = 300;
constexpr qint64 kKeepFree = 300'000'000;  // the disk of this PC is not filled to the last byte

QString lengthText(qint64 milliseconds)
{
    const qint64 seconds = (milliseconds + 500) / 1000;
    const QString rest = QStringLiteral("%1:%2").arg(seconds / 60 % 60).arg(seconds % 60, 2, 10, QLatin1Char('0'));
    return seconds < 3600 ? rest : QStringLiteral("%1:%2").arg(seconds / 3600).arg(rest.rightJustified(5, u'0'));
}

// What tells one picture from another. An edited one is another one.
QString lineOf(const QJsonObject &photo)
{
    return QStringLiteral("%1\t%2\t%3").arg(photo[QStringLiteral("time")].toInteger()).arg(photo[QStringLiteral("size")].toInteger()).arg(photo[QStringLiteral("path")].toString());
}

QSet<QString> linesOf(const QString &path)
{
    QFile file(path);
    QSet<QString> lines;
    if (file.open(QIODevice::ReadOnly)) {
        for (const QByteArray &line : file.readAll().split('\n'))
            lines += QString::fromUtf8(line);
    }
    return lines;
}
}  // namespace

Gallery::Gallery(Phone *phone)
    : Feature(phone), m_disk(std::make_shared<PhoneDisk>(m_services.channel, phone->id())), m_copyDisk(std::make_shared<PhoneDisk>(m_services.channel, phone->id()))
{
    for (QThreadPool *pool : {&m_pool, &m_copyPool}) {
        pool->setMaxThreadCount(1);
        pool->setExpiryTimeout(10'000);
    }
    m_copyTimer.setSingleShot(true);
    connect(&m_copyTimer, &QTimer::timeout, this, &Gallery::backUpNow);
    m_progress.setInterval(500);
    connect(&m_progress, &QTimer::timeout, this, &Gallery::backupChanged);
    connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("backups"))
            emit backupChanged();
    });
}

Gallery::~Gallery()
{
    disconnected();
    m_pool.clear();
    m_pool.waitForDone();
    m_copyPool.waitForDone();
}

bool Gallery::allowed() const { return m_phone->connected() && m_phone->can().value(QStringLiteral("files"), QStringLiteral("yes")).toString() == QLatin1String("yes"); }

void Gallery::connected()
{
    if (m_watched)
        refresh();
    // the first minute belongs to whoever has taken the phone into the hand
    if (backup().value(QStringLiteral("on")).toBool())
        m_copyTimer.start(m_services.dryRun ? 300 : 20'000);
}

void Gallery::disconnected()
{
    m_disk->close();
    if (m_copying)
        m_copying->stop = true;
    m_copyDisk->close();
    m_copyTimer.stop();
    m_loading = false;
    ++m_asked;
}

bool Gallery::received(const Message &message)
{
    if (message.type() != QLatin1String("photos-changed"))
        return false;
    // only if somebody has seen them before
    if (!m_latest.isEmpty())
        loadLatest();
    if (m_watched)
        refresh();
    if (const QJsonObject photo = message.body[QStringLiteral("new")].toObject(); !photo.isEmpty())
        announce(photo);
    if (backup().value(QStringLiteral("on")).toBool())
        m_copyTimer.start(m_services.dryRun ? 300 : 10'000);
    return true;
}

void Gallery::work(std::function<void()> task) { m_pool.start(std::move(task)); }

QVariantMap Gallery::describe(const QJsonObject &photo) const
{
    const QString path = photo[QStringLiteral("path")].toString();
    const qint64 at = photo[QStringLiteral("time")].toInteger();
    const QDateTime time = QDateTime::fromMSecsSinceEpoch(at);
    const bool video = photo[QStringLiteral("video")].toBool();
    return {
        {QStringLiteral("path"), path}, {QStringLiteral("name"), path.section(u'/', -1)}, {QStringLiteral("thumb"), PhoneFiles::thumb(m_phone->hexId(), path)},
        {QStringLiteral("video"), video}, {QStringLiteral("length"), video ? lengthText(photo[QStringLiteral("length")].toInteger()) : QString()},
        {QStringLiteral("day"), time.date() == QDate::currentDate() ? tr("Today") : timeText(at)}, {QStringLiteral("clock"), QLocale().toString(time.time(), QLocale::ShortFormat)},
        {QStringLiteral("size"), sizeText(photo[QStringLiteral("size")].toInteger())},
        {QStringLiteral("width"), photo[QStringLiteral("width")].toInt()}, {QStringLiteral("height"), photo[QStringLiteral("height")].toInt()},
    };
}

// --- the page ---------------------------------------------------------------------------------------------

void Gallery::watch(bool on)
{
    m_watched = on;
    if (on)
        refresh();
}

void Gallery::setShown(const QString &path)
{
    if (path == m_shown)
        return;
    m_shown = path;
    // whoever looks at one wants to go on to the next
    if (!path.isEmpty() && std::ranges::none_of(m_photos, [&path](const QVariant &photo) { return photo.toMap()[QStringLiteral("path")].toString() == path; }))
        choose({});
    emit shownChanged();
}

void Gallery::loadLatest()
{
    if (!allowed())
        return;
    work([this, disk = m_disk] {
        const QJsonObject answer = disk->ask({{QStringLiteral("op"), QStringLiteral("recent")}, {QStringLiteral("count"), 12}});
        QMetaObject::invokeMethod(this, [this, answer] {
            QVariantList latest;
            for (const QJsonValue photo : answer[QStringLiteral("entries")].toArray())
                latest.append(describe(photo.toObject()));
            if (latest == m_latest)
                return;
            m_latest = latest;
            emit latestChanged();
        });
    });
}

void Gallery::choose(const QString &album)
{
    if (album != m_album || !m_loaded) {
        m_album = album;
        m_photos.clear();
        m_more = false;
        m_loaded = false;
        emit changed();
    }
    load(0);
}

void Gallery::refresh()
{
    if (!allowed())
        return;
    work([this, disk = m_disk] {
        const QJsonObject answer = disk->ask({{QStringLiteral("op"), QStringLiteral("albums")}});
        QMetaObject::invokeMethod(this, [this, answer] {
            QVariantList albums;
            int all = 0;
            for (const QJsonValue album : answer[QStringLiteral("entries")].toArray()) {
                all += album[QStringLiteral("count")].toInt();
                albums.append(QVariantMap{
                    {QStringLiteral("id"), album[QStringLiteral("id")].toString()}, {QStringLiteral("name"), album[QStringLiteral("name")].toString()},
                    {QStringLiteral("count"), album[QStringLiteral("count")].toInt()}, {QStringLiteral("thumb"), PhoneFiles::thumb(m_phone->hexId(), album[QStringLiteral("cover")].toString())},
                });
            }
            if (albums.size() > 1)
                albums.prepend(QVariantMap{{QStringLiteral("id"), QString()}, {QStringLiteral("name"), tr("All")}, {QStringLiteral("count"), all},
                                           {QStringLiteral("thumb"), albums.first().toMap()[QStringLiteral("thumb")]}});
            if (albums == m_albums)
                return;
            m_albums = albums;
            emit albumsChanged();
        });
    });
    load(0);
}

void Gallery::loadMore()
{
    if (m_more && !m_loading)
        load(m_next);
}

void Gallery::load(int from)
{
    if (!allowed())
        return;
    m_loading = true;
    // what was loaded already is loaded again, so that the page does not become shorter
    const int count = from > 0 ? kPage : std::max<int>(kPage, static_cast<int>(std::min<qsizetype>(m_photos.size(), 1000)));
    work([this, disk = m_disk, number = ++m_asked, album = m_album, from, count] {
        const QJsonObject answer = disk->ask({{QStringLiteral("op"), QStringLiteral("photos")}, {QStringLiteral("album"), album}, {QStringLiteral("from"), from}, {QStringLiteral("count"), count}});
        QMetaObject::invokeMethod(this, [this, answer, number, from] {
            if (number != m_asked)
                return;
            QVariantList photos = from > 0 ? m_photos : QVariantList();
            for (const QJsonValue photo : answer[QStringLiteral("entries")].toArray())
                photos.append(describe(photo.toObject()));
            m_photos = photos;
            m_error = answer[QStringLiteral("ok")].toBool() ? QString() : answer[QStringLiteral("error")].toString();
            m_next = answer[QStringLiteral("next")].toInt();
            m_more = answer[QStringLiteral("more")].toBool();
            m_loading = false;
            m_loaded = true;
            emit changed();
        });
    });
}

// --- what is done with them -------------------------------------------------------------------------------

void Gallery::copy(const QString &path)
{
    m_phone->files()->borrow(path, [this](const QString &copy) {
        m_pool.start([this, copy] {
            // programs that take no JPEG, and those that take the file
            QImage image(copy);
            if (std::max(image.width(), image.height()) > 2560)
                image = image.scaled(2560, 2560, Qt::KeepAspectRatio, Qt::SmoothTransformation);
            QByteArray png;
            QBuffer buffer(&png);
            image.save(&buffer, "PNG", 80);
            QMetaObject::invokeMethod(this, [this, copy, png] { m_services.copyFile(copy, png); });
        });
    });
}

void Gallery::remove(const QStringList &paths)
{
    if (paths.isEmpty() || !allowed())
        return;
    m_photos.removeIf([&paths](const QVariant &photo) { return paths.contains(photo.toMap()[QStringLiteral("path")].toString()); });
    emit changed();
    work([this, disk = m_disk, paths] {
        QString error;
        // a few at a time, so that the answer does not take too long
        for (qsizetype i = 0; i < paths.size() && error.isEmpty(); i += 50) {
            const QJsonObject answer = disk->ask({{QStringLiteral("op"), QStringLiteral("trash")}, {QStringLiteral("paths"), QJsonArray::fromStringList(paths.mid(i, 50))}});
            if (!answer[QStringLiteral("ok")].toBool())
                error = answer[QStringLiteral("error")].toString();
        }
        QMetaObject::invokeMethod(this, [this, error] {
            if (!error.isEmpty())
                m_services.warn(tr("That did not work"), error);
            refresh();
            loadLatest();
        });
    });
}

void Gallery::move(const QStringList &paths)
{
    // only after every single one of them has arrived with its whole length
    if (const Transfer *transfer = m_phone->files()->fetchInto(paths, m_services.settings->downloadFolder())) {
        connect(transfer, &Transfer::ended, this, [this, transfer, paths] {
            if (transfer->state() == QLatin1String("done") && transfer->paths().size() == paths.size())
                remove(paths);
        });
    }
}

void Gallery::announce(const QJsonObject &photo)
{
    const bool screenshot = photo[QStringLiteral("screenshot")].toBool();
    const QString path = photo[QStringLiteral("path")].toString();
    if (screenshot && m_services.settings->on("copyScreenshots"))
        copy(path);
    if (!m_services.settings->on("showNewPhotos") || (m_services.quiet && m_services.quiet()))
        return;
    const bool video = photo[QStringLiteral("video")].toBool();
    work([this, disk = m_disk, path, screenshot, video] {
        QByteArray picture;
        disk->ask({{QStringLiteral("op"), QStringLiteral("thumb")}, {QStringLiteral("path"), path}, {QStringLiteral("size"), 512}}, &picture);
        QMetaObject::invokeMethod(this, [this, path, screenshot, video, image = QImage::fromData(picture)] {
            m_services.notifier->show({
                .id = QStringLiteral("photo-") + m_phone->hexId(),
                .title = screenshot ? tr("New screenshot") : video ? tr("New video") : tr("New photo"),
                .body = tr("On %1").arg(m_phone->name()),
                .image = image,
                .actions = {{QStringLiteral("default"), tr("Show")}, {QStringLiteral("save"), tr("Save on this PC")}, {QStringLiteral("copy"), tr("Copy")}},
                .activated =
                    [this, path](const QString &action, const QString &) {
                        if (action == QLatin1String("save"))
                            m_phone->files()->fetch({path});
                        else if (action == QLatin1String("copy"))
                            copy(path);
                        else {
                            m_services.showPage(m_phone, QStringLiteral("photos"));
                            setShown(path);
                        }
                    },
            });
        });
    });
}

// --- the copy on this PC ----------------------------------------------------------------------------------

QVariantMap Gallery::backup() const
{
    const QVariantMap saved = m_services.settings->value(QStringLiteral("backups")).toMap().value(m_phone->hexId()).toMap();
    const bool on = saved.value(QStringLiteral("on")).toBool();
    const bool running = m_copying != nullptr;
    const int done = running ? m_copying->done.load() : 0;
    const int count = running ? m_copying->count.load() : 0;
    const qint64 last = saved.value(QStringLiteral("last")).toLongLong();
    QString text;
    if (running)
        text = count < 0 ? tr("Looking for new photos") : tr("%1 of %2 saved").arg(done).arg(count);
    else if (!m_backupError.isEmpty())
        text = m_backupError;
    else if (last > 0)
        text = tr("Everything is saved, last checked %1").arg(QDateTime::fromMSecsSinceEpoch(last).date() == QDate::currentDate() ? tr("at %1").arg(timeText(last)) : timeText(last).toLower());
    else
        text = on ? tr("Begins when the phone is connected") : tr("New photos are copied to this PC by themselves");
    return {
        {QStringLiteral("on"), on}, {QStringLiteral("videos"), saved.value(QStringLiteral("videos"), true).toBool()}, {QStringLiteral("folder"), backupFolder()},
        {QStringLiteral("running"), running}, {QStringLiteral("done"), done}, {QStringLiteral("count"), std::max(count, 0)}, {QStringLiteral("text"), text},
    };
}

QString Gallery::backupFolder() const
{
    const QString chosen = m_services.settings->value(QStringLiteral("backups")).toMap().value(m_phone->hexId()).toMap().value(QStringLiteral("folder")).toString();
    if (!chosen.isEmpty())
        return chosen;
    return QStandardPaths::writableLocation(QStandardPaths::PicturesLocation) + u'/' + harmless(QString(m_phone->name()).replace(u'/', u' '));
}

QString Gallery::backupList() const { return m_services.settings->folder() + QStringLiteral("/backup-%1.txt").arg(m_phone->hexId()); }

void Gallery::setBackup(const QString &what, const QVariant &value)
{
    QVariantMap all = m_services.settings->value(QStringLiteral("backups")).toMap();
    QVariantMap mine = all.value(m_phone->hexId()).toMap();
    if (mine.value(what) == value)
        return;
    // it stays where it is when the phone gets another name
    if (what == QLatin1String("on") && value.toBool() && !mine.contains(QStringLiteral("folder")))
        mine[QStringLiteral("folder")] = backupFolder();
    mine[what] = value;
    all[m_phone->hexId()] = mine;
    m_services.settings->set(QStringLiteral("backups"), all);
    if (what == QLatin1String("on") && !value.toBool())
        pauseBackup();
    else if (what != QLatin1String("last") && mine.value(QStringLiteral("on")).toBool())
        backUpNow();
}

void Gallery::pauseBackup()
{
    m_copyTimer.stop();
    if (!m_copying)
        return;
    m_copying->stop = true;
    m_copyDisk->close();
}

void Gallery::chooseBackupFolder()
{
    auto *dialog = new QFileDialog(nullptr, tr("Folder for the photos"), backupFolder());
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::Directory);
    connect(dialog, &QFileDialog::fileSelected, this, [this](const QString &folder) { setBackup(QStringLiteral("folder"), folder); });
    dialog->open();
}

void Gallery::showBackupFolder() const { openWithDesktop(QUrl::fromLocalFile(backupFolder())); }

void Gallery::forgetBackup()
{
    pauseBackup();
    m_copyPool.waitForDone();
    QFile::remove(backupList());
    m_copyTimer.start(100);
}

void Gallery::backUpNow()
{
    if (!allowed())
        return;
    if (m_copying) {
        // it may have looked before the newest one was there
        m_copyTimer.start(5000);
        return;
    }
    const auto copying = m_copying = std::make_shared<Copying>();
    m_progress.start();
    emit backupChanged();
    const QVariantMap how = backup();
    m_copyPool.start([this, copying, disk = m_copyDisk, folder = how[QStringLiteral("folder")].toString(), videos = how[QStringLiteral("videos")].toBool(), list = backupList()] {
        QString error;
        QSet<QString> saved = linesOf(list);
        QList<QJsonObject> wanted;
        for (int from = 0; error.isEmpty() && !copying->stop;) {
            const QJsonObject answer = disk->ask({{QStringLiteral("op"), QStringLiteral("photos")}, {QStringLiteral("from"), from}, {QStringLiteral("count"), 1000}});
            if (!answer[QStringLiteral("ok")].toBool())
                error = answer[QStringLiteral("error")].toString();
            for (const QJsonValue value : answer[QStringLiteral("entries")].toArray()) {
                const QJsonObject photo = value.toObject();
                if ((videos || !photo[QStringLiteral("video")].toBool()) && !saved.contains(lineOf(photo)))
                    wanted.append(photo);
            }
            if (!answer[QStringLiteral("more")].toBool())
                break;
            from = answer[QStringLiteral("next")].toInt();
        }
        copying->count = static_cast<int>(wanted.size());
        QFile file(list);
        if (error.isEmpty() && !wanted.isEmpty() && !file.open(QIODevice::Append))
            error = file.errorString();
        int refused = 0;
        // the oldest first: whatever interrupts this, the folder has no gaps
        for (const QJsonObject &photo : std::views::reverse(wanted)) {
            if (copying->stop || !error.isEmpty())
                break;
            const QString path = photo[QStringLiteral("path")].toString();
            const qint64 time = photo[QStringLiteral("time")].toInteger();
            const qint64 size = photo[QStringLiteral("size")].toInteger();
            const QString place = folder + u'/' + QDateTime::fromMSecsSinceEpoch(time).toString(QStringLiteral("yyyy/MM"));
            const QString name = harmless(path.section(u'/', -1));
            // there from an earlier time, when nobody kept a list
            const QFileInfo there(place + u'/' + name);
            if (!there.exists() || there.size() != size) {
                if (!QDir().mkpath(place)) {
                    error = QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(place);
                    break;
                }
                if (QStorageInfo(place).bytesAvailable() < size + kKeepFree) {
                    error = QCoreApplication::translate("Transfer", "There is not enough space on the PC");
                    break;
                }
                const QString problem = disk->save(path, place + u'/' + freeName(place, name), time, [&copying](qint64) { return !copying->stop; });
                if (copying->stop)
                    break;
                if (!problem.isEmpty()) {
                    // one that was deleted in the meantime does not matter, but if nothing works any more, neither will the next one
                    if (++refused >= 3)
                        error = problem;
                    continue;
                }
                refused = 0;
            }
            file.write(lineOf(photo).toUtf8() + '\n');
            file.flush();
            ++copying->done;
        }
        QMetaObject::invokeMethod(this, [this, error, again = copying->stop.load()] { backedUp(error, again); });
    });
}

void Gallery::backedUp(const QString &error, bool interrupted)
{
    m_copying.reset();
    m_progress.stop();
    m_backupError = error;
    if (error.isEmpty() && !interrupted) {
        m_failed = 0;
        setBackup(QStringLiteral("last"), QDateTime::currentMSecsSinceEpoch());
    } else if (!interrupted && backup().value(QStringLiteral("on")).toBool() && m_phone->connected()) {
        // with longer and longer breaks
        m_copyTimer.start(std::min(60'000 << std::min(m_failed++, 5), 1'800'000));
    }
    emit backupChanged();
}

}  // namespace symbolon
