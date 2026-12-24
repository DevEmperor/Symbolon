#include "syncer.h"

#include "phonedisk.h"
#include "transfers.h"

#include <QCoreApplication>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QSaveFile>
#include <QStorageInfo>

#include <algorithm>
#include <filesystem>
#include <ranges>

namespace symbolon {

namespace {
constexpr qint64 kKeepFree = 300'000'000;  // the disk of this PC is not filled to the last byte
constexpr int kMeant = 5;                  // so many files at most may disappear at once without a question
const QString kPart = QStringLiteral(".symbolon-sync");

QString tr(const char *text) { return QCoreApplication::translate("Sync", text); }

// What a phone takes for the same name
QString keyOf(const QString &path) { return path.normalized(QString::NormalizationForm_C).toCaseFolded(); }

// Never of any use on the other side
const QString kNever = QStringLiteral(
    "*.part\n*.crdownload\n.symbolon-sync*\n.trashed-*\n.pending-*\n.thumbnails/\n.thumbdata*\n.Trash-*/\n.directory\n.DS_Store\nThumbs.db\ndesktop.ini\n~$*\n.~lock.*#\n");

// The name it gets when something else takes its place: "Notes (kept 2026-12-24 18.30).txt"
QString keptName(const QString &path)
{
    const qsizetype slash = path.lastIndexOf(u'/');
    const qsizetype dot = path.lastIndexOf(u'.');
    const QString mark = tr(" (kept %1)").arg(QDateTime::currentDateTime().toString(QStringLiteral("yyyy-MM-dd HH.mm")));
    return dot > slash + 1 ? path.left(dot) + mark + path.mid(dot) : path + mark;
}
}  // namespace

// --- what is left out -------------------------------------------------------------------------------------------------

LeaveOut::LeaveOut(const QString &patterns)
{
    for (QString line : patterns.split(u'\n')) {
        line = line.trimmed();
        if (line.isEmpty() || line.startsWith(u'#'))
            continue;
        Pattern pattern;
        pattern.keep = line.startsWith(u'!');
        if (pattern.keep)
            line.remove(0, 1);
        pattern.folder = line.endsWith(u'/');
        if (pattern.folder)
            line.chop(1);
        // with a slash it is a path, without one a name that may be anywhere
        const bool path = line.contains(u'/');
        if (line.startsWith(u'/'))
            line.remove(0, 1);
        QString expression = path ? QString() : QStringLiteral("(?:.*/)?");
        for (qsizetype i = 0; i < line.size(); ++i) {
            const QChar c = line[i];
            if (c == u'*' && line.mid(i, 3) == QLatin1String("**/")) {
                expression += QStringLiteral("(?:.*/)?");
                i += 2;
            } else if (c == u'*' && line.mid(i, 2) == QLatin1String("**")) {
                expression += QStringLiteral(".*");
                ++i;
            } else if (c == u'*') {
                expression += QStringLiteral("[^/]*");
            } else if (c == u'?') {
                expression += QStringLiteral("[^/]");
            } else if (const qsizetype end = c == u'[' ? line.indexOf(u']', i + 2) : -1; end > 0) {
                QString set = line.mid(i + 1, end - i - 1).replace(u'\\', QStringLiteral("\\\\"));
                if (set.startsWith(u'!'))
                    set[0] = u'^';
                expression += u'[' + set + u']';
                i = end;
            } else {
                expression += QRegularExpression::escape(QString(c));
            }
        }
        pattern.expression = QRegularExpression(QRegularExpression::anchoredPattern(expression), QRegularExpression::CaseInsensitiveOption | QRegularExpression::DotMatchesEverythingOption);
        if (!line.isEmpty() && pattern.expression.isValid())
            m_patterns += pattern;
    }
}

bool LeaveOut::matches(const QString &path) const
{
    // a folder that is left out takes everything in it with it
    for (qsizetype end = path.indexOf(u'/');; end = path.indexOf(u'/', end + 1)) {
        const QString part = end < 0 ? path : path.left(end);
        bool out = false;
        for (const Pattern &pattern : m_patterns) {
            if (pattern.keep == out && !(pattern.folder && end < 0) && pattern.expression.match(part).hasMatch())
                out = !pattern.keep;
        }
        if (out || end < 0)
            return out;
    }
}

// --- what is there ----------------------------------------------------------------------------------------------------

Syncer::Syncer(PhoneDisk &disk, SyncRule rule, QString record, Refusals &refusals, const std::atomic<bool> &stop, Hands hands)
    : m_disk(disk), m_rule(std::move(rule)), m_leave(kNever + m_rule.leave), m_record(std::move(record)), m_refusals(refusals), m_stop(stop), m_hands(std::move(hands))
{
}

void Syncer::add(Tree &tree, const File &file, const char *side)
{
    if (m_leave.matches(file.path))
        return;
    const QString key = keyOf(file.path);
    const auto other = tree.constFind(key);
    if (other == tree.constEnd()) {
        tree.insert(key, file);
        return;
    }
    ++m_result.failed;
    if (m_result.trouble.isEmpty())
        m_result.trouble = tr(side).arg(other->path, file.path);
    // always the same one of the two
    if (file.path < other->path)
        tree.insert(key, file);
}

bool Syncer::listHere(Tree &tree)
{
    QStringList open{QString()};
    while (!open.isEmpty()) {
        if (m_stop)
            return false;
        const QString folder = open.takeLast();
        const QDir dir(folder.isEmpty() ? m_rule.local : m_rule.local + u'/' + folder);
        if (!dir.isReadable()) {
            if (folder.isEmpty()) {
                m_result.error = dir.exists() ? tr("The folder on this PC cannot be read") : tr("The folder on this PC is not there");
                return false;
            }
            m_blind += keyOf(folder);
            continue;
        }
        QDir::Filters what = QDir::Files | QDir::Dirs | QDir::NoDotAndDotDot | QDir::NoSymLinks;
        if (m_rule.hidden)
            what |= QDir::Hidden;
        for (const QFileInfo &info : dir.entryInfoList(what)) {
            const QString path = folder.isEmpty() ? info.fileName() : folder + u'/' + info.fileName();
            if (info.isDir())
                open += path;
            else
                add(tree, {path, info.size(), info.lastModified().toMSecsSinceEpoch()}, QT_TRANSLATE_NOOP("Sync", "%1 and %2 on this PC are the same name for the phone"));
        }
    }
    return true;
}

bool Syncer::listThere(Tree &tree)
{
    for (int from = 0; !m_stop;) {
        const QJsonObject answer = m_disk.ask({
            {QStringLiteral("op"), QStringLiteral("tree")}, {QStringLiteral("path"), m_rule.remote}, {QStringLiteral("hidden"), m_rule.hidden},
            {QStringLiteral("from"), from}, {QStringLiteral("count"), 4000},
        });
        if (!answer[QStringLiteral("ok")].toBool()) {
            m_result.error = answer[QStringLiteral("missing")].toBool() ? tr("The folder on the phone is not there") : answer[QStringLiteral("error")].toString();
            return false;
        }
        for (const QJsonValue value : answer[QStringLiteral("blind")].toArray())
            m_blind += keyOf(value.toString());
        for (const QJsonValue value : answer[QStringLiteral("entries")].toArray()) {
            const QJsonObject entry = value.toObject();
            const File file{entry[QStringLiteral("name")].toString(), entry[QStringLiteral("size")].toInteger(), entry[QStringLiteral("time")].toInteger()};
            // whatever the phone says, it ends up below the folder
            if (file.there() && harmless(file.path) == file.path)
                add(tree, file, QT_TRANSLATE_NOOP("Sync", "%1 and %2 on the phone differ only in upper and lower case"));
        }
        if (!answer[QStringLiteral("more")].toBool())
            return true;
        from = answer[QStringLiteral("next")].toInt();
    }
    return false;
}

bool Syncer::blind(const QString &path) const
{
    return std::ranges::any_of(m_blind, [&path](const QString &folder) { return path.startsWith(folder + u'/'); });
}

// --- what was there the last time -------------------------------------------------------------------------------------

void Syncer::load()
{
    QFile file(m_record);
    if (!file.open(QIODevice::ReadOnly))
        return;
    const QJsonObject all = QJsonDocument::fromJson(file.readAll()).object();
    // for other folders it would mean nothing
    if (all[QStringLiteral("local")].toString() != m_rule.local || all[QStringLiteral("remote")].toString() != m_rule.remote)
        return;
    m_device = all[QStringLiteral("device")].toString();
    const QJsonObject files = all[QStringLiteral("files")].toObject();
    for (auto it = files.begin(); it != files.end(); ++it) {
        const QJsonArray f = it.value().toArray();
        m_known[it.key()] = {{f[0].toString(), f[1].toInteger(), f[2].toInteger()}, {f[3].toString(), f[4].toInteger(), f[5].toInteger()}};
    }
}

void Syncer::save()
{
    QJsonObject files;
    for (auto it = m_known.cbegin(); it != m_known.cend(); ++it)
        files[it.key()] = QJsonArray{it->here.path, it->here.size, it->here.time, it->there.path, it->there.size, it->there.time};
    QSaveFile file(m_record);
    if (!file.open(QIODevice::WriteOnly))
        return;
    file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    file.write(QJsonDocument(QJsonObject{
        {QStringLiteral("local"), m_rule.local}, {QStringLiteral("remote"), m_rule.remote}, {QStringLiteral("device"), QStorageInfo(m_rule.local).rootPath()}, {QStringLiteral("files"), files},
    }).toJson(QJsonDocument::Compact));
    file.commit();
}

// --- one file ---------------------------------------------------------------------------------------------------------

Syncer::File Syncer::look(const QString &path) const
{
    const QFileInfo info(m_rule.local + u'/' + path);
    return info.exists() ? File{path, info.size(), info.lastModified().toMSecsSinceEpoch()} : File{path};
}

void Syncer::fail(const QString &key, const File &file, const QString &why)
{
    // without a connection nothing is wrong with the file
    if (m_stop)
        return;
    ++m_result.failed;
    if (m_result.trouble.isEmpty())
        m_result.trouble = tr("%1: %2").arg(file.path.section(u'/', -1), why);
    Refused &refused = m_refusals[key];
    refused.stamp = file.time ^ file.size;
    refused.next = QDateTime::currentMSecsSinceEpoch() + (60'000LL << std::min(refused.times++, 6));
}

// From the phone. `to` and `before`: what lies there now.
bool Syncer::fetch(const File &from, const QString &to, const File &before, File &after)
{
    const QString target = m_rule.local + u'/' + to;
    const QString folder = QFileInfo(target).path();
    const QString key = keyOf(from.path);
    if (!QDir().mkpath(folder)) {
        fail(key, from, QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder));
        return false;
    }
    if (QStorageInfo(folder).bytesAvailable() < from.size + kKeepFree) {
        fail(key, from, QCoreApplication::translate("Transfer", "There is not enough space on the PC"));
        return false;
    }
    const QString part = folder + u'/' + kPart;
    QFile::remove(part);
    const QString problem = m_disk.save(m_rule.remote + u'/' + from.path, part, from.time, [this](qint64) { return !m_stop; });
    if (!problem.isEmpty()) {
        fail(key, from, problem);
        return false;
    }
    // one of the two has changed in the meantime: the next time then
    if (QFileInfo(part).size() != from.size || !look(to).same(before)) {
        QFile::remove(part);
        return false;
    }
    std::error_code error;
    std::filesystem::rename(QFile(part).filesystemFileName(), QFile(target).filesystemFileName(), error);
    if (error) {
        QFile::remove(part);
        fail(key, from, QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(folder));
        return false;
    }
    after = look(to);
    ++m_result.copied;
    return true;
}

// To the phone
bool Syncer::bring(const File &from, const QString &to, const File &before, File &after)
{
    const QString key = keyOf(from.path);
    QFile file(m_rule.local + u'/' + from.path);
    if (!file.open(QIODevice::ReadOnly)) {
        fail(key, from, file.errorString());
        return false;
    }
    const QString folder = to.contains(u'/') ? to.section(u'/', 0, -2) : QString();
    if (!folder.isEmpty() && !m_folders.contains(folder)) {
        const QJsonObject made = m_disk.ask({{QStringLiteral("op"), QStringLiteral("mkdir")}, {QStringLiteral("path"), m_rule.remote + u'/' + folder}, {QStringLiteral("parents"), true}});
        if (!made[QStringLiteral("ok")].toBool()) {
            fail(key, from, made[QStringLiteral("error")].toString());
            return false;
        }
        m_folders += folder;
    }
    qint64 left = from.size;
    QJsonObject answer;
    const QString problem = m_disk.write(
        m_rule.remote + u'/' + to, from.size, from.time,
        [&]() -> QByteArray {
            const QByteArray piece = m_stop ? QByteArray() : file.read(std::min<qint64>(left, 256 * 1024));
            left -= piece.size();
            return piece;
        },
        {{QStringLiteral("was"), QJsonObject{{QStringLiteral("size"), before.size}, {QStringLiteral("time"), before.time}}}}, &answer);
    if (!problem.isEmpty()) {
        if (!answer[QStringLiteral("changed")].toBool())
            fail(key, from, problem);
        return false;
    }
    after = {to, from.size, answer[QStringLiteral("time")].toInteger(from.time)};
    ++m_result.copied;
    return true;
}

// The same contents? Returns false if that could not be found out.
bool Syncer::alike(const File &here, const File &there, bool &same)
{
    same = here.size == there.size;
    if (!same || std::abs(here.time - there.time) <= 2000)
        return true;
    const QJsonObject answer = m_disk.ask({{QStringLiteral("op"), QStringLiteral("sum")}, {QStringLiteral("path"), m_rule.remote + u'/' + there.path}});
    QFile file(m_rule.local + u'/' + here.path);
    if (!answer[QStringLiteral("ok")].toBool() || !file.open(QIODevice::ReadOnly)) {
        fail(keyOf(here.path), here, answer[QStringLiteral("ok")].toBool() ? file.errorString() : answer[QStringLiteral("error")].toString());
        return false;
    }
    QCryptographicHash hash(QCryptographicHash::Sha256);
    if (!hash.addData(&file))
        return false;
    same = QString::fromLatin1(hash.result().toHex()) == answer[QStringLiteral("sum")].toString();
    return true;
}

bool Syncer::binHere(const File &file)
{
    if (!look(file.path).same(file))
        return false;
    const QString path = m_rule.local + u'/' + file.path;
    if (!m_hands.trash(path)) {
        fail(keyOf(file.path), file, tr("The trash of this PC does not take it"));
        return false;
    }
    // folders that are empty now, but never the one everything is in
    for (QString folder = file.path; folder.contains(u'/');) {
        folder = folder.section(u'/', 0, -2);
        if (!QDir(m_rule.local).rmdir(folder))
            break;
    }
    ++m_result.removed;
    return true;
}

bool Syncer::binThere(const File &file)
{
    const QJsonObject answer = m_disk.ask({
        {QStringLiteral("op"), QStringLiteral("discard")}, {QStringLiteral("path"), m_rule.remote + u'/' + file.path}, {QStringLiteral("below"), m_rule.remote},
        {QStringLiteral("size"), file.size}, {QStringLiteral("time"), file.time},
    });
    if (!answer[QStringLiteral("ok")].toBool()) {
        if (!answer[QStringLiteral("changed")].toBool())
            fail(keyOf(file.path), file, answer[QStringLiteral("error")].toString());
        return false;
    }
    ++m_result.removed;
    return true;
}

void Syncer::one(const QString &key, const File &here, const File &there)
{
    const bool knew = m_known.contains(key);
    Known known = m_known.value(key);
    const bool newHere = here.there() && !(knew && here.same(known.here));
    const bool newThere = there.there() && !(knew && there.same(known.there));
    const bool toPc = m_rule.way != SyncRule::ToPhone;
    const bool toPhone = m_rule.way != SyncRule::ToPc;

    if (here.there() && there.there()) {
        if (newHere && newThere) {
            bool same = false;
            if (!alike(here, there, same))
                return;
            if (!same) {
                // Both have changed. The newer one keeps the name, unless only one side counts.
                const bool phoneWins = m_rule.way == SyncRule::Both ? there.time > here.time : toPc;
                if (phoneWins) {
                    const QString other = aside(here.path);
                    if (!look(here.path).same(here) || !QFile::rename(m_rule.local + u'/' + here.path, m_rule.local + u'/' + other)) {
                        fail(key, here, tr("It could not be renamed"));
                        return;
                    }
                    m_known.remove(key);
                    m_result.twice += here.path.section(u'/', -1);
                    if (fetch(there, here.path, {here.path}, known.here))
                        m_known[key] = {known.here, there};
                } else {
                    const QJsonObject moved = m_disk.ask({
                        {QStringLiteral("op"), QStringLiteral("move")}, {QStringLiteral("path"), m_rule.remote + u'/' + there.path}, {QStringLiteral("to"), m_rule.remote + u'/' + keptName(there.path)},
                    });
                    if (!moved[QStringLiteral("ok")].toBool()) {
                        fail(key, there, moved[QStringLiteral("error")].toString());
                        return;
                    }
                    m_known.remove(key);
                    m_result.twice += here.path.section(u'/', -1);
                    if (bring(here, there.path, {there.path}, known.there))
                        m_known[key] = {here, known.there};
                }
                return;
            }
            m_known[key] = {here, there};
        } else if (newThere && toPc) {
            if (fetch(there, here.path, here, known.here))
                m_known[key] = {known.here, there};
        } else if (newHere && toPhone) {
            if (bring(here, there.path, there, known.there))
                m_known[key] = {here, known.there};
        }
        return;
    }
    if (here.there()) {
        if (newHere) {
            if (toPhone) {
                if (bring(here, here.path, {here.path}, known.there))
                    m_known[key] = {here, known.there};
            } else {
                m_known.remove(key);
            }
        } else if (toPc && m_rule.remove && binHere(here)) {
            m_known.remove(key);
        }
        return;
    }
    if (newThere) {
        if (toPc) {
            if (fetch(there, there.path, {there.path}, known.here))
                m_known[key] = {known.here, there};
        } else {
            m_known.remove(key);
        }
    } else if (toPhone && m_rule.remove && binThere(there)) {
        m_known.remove(key);
    }
}

QString Syncer::aside(const QString &path) const
{
    return freeName(m_rule.local, keptName(path));
}

// --- all of them ------------------------------------------------------------------------------------------------------

SyncResult Syncer::run(bool sure)
{
    load();
    // the first time, a folder that is missing where the files are going is made
    if (m_known.isEmpty()) {
        if (m_rule.way != SyncRule::ToPhone)
            QDir().mkpath(m_rule.local);
        if (m_rule.way != SyncRule::ToPc)
            m_disk.ask({{QStringLiteral("op"), QStringLiteral("mkdir")}, {QStringLiteral("path"), m_rule.remote}, {QStringLiteral("parents"), true}});
    }
    Tree here;
    Tree there;
    if (!listHere(here) || !listThere(there)) {
        m_result.interrupted = m_stop;
        return m_result;
    }
    if (here.isEmpty() && !m_known.isEmpty() && m_device.size() > QStorageInfo(m_rule.local).rootPath().size()) {
        m_result.error = tr("The drive with this folder is not there");
        return m_result;
    }

    QStringList keys = m_known.keys();
    for (const Tree *tree : {&here, &there})
        keys += tree->keys();
    std::ranges::sort(keys);
    keys.erase(std::ranges::unique(keys).begin(), keys.end());

    // what has disappeared on one side although the other still has it as it was
    int goneHere = 0;
    int goneThere = 0;
    QStringList todo;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    for (const QString &key : std::as_const(keys)) {
        const File a = here.value(key);
        const File b = there.value(key);
        const auto known = m_known.constFind(key);
        const bool same = known != m_known.constEnd() && (!a.there() || a.same(known->here)) && (!b.there() || b.same(known->there));
        if (same && a.there() && b.there())
            continue;
        if (blind(key))
            continue;
        if (const auto refused = m_refusals.constFind(key); refused != m_refusals.constEnd()) {
            const File &file = a.there() ? a : b;
            if (refused->next > now && refused->stamp == (file.time ^ file.size)) {
                ++m_result.failed;
                continue;
            }
        }
        if (same && b.there())
            ++goneHere;
        else if (same && a.there())
            ++goneThere;
        todo += key;
    }
    if (m_rule.remove && !sure) {
        if (here.isEmpty() && goneHere > kMeant && m_rule.way != SyncRule::ToPc)
            m_result.gone = QStringLiteral("pc");
        else if (there.isEmpty() && goneThere > kMeant && m_rule.way != SyncRule::ToPhone)
            m_result.gone = QStringLiteral("phone");
        if (!m_result.gone.isEmpty()) {
            m_result.goneCount = std::max(goneHere, goneThere);
            return m_result;
        }
    }

    for (const File &file : std::as_const(there)) {
        const QString folder = file.path.contains(u'/') ? file.path.section(u'/', 0, -2) : QString();
        if (!folder.isEmpty() && (m_folders.isEmpty() || m_folders.last() != folder))
            m_folders += folder;
    }
    QElapsedTimer kept;
    kept.start();
    int done = 0;
    for (const QString &key : std::as_const(todo)) {
        if (m_stop)
            break;
        const int failed = m_result.failed;
        m_hands.progress(done++, static_cast<int>(todo.size()));
        one(key, here.value(key), there.value(key));
        if (m_result.failed == failed)
            m_refusals.remove(key);
        if (kept.elapsed() > 5000) {
            save();
            kept.restart();
        }
    }
    if (!todo.isEmpty() || !QFile::exists(m_record))
        save();
    m_result.interrupted = m_stop;
    return m_result;
}

}  // namespace symbolon
