// The storage of the phones as symbolon:/ in all KDE programs. symbolon:/ lists the phones, symbolon://phone-ID/ is the
// storage of one of them. The running program serves it as WebDAV on this PC; this worker only knows where.
#include <KIO/FileSystemFreeSpaceJob>
#include <KIO/ForwardingWorkerBase>
#include <KIO/Global>

#include <QCoreApplication>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingReply>
#include <QElapsedTimer>
#include <QUrl>

#include <sys/stat.h>

using namespace KIO;

namespace {
QDBusMessage ask(const QString &method, const QVariantList &arguments = {})
{
    const auto name = QStringLiteral("net.devemperor.Symbolon");
    QDBusMessage call = QDBusMessage::createMethodCall(name, QStringLiteral("/"), name, method);
    call.setArguments(arguments);
    return QDBusConnection::sessionBus().call(call, QDBus::Block, 5000);
}

UDSEntry folder(const QString &name, const QString &title)
{
    UDSEntry entry;
    entry.fastInsert(UDSEntry::UDS_NAME, name);
    entry.fastInsert(UDSEntry::UDS_DISPLAY_NAME, title);
    entry.fastInsert(UDSEntry::UDS_FILE_TYPE, S_IFDIR);
    entry.fastInsert(UDSEntry::UDS_ACCESS, S_IRWXU);
    entry.fastInsert(UDSEntry::UDS_MIME_TYPE, QStringLiteral("inode/directory"));
    entry.fastInsert(UDSEntry::UDS_ICON_NAME, QStringLiteral("smartphone"));
    return entry;
}

// The top of a storage, with or without the slash at the end
bool isTop(const QUrl &url) { return url.path().isEmpty() || url.path() == QLatin1String("/"); }
}  // namespace

class Worker : public ForwardingWorkerBase
{
    Q_OBJECT
public:
    using ForwardingWorkerBase::ForwardingWorkerBase;

    WorkerResult listDir(const QUrl &url) override
    {
        if (!url.host().isEmpty())
            return reached(url, [&] { return ForwardingWorkerBase::listDir(url); });
        const QDBusPendingReply<QVariantMap> phones = ask(QStringLiteral("connectedPhones"));
        if (phones.isError())
            return notRunning();
        listEntry(folder(QStringLiteral("."), QStringLiteral("Symbolon")));
        const QVariantMap names = phones.value();
        for (auto it = names.begin(); it != names.end(); ++it) {
            UDSEntry entry = folder(it.key(), it.value().toString());
            entry.fastInsert(UDSEntry::UDS_URL, QStringLiteral("symbolon://%1/").arg(it.key()));
            listEntry(entry);
        }
        return WorkerResult::pass();
    }

    WorkerResult stat(const QUrl &url) override
    {
        if (!isTop(url) && !url.host().isEmpty())
            return reached(url, [&] { return ForwardingWorkerBase::stat(url); });
        if (!url.host().isEmpty()) {
            if (const WorkerResult result = find(url.host()); !result.success())
                return result;
        }
        statEntry(folder(QStringLiteral("."), url.host().isEmpty() ? QStringLiteral("Symbolon") : m_name));
        return WorkerResult::pass();
    }

    WorkerResult mimetype(const QUrl &url) override
    {
        if (!isTop(url))
            return reached(url, [&] { return ForwardingWorkerBase::mimetype(url); });
        mimeType(QStringLiteral("inode/directory"));
        return WorkerResult::pass();
    }

    WorkerResult get(const QUrl &url) override { return reached(url, [&] { return ForwardingWorkerBase::get(url); }); }
    WorkerResult put(const QUrl &url, int permissions, JobFlags flags) override { return reached(url, [&] { return ForwardingWorkerBase::put(url, permissions, flags); }); }
    WorkerResult mkdir(const QUrl &url, int permissions) override { return reached(url, [&] { return ForwardingWorkerBase::mkdir(url, permissions); }); }
    WorkerResult del(const QUrl &url, bool isFile) override { return reached(url, [&] { return ForwardingWorkerBase::del(url, isFile); }); }
    WorkerResult rename(const QUrl &from, const QUrl &to, JobFlags flags) override
    {
        if (from.host() != to.host())
            return WorkerResult::fail(ERR_UNSUPPORTED_ACTION);
        return reached(from, [&] { return ForwardingWorkerBase::rename(from, to, flags); });
    }
    WorkerResult copy(const QUrl &from, const QUrl &to, int permissions, JobFlags flags) override
    {
        if (from.host() != to.host())
            return WorkerResult::fail(ERR_UNSUPPORTED_ACTION);
        return reached(from, [&] { return ForwardingWorkerBase::copy(from, to, permissions, flags); });
    }
    // Android sets both by itself. Without an error here, copying a file would end with a warning.
    WorkerResult chmod(const QUrl &, int) override { return WorkerResult::pass(); }
    WorkerResult setModificationTime(const QUrl &, const QDateTime &) override { return WorkerResult::pass(); }

    WorkerResult fileSystemFreeSpace(const QUrl &url) override
    {
        if (const WorkerResult result = find(url.host()); !result.success())
            return result;
        // the storages of the phone know it, not every folder in them
        QUrl storage = m_address;
        storage.setPath(m_address.path() + url.path().section(QLatin1Char('/'), 1, 1));
        FileSystemFreeSpaceJob *job = KIO::fileSystemFreeSpace(storage);
        if (isTop(url) || !job->exec())
            return WorkerResult::fail(ERR_CANNOT_STAT, url.toDisplayString());
        setMetaData(QStringLiteral("total"), QString::number(job->size()));
        setMetaData(QStringLiteral("available"), QString::number(job->availableSize()));
        return WorkerResult::pass();
    }

protected:
    bool rewriteUrl(const QUrl &url, QUrl &address) override
    {
        if (url.host().isEmpty() || !find(url.host()).success())
            return false;
        address = m_address;
        address.setPath(m_address.path() + url.path().mid(1));
        return true;
    }

    void adjustUDSEntry(UDSEntry &entry, UDSEntryCreationMode mode) const override
    {
        ForwardingWorkerBase::adjustUDSEntry(entry, mode);
        if (entry.isDir())
            entry.replace(UDSEntry::UDS_MIME_TYPE, QStringLiteral("inode/directory"));
        if (mode == UDSEntryCreationInStat)
            entry.replace(UDSEntry::UDS_NAME, requestedUrl().adjusted(QUrl::StripTrailingSlash).fileName());
    }

private:
    static WorkerResult notRunning() { return WorkerResult::fail(ERR_WORKER_DEFINED, QStringLiteral("Symbolon is not running on this PC.")); }

    // Runs `what` if the phone is there, and says otherwise what is wrong with it.
    template <typename What>
    WorkerResult reached(const QUrl &url, What what)
    {
        if (const WorkerResult result = find(url.host()); !result.success())
            return result;
        return what();
    }

    // Where the storage of this phone is served at the moment
    WorkerResult find(const QString &phone)
    {
        if (phone == m_phone && m_since.isValid() && !m_since.hasExpired(500))
            return WorkerResult::pass();
        m_phone.clear();
        const QDBusPendingReply<QString, QString, QString> reply = ask(QStringLiteral("storage"), {phone});
        if (reply.isError())
            return notRunning();
        if (!reply.argumentAt<2>().isEmpty())
            return WorkerResult::fail(ERR_WORKER_DEFINED, reply.argumentAt<2>());
        m_address = QUrl(reply.argumentAt<0>());
        m_name = reply.argumentAt<1>();
        m_phone = phone;
        m_since.start();
        return WorkerResult::pass();
    }

    QString m_phone;
    QString m_name;
    QUrl m_address;
    QElapsedTimer m_since;
};

class SymbolonPluginForMetaData : public QObject
{
    Q_OBJECT
    Q_PLUGIN_METADATA(IID "org.kde.kio.worker.symbolon" FILE "symbolon.json")
};

extern "C" int Q_DECL_EXPORT kdemain(int argc, char **argv)
{
    QCoreApplication app(argc, argv);
    app.setApplicationName(QStringLiteral("kio_symbolon"));
    if (argc != 4)
        return 1;
    Worker worker("symbolon", argv[2], argv[3]);
    worker.dispatchLoop();
    return 0;
}

#include "worker.moc"
