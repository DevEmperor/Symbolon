#include "foldersync.h"

#include "dialogs.h"
#include "notifier.h"
#include "texts.h"
#include "transfers.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QJsonArray>
#include <QStandardPaths>
#include <QUuid>

#include <algorithm>

namespace symbolon {

namespace {
constexpr int kWatched = 400;  // folders of which the desktop says at once that something has changed
constexpr qint64 kSlowest = 600'000;

SyncRule::Way wayOf(const QString &way)
{
    return way == QLatin1String("pc") ? SyncRule::ToPc : way == QLatin1String("phone") ? SyncRule::ToPhone : SyncRule::Both;
}

// One lies in the other, or they are the same.
bool overlap(const QString &a, const QString &b, Qt::CaseSensitivity sensitivity)
{
    const QString one = a + u'/';
    const QString two = b + u'/';
    return one.startsWith(two, sensitivity) || two.startsWith(one, sensitivity);
}

QString tidy(QString path)
{
    // what people type or copy from an app
    if (path.startsWith(QLatin1String("/sdcard")))
        path.replace(0, 7, QStringLiteral("/storage/emulated/0"));
    path = QDir::cleanPath(path);
    return path;
}
}  // namespace

FolderSync::FolderSync(Phone *phone)
    : Feature(phone), m_disk(std::make_shared<PhoneDisk>(m_services.channel, phone->id())), m_lookDisk(std::make_shared<PhoneDisk>(m_services.channel, phone->id()))
{
    for (QThreadPool *pool : {&m_pool, &m_lookPool}) {
        pool->setMaxThreadCount(1);
        pool->setExpiryTimeout(10'000);
    }
    m_tick.setInterval(m_services.dryRun ? 100 : 1000);
    connect(&m_tick, &QTimer::timeout, this, &FolderSync::tick);
    connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("syncs"))
            emit changed();
    });
    connect(m_phone, &Phone::changed, this, &FolderSync::changed);
    connect(&m_watcher, &QFileSystemWatcher::directoryChanged, this, [this](const QString &folder) {
        for (const QVariant &value : rules()) {
            const QVariantMap rule = value.toMap();
            if (rule[QStringLiteral("every")].toInt() > 0 && overlap(folder, rule[QStringLiteral("local")].toString(), Qt::CaseSensitive))
                m_states[rule[QStringLiteral("id")].toString()].due = QDateTime::currentMSecsSinceEpoch() + (m_services.dryRun ? 100 : 3000);
        }
    });
}

FolderSync::~FolderSync()
{
    disconnected();
    m_pool.waitForDone();
    m_lookPool.waitForDone();
}

bool FolderSync::allowed() const
{
    return m_phone->connected() && m_phone->can().value(QStringLiteral("files"), QStringLiteral("yes")).toString() == QLatin1String("yes");
}

QVariantList FolderSync::rules() const { return m_services.settings->value(QStringLiteral("syncs")).toMap().value(m_phone->hexId()).toList(); }

void FolderSync::keep(const QVariantList &rules)
{
    QVariantMap all = m_services.settings->value(QStringLiteral("syncs")).toMap();
    if (rules.isEmpty())
        all.remove(m_phone->hexId());
    else
        all[m_phone->hexId()] = rules;
    m_services.settings->set(QStringLiteral("syncs"), all);
    watch();
}

QVariantMap FolderSync::rule(const QString &id) const
{
    for (const QVariant &value : rules()) {
        if (const QVariantMap rule = value.toMap(); rule[QStringLiteral("id")].toString() == id)
            return rule;
    }
    return {};
}

QString FolderSync::record(const QString &id) const { return m_services.settings->folder() + QStringLiteral("/sync-%1.json").arg(id); }

QString FolderSync::text(const QVariantMap &rule, const State &state) const
{
    const auto when = [&state] {
        const QString time = timeText(state.last);
        return QDateTime::fromMSecsSinceEpoch(state.last).date() == QDate::currentDate() ? tr("at %1").arg(time) : time.toLower();
    };
    if (state.running)
        return state.count > 0 ? tr("%1 of %2").arg(state.done + 1).arg(state.count) : tr("Comparing");
    if (!rule[QStringLiteral("on")].toBool())
        return tr("Paused");
    if (!m_phone->connected())
        return state.last > 0 ? tr("Waits for the phone, last compared %1").arg(when()) : tr("Waits for the phone");
    if (!allowed())
        return tr("The phone does not allow access to its files");
    if (state.due > 1 && m_phone->saveData())
        return tr("Waits until the phone is in the same Wi-Fi again");
    if (!state.result.error.isEmpty())
        return state.result.error;
    if (state.result.gone == QLatin1String("pc"))
        return tr("All %1 files are gone from the folder on this PC").arg(state.result.goneCount);
    if (state.result.gone == QLatin1String("phone"))
        return tr("All %1 files are gone from the folder on the phone").arg(state.result.goneCount);
    if (state.result.failed > 0)
        return state.result.failed == 1 ? tr("One file could not be copied") : tr("%1 files could not be copied").arg(state.result.failed);
    if (state.last > 0)
        return tr("Up to date, compared %1").arg(when());
    return rule[QStringLiteral("every")].toInt() > 0 ? tr("Begins in a moment") : tr("Not compared yet");
}

QVariantList FolderSync::list() const
{
    QVariantList list;
    for (const QVariant &value : rules()) {
        QVariantMap rule = value.toMap();
        const State state = m_states.value(rule[QStringLiteral("id")].toString());
        const bool said = !state.running && rule[QStringLiteral("on")].toBool() && allowed();
        rule[QStringLiteral("running")] = state.running;
        rule[QStringLiteral("done")] = state.done;
        rule[QStringLiteral("count")] = state.count;
        rule[QStringLiteral("text")] = text(rule, state);
        rule[QStringLiteral("wrong")] = said && (!state.result.error.isEmpty() || state.result.failed > 0 || !state.result.gone.isEmpty());
        rule[QStringLiteral("trouble")] = said && state.result.error.isEmpty() ? state.result.trouble : QString();
        rule[QStringLiteral("gone")] = said ? state.result.gone : QString();
        list += rule;
    }
    return list;
}

QVariantMap FolderSync::places()
{
    const auto at = [](QStandardPaths::StandardLocation place) { return QStandardPaths::writableLocation(place); };
    return {
        {QStringLiteral("home"), QDir::homePath()}, {QStringLiteral("pictures"), at(QStandardPaths::PicturesLocation)},
        {QStringLiteral("documents"), at(QStandardPaths::DocumentsLocation)}, {QStringLiteral("music"), at(QStandardPaths::MusicLocation)},
    };
}

QString FolderSync::problem(const QVariantMap &rule) const
{
    const QString local = QDir::cleanPath(rule[QStringLiteral("local")].toString());
    const QString remote = tidy(rule[QStringLiteral("remote")].toString());
    const auto way = wayOf(rule[QStringLiteral("way")].toString());
    if (rule[QStringLiteral("local")].toString().isEmpty() || rule[QStringLiteral("remote")].toString().isEmpty())
        return {};
    if (!local.startsWith(u'/') || local == QLatin1String("/") || local == QDir::homePath())
        return tr("Choose a folder inside of your home folder");
    if (!remote.startsWith(QLatin1String("/storage/")))
        return tr("Choose a folder in the storage of the phone");
    if (way != SyncRule::ToPc && remote.count(u'/') < 4)
        return tr("The whole storage of the phone can only be copied to this PC");
    for (const QVariant &value : rules()) {
        const QVariantMap other = value.toMap();
        if (other[QStringLiteral("id")] == rule[QStringLiteral("id")])
            continue;
        if (overlap(local, other[QStringLiteral("local")].toString(), Qt::CaseSensitive))
            return tr("This folder of the PC is synced already");
        if ((way != SyncRule::ToPc || wayOf(other[QStringLiteral("way")].toString()) != SyncRule::ToPc) && overlap(remote, other[QStringLiteral("remote")].toString(), Qt::CaseInsensitive))
            return tr("This folder of the phone is synced already");
    }
    return {};
}

void FolderSync::save(const QVariantMap &given)
{
    if (!problem(given).isEmpty() || given[QStringLiteral("local")].toString().isEmpty() || given[QStringLiteral("remote")].toString().isEmpty())
        return;
    QVariantMap rule;
    for (const char *key : {"way", "remove", "hidden", "leave", "every"})
        rule[QLatin1String(key)] = given[QLatin1String(key)];
    rule[QStringLiteral("local")] = QDir::cleanPath(given[QStringLiteral("local")].toString());
    rule[QStringLiteral("remote")] = tidy(given[QStringLiteral("remote")].toString());
    rule[QStringLiteral("on")] = true;
    QString id = given[QStringLiteral("id")].toString();
    QVariantList all = rules();
    const auto old = std::ranges::find_if(all, [&id](const QVariant &r) { return !id.isEmpty() && r.toMap()[QStringLiteral("id")].toString() == id; });
    if (old == all.end())
        id = QUuid::createUuid().toString(QUuid::Id128).left(12);
    rule[QStringLiteral("id")] = id;
    if (m_running == id)
        *m_stop = true;
    if (old == all.end())
        all += rule;
    else
        *old = rule;
    m_states[id].result = {};
    m_states[id].refusals.clear();
    keep(all);
    syncNow(id);
}

void FolderSync::remove(const QString &id)
{
    if (m_running == id)
        *m_stop = true;
    QVariantList all = rules();
    all.removeIf([&id](const QVariant &r) { return r.toMap()[QStringLiteral("id")].toString() == id; });
    m_states.remove(id);
    keep(all);
    // so that the same folders do not delete anything when they are chosen again one day
    m_pool.start([path = record(id)] { QFile::remove(path); });
}

void FolderSync::setOn(const QString &id, bool on)
{
    QVariantList all = rules();
    for (QVariant &value : all) {
        QVariantMap rule = value.toMap();
        if (rule[QStringLiteral("id")].toString() != id)
            continue;
        rule[QStringLiteral("on")] = on;
        value = rule;
    }
    if (!on && m_running == id)
        *m_stop = true;
    keep(all);
    if (on)
        syncNow(id);
}

void FolderSync::syncNow(const QString &id)
{
    State &state = m_states[id];
    state.due = 1;
    state.quiet = 0;
    state.refusals.clear();
    tick();
}

void FolderSync::deleteToo(const QString &id)
{
    m_states[id].sure = true;
    syncNow(id);
}

void FolderSync::bringBack(const QString &id)
{
    QFile::remove(record(id));
    m_states[id].result = {};
    syncNow(id);
}

void FolderSync::show(const QString &id) const { openInFileManager(QUrl::fromLocalFile(rule(id)[QStringLiteral("local")].toString())); }

void FolderSync::chooseLocal(const QString &from)
{
    auto *dialog = new QFileDialog(nullptr, tr("Folder on this PC"), from.isEmpty() ? QDir::homePath() : from);
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::Directory);
    connect(dialog, &QFileDialog::fileSelected, this, &FolderSync::localChosen);
    openDialog(dialog);
}

void FolderSync::forget()
{
    for (const QVariant &rule : rules())
        remove(rule.toMap()[QStringLiteral("id")].toString());
}

// --- the folders of the phone while one is chosen ---------------------------------------------------------------------

void FolderSync::lookAt(const QString &wanted)
{
    const QString path = tidy(wanted);
    m_look = {{QStringLiteral("path"), path}, {QStringLiteral("loading"), true}, {QStringLiteral("folders"), m_look[QStringLiteral("folders")]}, {QStringLiteral("trail"), m_look[QStringLiteral("trail")]}};
    emit lookChanged();
    m_lookPool.start([this, path, asked = ++m_looked, disk = m_lookDisk] {
        const QJsonObject roots = disk->ask({{QStringLiteral("op"), QStringLiteral("roots")}});
        const QJsonObject answer = path.isEmpty() ? roots : disk->ask({{QStringLiteral("op"), QStringLiteral("list")}, {QStringLiteral("path"), path}});
        QVariantList folders;
        QVariantList trail;
        for (const QJsonValue value : answer[QStringLiteral("entries")].toArray()) {
            const QJsonObject entry = value.toObject();
            if (entry[QStringLiteral("folder")].toBool())
                folders += QVariantMap{{QStringLiteral("name"), entry[QStringLiteral("name")].toString()}, {QStringLiteral("path"), entry[QStringLiteral("path")].toString()}};
        }
        std::ranges::sort(folders, [](const QVariant &a, const QVariant &b) {
            return a.toMap()[QStringLiteral("name")].toString().compare(b.toMap()[QStringLiteral("name")].toString(), Qt::CaseInsensitive) < 0;
        });
        for (const QJsonValue value : roots[QStringLiteral("entries")].toArray()) {
            const QJsonObject root = value.toObject();
            QString at = root[QStringLiteral("path")].toString();
            if (!overlap(path, at, Qt::CaseSensitive) || path.isEmpty())
                continue;
            trail += QVariantMap{{QStringLiteral("name"), root[QStringLiteral("name")].toString()}, {QStringLiteral("path"), at}};
            for (const QString &part : path.mid(at.size()).split(u'/', Qt::SkipEmptyParts)) {
                at += u'/' + part;
                trail += QVariantMap{{QStringLiteral("name"), part}, {QStringLiteral("path"), at}};
            }
        }
        const QString error = answer[QStringLiteral("ok")].toBool() ? QString() : answer[QStringLiteral("error")].toString();
        QMetaObject::invokeMethod(this, [this, asked, look = QVariantMap{
                                                           {QStringLiteral("path"), path}, {QStringLiteral("loading"), false}, {QStringLiteral("folders"), folders},
                                                           {QStringLiteral("trail"), trail}, {QStringLiteral("error"), error}}] {
            if (asked != m_looked)
                return;
            m_look = look;
            emit lookChanged();
        });
    });
}

void FolderSync::newFolder(const QString &name)
{
    const QString path = m_look[QStringLiteral("path")].toString() + u'/' + harmless(QString(name).replace(u'/', u' ').trimmed());
    m_lookPool.start([this, path, disk = m_lookDisk] {
        const QJsonObject answer = disk->ask({{QStringLiteral("op"), QStringLiteral("mkdir")}, {QStringLiteral("path"), path}});
        QMetaObject::invokeMethod(this, [this, path, answer] {
            if (answer[QStringLiteral("ok")].toBool()) {
                lookAt(path);
                return;
            }
            m_look[QStringLiteral("error")] = answer[QStringLiteral("error")].toString();
            emit lookChanged();
        });
    });
}

// --- when ---------------------------------------------------------------------------------------------------------------

void FolderSync::connected()
{
    // the first moment belongs to whoever has taken the phone into the hand
    for (const QVariant &value : rules()) {
        const QVariantMap rule = value.toMap();
        if (rule[QStringLiteral("every")].toInt() > 0)
            m_states[rule[QStringLiteral("id")].toString()].due = QDateTime::currentMSecsSinceEpoch() + (m_services.dryRun ? 200 : 10'000);
    }
    m_tick.start();
    watch();
}

void FolderSync::disconnected()
{
    m_tick.stop();
    if (m_stop)
        *m_stop = true;
    m_disk->close();
    m_lookDisk->close();
    ++m_looked;
}

bool FolderSync::received(const Message &message)
{
    // a new picture is worth a look, and others want to hear about it as well
    if (message.type() == QLatin1String("photos-changed")) {
        for (const QVariant &value : rules()) {
            const QVariantMap rule = value.toMap();
            if (rule[QStringLiteral("every")].toInt() > 0)
                m_states[rule[QStringLiteral("id")].toString()].due = QDateTime::currentMSecsSinceEpoch() + (m_services.dryRun ? 200 : 5000);
        }
    }
    return false;
}

void FolderSync::watch()
{
    if (const QStringList old = m_watcher.directories(); !old.isEmpty())
        m_watcher.removePaths(old);
    QStringList folders;
    for (const QVariant &value : rules()) {
        const QVariantMap rule = value.toMap();
        const QString local = rule[QStringLiteral("local")].toString();
        if (!rule[QStringLiteral("on")].toBool() || rule[QStringLiteral("way")] == QLatin1String("pc") || !QDir(local).exists())
            continue;
        folders += local;
        for (QDirIterator it(local, QDir::Dirs | QDir::NoDotAndDotDot | QDir::NoSymLinks, QDirIterator::Subdirectories); it.hasNext() && folders.size() < kWatched;)
            folders += it.next();
    }
    if (!folders.isEmpty())
        m_watcher.addPaths(folders);
}

void FolderSync::tick()
{
    if (m_stop || !allowed())
        return;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    for (const QVariant &value : rules()) {
        const QVariantMap rule = value.toMap();
        const qint64 due = m_states[rule[QStringLiteral("id")].toString()].due;
        // 1 is somebody who has asked for it
        if (due > 1 && m_phone->saveData())
            continue;
        if (rule[QStringLiteral("on")].toBool() && due > 0 && due <= now) {
            start(rule);
            return;
        }
    }
}

void FolderSync::start(const QVariantMap &rule)
{
    const QString id = rule[QStringLiteral("id")].toString();
    State &state = m_states[id];
    state.running = true;
    state.done = state.count = 0;
    state.due = 0;
    m_running = id;
    m_stop = std::make_shared<std::atomic<bool>>(false);
    emit changed();
    const SyncRule how{
        rule[QStringLiteral("local")].toString(), rule[QStringLiteral("remote")].toString(), wayOf(rule[QStringLiteral("way")].toString()),
        rule[QStringLiteral("remove")].toBool(), rule[QStringLiteral("hidden")].toBool(), rule[QStringLiteral("leave")].toString(),
    };
    m_pool.start([this, id, how, disk = m_disk, stop = m_stop, record = record(id), refusals = state.refusals, sure = std::exchange(state.sure, false)]() mutable {
        qint64 told = 0;
        const auto progress = [this, id, &told](int done, int count) {
            const qint64 now = QDateTime::currentMSecsSinceEpoch();
            if (now - told < 300)
                return;
            told = now;
            QMetaObject::invokeMethod(this, [this, id, done, count] {
                if (m_running != id)
                    return;
                m_states[id].done = done;
                m_states[id].count = count;
                emit changed();
            });
        };
        const auto trash = [this](const QString &path) {
            if (!m_services.dryRun)
                return QFile::moveToTrash(path);
            QMetaObject::invokeMethod(this, [this, path] { m_services.note(QStringLiteral("trash ") + path); });
            return QFile::remove(path);
        };
        const SyncResult result = Syncer(*disk, how, record, refusals, *stop, {progress, trash}).run(sure);
        QMetaObject::invokeMethod(this, [this, id, result, refusals] { finished(id, result, refusals); });
    });
}

void FolderSync::finished(const QString &id, SyncResult result, Syncer::Refusals refusals)
{
    m_stop.reset();
    m_running.clear();
    const QVariantMap how = rule(id);
    if (how.isEmpty()) {
        // it was removed in the meantime
        m_states.remove(id);
        m_pool.start([path = record(id)] { QFile::remove(path); });
        return;
    }
    State &state = m_states[id];
    state.running = false;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    const qint64 every = how[QStringLiteral("every")].toInt() * 1000LL;
    if (result.interrupted) {
        // another one may be waiting already
        if (state.due == 0 && every > 0)
            state.due = now + 5000;
        emit changed();
        return;
    }
    const bool something = result.copied > 0 || result.removed > 0;
    state.quiet = something ? 0 : state.quiet + 1;
    state.result = result;
    state.refusals = std::move(refusals);
    if (result.error.isEmpty())
        state.last = now;
    // slower and slower while nothing happens, which spares the battery of the phone
    if (every > 0 && state.due == 0)
        state.due = now + (state.quiet > 10 ? std::max(every, std::min(every * (state.quiet - 9), kSlowest)) : every);
    // the version that got another name has to get to the other side as well
    if (!result.twice.isEmpty() && how[QStringLiteral("way")] == QLatin1String("both"))
        state.due = now;
    if (something)
        watch();
    if (!result.twice.isEmpty())
        m_services.notifier->show({
            .id = QStringLiteral("sync-") + id,
            .title = result.twice.size() == 1 ? tr("Both versions of %1 were kept").arg(result.twice.first()) : tr("Both versions of %1 files were kept").arg(result.twice.size()),
            .body = tr("They were changed here and on %1 since the last time").arg(m_phone->name()),
            .actions = {{QStringLiteral("default"), tr("Show")}, {QStringLiteral("show"), tr("Show")}},
            .activated = [self = QPointer(this), id](const QString &, const QString &) {
                if (self)
                    self->show(id);
            },
        });
    emit changed();
}

}  // namespace symbolon
