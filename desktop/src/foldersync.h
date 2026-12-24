// Folders that are the same here and on the phone, without anybody having to think of it.
#pragma once

#include "phonedisk.h"
#include "phones.h"
#include "syncer.h"

#include <QFileSystemWatcher>
#include <QHash>
#include <QThreadPool>
#include <QTimer>

namespace symbolon {

class FolderSync : public Feature {
    Q_OBJECT
    // Maps with id, local, remote, way ("pc", "phone" or "both"), remove, hidden, leave, every (seconds, 0: only when asked),
    // on, and how it is: running, done, count, text, trouble, gone (see syncer.h) and goneCount
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)
    // The folders of the phone while one is chosen: path, trail and folders (maps with name and path), loading, error
    Q_PROPERTY(QVariantMap look READ look NOTIFY lookChanged)
    // Where things usually are on this PC: home, pictures, documents, music
    Q_PROPERTY(QVariantMap places READ places CONSTANT)

public:
    explicit FolderSync(Phone *phone);
    ~FolderSync() override;

    QVariantList list() const;
    QVariantMap look() const { return m_look; }
    static QVariantMap places();

    // Says what is wrong with it, or nothing.
    Q_INVOKABLE QString problem(const QVariantMap &rule) const;
    // With an id it takes the place of the old one.
    Q_INVOKABLE void save(const QVariantMap &rule);
    Q_INVOKABLE void remove(const QString &id);
    Q_INVOKABLE void setOn(const QString &id, bool on);
    Q_INVOKABLE void syncNow(const QString &id);
    // What has disappeared on one side was deleted on purpose.
    Q_INVOKABLE void deleteToo(const QString &id);
    // It was not: everything is copied again.
    Q_INVOKABLE void bringBack(const QString &id);
    Q_INVOKABLE void show(const QString &id) const;
    Q_INVOKABLE void chooseLocal(const QString &from);
    Q_INVOKABLE void lookAt(const QString &path);
    Q_INVOKABLE void newFolder(const QString &name);
    void forget();  // the phone is not paired any more

    void connected() override;
    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void lookChanged();
    void localChosen(const QString &folder);

private:
    struct State {
        bool running = false;
        int done = 0;
        int count = 0;
        qint64 last = 0;      // when it was finished
        qint64 due = 0;
        int quiet = 0;        // rounds in which nothing happened
        SyncResult result;
        Syncer::Refusals refusals;
        bool sure = false;
    };

    bool allowed() const;
    QVariantList rules() const;
    void keep(const QVariantList &rules);
    QVariantMap rule(const QString &id) const;
    QString record(const QString &id) const;
    QString text(const QVariantMap &rule, const State &state) const;
    void tick();
    void start(const QVariantMap &rule);
    void finished(const QString &id, SyncResult result, Syncer::Refusals refusals);
    void watch();

    QHash<QString, State> m_states;
    std::shared_ptr<PhoneDisk> m_disk;
    std::shared_ptr<PhoneDisk> m_lookDisk;
    std::shared_ptr<std::atomic<bool>> m_stop;  // of the round that is running
    QString m_running;
    QThreadPool m_pool;
    QThreadPool m_lookPool;
    QTimer m_tick;
    QFileSystemWatcher m_watcher;
    QVariantMap m_look;
    int m_looked = 0;
};

}  // namespace symbolon
