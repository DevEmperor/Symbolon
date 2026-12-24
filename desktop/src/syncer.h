// Brings a folder of this PC and one of the phone to the same state. Knows what both had the last time, so that it can tell
// something new from something deleted. Nothing is overwritten that does not exist somewhere else, and what is deleted goes
// to the trash.
#pragma once

#include <QHash>
#include <QMap>
#include <QRegularExpression>
#include <QStringList>

#include <atomic>
#include <functional>

namespace symbolon {

class PhoneDisk;

struct SyncRule {
    enum Way { ToPc, ToPhone, Both };
    QString local;
    QString remote;
    Way way = Both;
    bool remove = false;  // what was deleted on one side is deleted on the other
    bool hidden = false;  // names that begin with a dot
    QString leave;        // patterns as in a .gitignore, one in each line
};

// Patterns as in a .gitignore
class LeaveOut {
public:
    explicit LeaveOut(const QString &patterns);
    bool matches(const QString &path) const;  // a file, relative to the folder

private:
    struct Pattern {
        QRegularExpression expression;
        bool folder;  // only folders
        bool keep;    // an exception
    };
    QList<Pattern> m_patterns;
};

struct SyncResult {
    int copied = 0;
    int removed = 0;
    QStringList twice;    // names of which both versions were kept
    int failed = 0;
    QString trouble;      // why the first of them failed
    QString error;        // nothing could be done at all
    QString gone;         // "pc" or "phone": everything has disappeared there, and it is not clear whether that was meant
    int goneCount = 0;
    bool interrupted = false;
};

class Syncer {
public:
    // Files that could not be copied are tried again after longer and longer breaks, unless they change.
    struct Refused {
        qint64 stamp = 0;
        int times = 0;
        qint64 next = 0;
    };
    using Refusals = QHash<QString, Refused>;

    // Called from the thread that works
    struct Hands {
        std::function<void(int done, int count)> progress;
        std::function<bool(const QString &path)> trash;
    };

    Syncer(PhoneDisk &disk, SyncRule rule, QString record, Refusals &refusals, const std::atomic<bool> &stop, Hands hands);
    // Blocks. `sure`: it was asked whether everything may be deleted.
    SyncResult run(bool sure);

private:
    struct File {
        QString path;  // relative
        qint64 size = -1;
        qint64 time = 0;
        bool there() const { return size >= 0; }
        bool same(const File &other) const { return size == other.size && time == other.time; }
    };
    struct Known {
        File here;
        File there;
    };
    using Tree = QMap<QString, File>;  // by a key that is the same for names a phone cannot tell apart

    bool listHere(Tree &tree);
    bool listThere(Tree &tree);
    void add(Tree &tree, const File &file, const char *side);
    bool blind(const QString &path) const;
    void load();
    void save();
    bool fetch(const File &from, const QString &to, const File &before, File &after);
    bool bring(const File &from, const QString &to, const File &before, File &after);
    bool alike(const File &here, const File &there, bool &same);
    bool binHere(const File &file);
    bool binThere(const File &file);
    QString aside(const QString &path) const;
    File look(const QString &path) const;
    void fail(const QString &key, const File &file, const QString &why);
    void one(const QString &key, const File &here, const File &there);

    PhoneDisk &m_disk;
    const SyncRule m_rule;
    const LeaveOut m_leave;
    const QString m_record;
    Refusals &m_refusals;
    const std::atomic<bool> &m_stop;
    const Hands m_hands;
    QMap<QString, Known> m_known;
    QString m_device;         // where the folder is stored: a disk that is not plugged in is no empty folder
    QStringList m_blind;      // folders that could not be read, on one of the two
    QStringList m_folders;    // on the phone, that exist for certain
    SyncResult m_result;
};

}  // namespace symbolon
