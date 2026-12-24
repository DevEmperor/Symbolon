// The program as a single file that no package manager looks after (an AppImage in Linux): where it lies, how it gets into the menus of the
// desktop, and how a newer one takes its place.
#pragma once

#include <QObject>
#include <QStringList>

#include <functional>

namespace symbolon {

struct Services;

class Installation : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool portable READ portable CONSTANT)          // it runs from a single file
    Q_PROPERTY(bool settled READ settled NOTIFY changed)      // which is in its place, and in the menus
    Q_PROPERTY(QString folder READ folder CONSTANT)           // the place, as people write it
    Q_PROPERTY(QString problem READ problem NOTIFY changed)

public:
    // The first thing in main(): finds out which file this is. Programs that are started from here do not get to know it.
    static void begin();
    // What has to be started to get this program again, and whether that is a single file.
    static QString program();
    static bool portable();
    // The part of the file that lies here while it runs: something in usr/ of the AppImage, or nothing.
    static QString part(const QString &path);

    explicit Installation(const Services &services, QObject *parent = nullptr);

    bool settled() const;
    QString folder() const;
    QString problem() const { return m_problem; }

    // Moves the file to its place and puts the program into the menus. The autostart has to be written again afterwards.
    Q_INVOKABLE bool settle();
    // Takes both away again, with everything that needed an administrator. What the user has set stays.
    void leave(const std::function<void()> &done);
    // After an update: what is in the menus may have changed as well.
    void refresh();

    // Puts another file in the place of this one, after making sure that it runs and is this version. Returns what went wrong.
    static QString replace(const QString &file, const QString &version);
    // Starts it as soon as this process has ended.
    static bool startAfterwards(const QStringList &arguments);
    // Waits for that end, in the new process.
    static void waitFor(qint64 process);

signals:
    void changed();
    void moved();  // the file lies somewhere else now

private:
    QString place() const;
    bool write(QString *problem) const;
    const Services &m_services;
    QString m_problem;
};

}  // namespace symbolon
