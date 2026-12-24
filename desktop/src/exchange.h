// Files and texts to and from devices without Symbolon, in the language of another app. This is what all of these ways have
// in common: the door that others knock at, the question whether something may come in, and the list of what has gone over.
#pragma once

#include "phones.h"

#include <QDateTime>
#include <QThreadPool>
#include <QTimer>
#include <QUrl>

#include <atomic>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <set>
#include <thread>

namespace symbolon {

class Exchange : public QObject {
    Q_OBJECT
    // The others can find this PC and send something
    Q_PROPERTY(bool on READ on WRITE setOn NOTIFY changed)
    Q_PROPERTY(QString problem READ problem NOTIFY changed)
    // key, name, detail, icon, small, usable
    Q_PROPERTY(QVariantList devices READ devices NOTIFY devicesChanged)
    // Somebody wants to send something: title, detail, pin, text (true if it is one that is here already). Empty if nobody does
    Q_PROPERTY(QVariantMap asking READ asking NOTIFY askingChanged)
    // What has gone over, the latest first: key, time, name, detail, state (running, done, failed), progress, incoming
    Q_PROPERTY(QVariantList visits READ visits NOTIFY visitsChanged)

public:
    struct Around {
        std::function<QString()> name;
        std::function<QString()> folder;  // for what arrives
        quint16 port = 0;
        bool onlyHere = false;            // tests: nothing leaves this PC
    };
    // `id` keeps the notifications apart.
    Exchange(const Services &services, Around around, const QString &id, QObject *parent);

    bool on() const { return m_listener >= 0; }
    Q_INVOKABLE virtual void setOn(bool on) = 0;
    QString problem() const { return m_problem; }
    virtual QVariantList devices() const = 0;
    QVariantMap asking() const { return m_asking; }
    QVariantList visits() const;

    // The page is there: looks for devices again and again, and forgets those that have gone.
    Q_INVOKABLE virtual void watch(bool on) = 0;
    Q_INVOKABLE virtual void refresh() = 0;
    Q_INVOKABLE void send(const QString &device, const QList<QUrl> &urls);
    Q_INVOKABLE void sendText(const QString &device, const QString &text);
    Q_INVOKABLE void sendClipboard(const QString &device);
    Q_INVOKABLE void chooseFiles(const QString &device);
    Q_INVOKABLE void answer(bool yes);
    Q_INVOKABLE void cancel(int visit);
    Q_INVOKABLE void open(int visit);
    Q_INVOKABLE void showInFolder(int visit);

signals:
    void changed();
    void devicesChanged();
    void askingChanged();
    void visitsChanged();

protected:
    // Several files that go over together
    struct Visit {
        int id = 0;
        qint64 since = QDateTime::currentMSecsSinceEpoch();
        bool incoming = false;
        QString name;
        QString who;
        std::atomic<qint64> total = 0;
        std::atomic<qint64> done = 0;
        std::atomic<int> state = 0;
        std::atomic<bool> waiting = false;  // for the answer of the other side
        std::atomic<bool> cancelled = false;
        // with m_mutex
        QString pin;
        QString problem;
        QStringList paths;
        std::set<int> lines;
    };
    enum State { Running, Done, Failed };
    // Somebody asks. All of it with m_mutex, once it has been asked
    struct Offer {
        QString who;
        QString address;
        QString pin;    // the other device shows it as well
        QString title;  // empty: it is about files
        QStringList names;
        qint64 total = 0;
        QString text;
        bool isText = false;  // this is all of it
        QString folder;       // comes with the answer
        enum { None, Yes, No, Gone } answer = None;
    };
    struct Item {
        QString path;  // or
        QByteArray data;
        QString name;
        qint64 size = 0;
        qint64 time = 0;
    };
    // What one side sends together finds its places together: a folder that exists already gets a new name, once for all its files.
    struct Places {
        QString folder;
        QHash<QString, QString> tops;
    };
    struct Place {
        QString path;
        QString top;  // the file itself, or the folder that everything is in
    };

    static constexpr int kMostFiles = 5000;
    static constexpr auto kThink = std::chrono::seconds(60);  // to answer the question

    // --- the door
    bool openDoor();  // on m_port, which may be a little higher than what was wanted
    void closeDoor();
    // In a thread of its own. Has to leave() and close the line
    virtual void serve(int line, const QString &address) = 0;
    // A connection that can be ended from outside. False if it is too late for a new one
    bool enter(int line, const std::shared_ptr<Visit> &visit = {});
    void leave(int line, const std::shared_ptr<Visit> &visit = {});
    void endLines();
    // --- sending
    virtual QString nameOf(const QString &device) const = 0;  // empty if it is gone
    virtual void begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text) = 0;
    std::shared_ptr<Visit> depart(const QString &who, const QString &name);
    // --- receiving
    static Place place(Places &places, const QString &name);  // with m_mutex, so that two at the same time do not take the same
    QString cannotTake(const QString &folder, qint64 total) const;  // why not, or nothing
    // --- what is shown
    std::shared_ptr<Visit> add(const QString &who, const QString &name, bool incoming);  // with m_mutex
    void showProgress();
    void end(const std::shared_ptr<Visit> &visit, const QString &problem = {});
    virtual void dropped(const std::shared_ptr<Visit> &) {}  // the user has cancelled it. With m_mutex
    void question();  // shows what somebody asks, or takes it away again
    void closeQuestion();
    std::shared_ptr<Visit> find(int visit) const;

    const Services &m_services;
    const Around m_around;
    const QString m_id;
    QString m_problem;
    quint16 m_port = 0;
    std::atomic<bool> m_running = false;  // new connections are possible
    QThreadPool m_threads;

    mutable std::mutex m_mutex;  // for these
    std::condition_variable m_answered;
    std::shared_ptr<Offer> m_offer;
    std::set<int> m_lines;

private:
    void accept(int listener);
    void arrived(const std::shared_ptr<Visit> &visit);

    std::atomic<int> m_listener = -1;
    std::thread m_acceptor;
    QTimer m_progress;
    QVariantMap m_asking;
    QList<std::shared_ptr<Visit>> m_visits;  // with m_mutex
    int m_lastVisit = 0;
};

// What somebody else says about themselves, for one line.
QString oneLine(const QString &text, int most);
// Below the folder, never hidden, and no path of another system.
QString safeName(const QString &name);

}  // namespace symbolon
