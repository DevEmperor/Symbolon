// Files that go to the phone or come from it. The work happens in the threads of the connections; what is shown on the
// screen is read from there ten times a second.
#pragma once

#include "phones.h"

#include <QDateTime>
#include <QDeadlineTimer>
#include <QTimer>
#include <QUrl>

#include <atomic>
#include <memory>
#include <mutex>

namespace symbolon {

// Shared between a connection's thread and the main thread.
struct TransferJob {
    enum State { Running, Done, Failed, Cancelled };

    bool incoming = false;
    std::atomic<qint64> total = 0;  // bytes
    QStringList names;          // as they are shown
    std::atomic<qint64> done = 0;
    std::atomic<int> state = Running;

    std::mutex mutex;           // for everything below
    QStringList paths;          // on this PC, finished files only
    QStringList entries;        // the same without what lies inside of received folders
    QString error;
    SecureSocket *socket = nullptr;
    std::function<void()> stop; // instead of the socket, for the storage of the phone
    bool quiet = false;         // set before it starts: nothing pops up when it is over
    bool asked = false;         // the phone says that somebody here wanted to have it

    void cancel();
    void finish(State state, const QString &error = {});
    bool attach(SecureSocket *socket);  // false if it was cancelled before
};

class Transfer : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString title READ title CONSTANT)
    Q_PROPERTY(bool incoming READ incoming CONSTANT)
    Q_PROPERTY(QString state READ state NOTIFY changed)
    Q_PROPERTY(double progress READ progress NOTIFY changed)
    Q_PROPERTY(QString detail READ detail NOTIFY changed)

public:
    Transfer(std::shared_ptr<TransferJob> job, QObject *parent);

    QString title() const;
    bool incoming() const { return m_job->incoming; }
    bool quiet() const { return m_job->quiet; }
    bool asked() const { return m_job->asked; }
    QString state() const;
    double progress() const;
    qint64 done() const { return m_done; }
    qint64 total() const { return m_job->total; }
    QString detail() const;
    bool running() const { return m_state == TransferJob::Running; }
    QStringList paths() const;
    QStringList entries() const;
    // One file, and not a folder with one file in it.
    bool single() const;
    int count() const { return static_cast<int>(m_job->names.size()); }
    void refresh();
    void moved(const QStringList &paths, const QStringList &entries);

    Q_INVOKABLE void cancel() { m_job->cancel(); }
    Q_INVOKABLE void open() const;
    Q_INVOKABLE void showInFolder() const;

signals:
    void changed();
    void ended();

private:
    const std::shared_ptr<TransferJob> m_job;
    int m_state = TransferJob::Running;
    qint64 m_done = 0;
    double m_speed = 0;  // bytes per second
    const QDateTime m_began = QDateTime::currentDateTime();
    QDateTime m_ended;
    qint64 m_lastTime = 0;
    qint64 m_lastDone = 0;
};

class Transfers : public Feature {
    Q_OBJECT
    Q_PROPERTY(QObjectList list READ list NOTIFY changed)
    Q_PROPERTY(bool running READ running NOTIFY changed)
    // How much of what is running at the moment has gone over, 0 … 1
    Q_PROPERTY(double progress READ progress NOTIFY progressed)
    // What the phone has said to the last question for a photo or a scan
    Q_PROPERTY(QString news READ news NOTIFY newsChanged)

public:
    explicit Transfers(Phone *phone);
    QString news() const { return m_news; }
    // Opens the camera of the phone: "photo" or "scan". A photo also goes to the clipboard here.
    Q_INVOKABLE void ask(const QString &what);
    bool received(const Message &message) override;
    void disconnected() override { say({}); }
    double progress() const;

    QObjectList list() const { return m_list; }
    bool running() const;
    Q_INVOKABLE void sendFiles(const QList<QUrl> &files);
    Q_INVOKABLE void chooseFiles();
    Q_INVOKABLE void clear();
    // Asks where something that has arrived shall lie, and moves it there.
    Q_INVOKABLE void saveAs(symbolon::Transfer *transfer);
    // `target` is a folder, or for a single file its new name with the whole path.
    void store(Transfer *transfer, const QString &target);

    // Thread of the connection: takes the files a phone wants to hand over.
    static void receiveFiles(const Message &request, SecureSocket &socket, const std::shared_ptr<TransferJob> &job, const QString &folder);
    Transfer *add(std::shared_ptr<TransferJob> job);

signals:
    void changed();
    void progressed();
    void newsChanged();

private:
    void say(const QString &news);
    void copyPicture(const QString &path);
    void announce(Transfer *transfer);
    void show(Transfer *transfer, bool quiet);
    void remember(const QString &folder);

    QObjectList m_list;  // newest first
    QTimer m_timer;
    QString m_news;
    QTimer m_newsTimer;
    QDeadlineTimer m_wanted{0};  // until then, what the phone calls asked for has been
};

struct LocalFile {
    QString path;
    QString name;  // with the folders below the one that was chosen
    qint64 size;
    qint64 time;
};
// The files themselves and everything in the folders.
QList<LocalFile> localFiles(const QList<QUrl> &urls);
// Whatever the phone says, the file ends up below the folder.
QString harmless(const QString &name);
// A name that nobody uses yet: "photo.jpg", "photo (2).jpg" …
QString freeName(const QString &folder, const QString &name);
QString freeName(const QString &name, const std::function<bool(const QString &)> &taken);
// Opens files, links and folders with the program the user has chosen for them.
void openWithDesktop(const QUrl &url);
// Tests: nothing is opened, this hears about it instead.
extern std::function<void(const QString &)> pretendToOpen;
void showInFileManager(const QStringList &paths);
void openInFileManager(const QUrl &folder);
QString sizeText(qint64 bytes);
// Upright and not too large, for programs that take no JPEG from the clipboard. Takes a while.
QByteArray asPng(const QString &picture);

}  // namespace symbolon
