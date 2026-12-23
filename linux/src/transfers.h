// Files that go to the phone or come from it. The work happens in the threads of the connections; what is shown on the
// screen is read from there ten times a second.
#pragma once

#include "phones.h"

#include <QDateTime>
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
    qint64 total = 0;           // bytes
    QStringList names;          // as they are shown
    std::atomic<qint64> done = 0;
    std::atomic<int> state = Running;

    std::mutex mutex;           // for everything below
    QStringList paths;          // on this PC, finished files only
    QString error;
    SecureSocket *socket = nullptr;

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
    QString state() const;
    double progress() const;
    QString detail() const;
    bool running() const { return m_state == TransferJob::Running; }
    QStringList paths() const;
    int count() const { return static_cast<int>(m_job->names.size()); }
    void refresh();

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

public:
    explicit Transfers(Phone *phone);

    QObjectList list() const { return m_list; }
    bool running() const;
    Q_INVOKABLE void sendFiles(const QList<QUrl> &files);
    Q_INVOKABLE void chooseFiles();
    Q_INVOKABLE void clear();

    // Thread of the connection: takes the files a phone wants to hand over.
    static void receiveFiles(const Message &request, SecureSocket &socket, const std::shared_ptr<TransferJob> &job, const QString &folder);
    void add(std::shared_ptr<TransferJob> job);

signals:
    void changed();

private:
    void announce(const Transfer *transfer);

    QObjectList m_list;  // newest first
    QTimer m_timer;
};

// A name that nobody uses yet: "photo.jpg", "photo (2).jpg" …
QString freeName(const QString &folder, const QString &name);
// Opens files, links and folders with the program the user has chosen for them.
void openWithDesktop(const QUrl &url);
void showInFileManager(const QStringList &paths);
QString sizeText(qint64 bytes);

}  // namespace symbolon
