// The storage of the phone for the file manager: a small WebDAV server that only programs on this PC can reach, and only
// with the secret that is part of its address. Runs from the moment somebody opens it until the program ends.
#pragma once

#include "phonedisk.h"

#include <QList>
#include <QString>
#include <QTcpServer>
#include <QThreadPool>
#include <QUrl>

#include <atomic>
#include <mutex>

namespace symbolon {

class DavServer : public QTcpServer {
    Q_OBJECT
public:
    DavServer(ChannelServer *channel, const Id &phone, QObject *parent);
    ~DavServer() override;

    // Where `path`, which begins with the name of the storage, is found. Without the scheme; empty if there is no free port.
    QUrl address(const QString &path);

protected:
    void incomingConnection(qintptr handle) override;

private:
    friend class DavConnection;

    ChannelServer *const m_channel;
    const Id m_phone;
    const QString m_secret;
    QThreadPool m_pool;
    std::atomic<bool> m_over = false;
    std::mutex m_mutex;
    QList<PhoneDisk *> m_disks;  // the ones in use, to end them
};

}  // namespace symbolon
