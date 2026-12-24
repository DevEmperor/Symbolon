// The photos and videos of the phone: albums and days in the window, the newest ones, and a copy of all of them on this PC
// that is kept up to date.
#pragma once

#include "phonedisk.h"
#include "phones.h"

#include <QThreadPool>
#include <QTimer>

#include <atomic>

namespace symbolon {

class Gallery : public Feature {
    Q_OBJECT
    // Maps with id, name, count and thumb. The first one stands for all of them
    Q_PROPERTY(QVariantList albums READ albums NOTIFY albumsChanged)
    Q_PROPERTY(QString album READ album NOTIFY changed)
    // Maps with path, name, thumb, video, length, day, clock, size, width and height, the latest first
    Q_PROPERTY(QVariantList photos READ photos NOTIFY changed)
    Q_PROPERTY(bool more READ more NOTIFY changed)
    Q_PROPERTY(bool loaded READ loaded NOTIFY changed)
    Q_PROPERTY(QString error READ error NOTIFY changed)
    // The newest ones, whichever album is open
    Q_PROPERTY(QVariantList latest READ latest NOTIFY latestChanged)
    // The one that fills the window, by its path
    Q_PROPERTY(QString shown READ shown WRITE setShown NOTIFY shownChanged)
    // The copy on this PC: on, folder, videos, running, done, count and text
    Q_PROPERTY(QVariantMap backup READ backup NOTIFY backupChanged)

public:
    explicit Gallery(Phone *phone);
    ~Gallery() override;

    QVariantList albums() const { return m_albums; }
    QString album() const { return m_album; }
    QVariantList photos() const { return m_photos; }
    bool more() const { return m_more; }
    bool loaded() const { return m_loaded; }
    QString error() const { return m_error; }
    QVariantList latest() const { return m_latest; }
    QString shown() const { return m_shown; }
    Q_INVOKABLE void setShown(const QString &path);
    QVariantMap backup() const;

    Q_INVOKABLE void watch(bool on);        // the page is there
    Q_INVOKABLE void loadLatest();
    Q_INVOKABLE void choose(const QString &album);
    Q_INVOKABLE void loadMore();
    Q_INVOKABLE void copy(const QString &path);          // to the clipboard
    Q_INVOKABLE void remove(const QStringList &paths);   // into the trash of the phone
    Q_INVOKABLE void move(const QStringList &paths);     // saved here, then into the trash there

    Q_INVOKABLE void setBackup(const QString &what, const QVariant &value);
    Q_INVOKABLE void backUpNow();
    Q_INVOKABLE void pauseBackup();
    Q_INVOKABLE void chooseBackupFolder();
    Q_INVOKABLE void showBackupFolder() const;
    Q_INVOKABLE void forgetBackup();                     // looks at every picture again

    void connected() override;
    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void changed();
    void albumsChanged();
    void latestChanged();
    void shownChanged();
    void backupChanged();

private:
    // Shared with the thread that copies
    struct Copying {
        std::atomic<bool> stop = false;
        std::atomic<int> done = 0;
        std::atomic<int> count = -1;  // not known yet
    };

    bool allowed() const;
    void load(int from);
    void refresh();
    void work(std::function<void()> task);
    QVariantMap describe(const QJsonObject &photo) const;
    void announce(const QJsonObject &photo);
    QString backupFolder() const;
    QString backupList() const;
    void backedUp(const QString &error, bool again);

    QVariantList m_albums;
    QString m_album;
    QVariantList m_photos;
    QVariantList m_latest;
    QString m_shown;
    QString m_error;
    int m_next = 0;
    bool m_more = false;
    bool m_loaded = false;
    bool m_loading = false;
    bool m_watched = false;
    int m_asked = 0;  // an answer for an album that is not open any more is thrown away

    std::shared_ptr<PhoneDisk> m_disk;
    std::shared_ptr<PhoneDisk> m_copyDisk;
    QThreadPool m_pool;
    QThreadPool m_copyPool;
    std::shared_ptr<Copying> m_copying;
    QTimer m_copyTimer;  // when the next copy begins
    QTimer m_progress;
    QString m_backupError;
    int m_failed = 0;    // times in a row
};

}  // namespace symbolon
