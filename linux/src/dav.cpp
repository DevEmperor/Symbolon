#include "dav.h"

#include "phones.h"

#include <QDateTime>
#include <QDeadlineTimer>
#include <QHash>
#include <QJsonArray>
#include <QLocale>
#include <QMimeDatabase>
#include <QTcpSocket>
#include <QTemporaryFile>

namespace symbolon {

namespace {
QJsonObject question(const char *op, const QString &path) { return {{QStringLiteral("op"), QLatin1StringView(op)}, {QStringLiteral("path"), path}}; }

bool fine(const QJsonObject &answer) { return answer[QStringLiteral("ok")].toBool(); }

QByteArray httpTime(qint64 milliseconds)
{
    return QLocale::c().toString(QDateTime::fromMSecsSinceEpoch(milliseconds).toUTC(), QStringLiteral("ddd, dd MMM yyyy hh:mm:ss 'GMT'")).toLatin1();
}
}  // namespace

// One connection of the file manager, with a connection to the phone of its own. Lives in a thread that may block.
class DavConnection {
public:
    DavConnection(DavServer *server, qintptr handle) : m_server(server), m_disk(server->m_channel, server->m_phone)
    {
        m_socket.setSocketDescriptor(handle);
        const std::scoped_lock lock(m_server->m_mutex);
        m_server->m_disks.append(&m_disk);
    }

    ~DavConnection()
    {
        const std::scoped_lock lock(m_server->m_mutex);
        m_server->m_disks.removeOne(&m_disk);
    }

    void run()
    {
        while (!m_close && readRequest()) {
            answerRequest();
            drain();
            send({});
        }
        m_socket.disconnectFromHost();
        if (m_socket.state() != QAbstractSocket::UnconnectedState)
            m_socket.waitForDisconnected(500);
    }

private:
    using Headers = QList<std::pair<QByteArray, QByteArray>>;

    // --- the line ---------------------------------------------------------------------------------------

    // Waits until something can be read. False if the file manager has gone or has not said anything for a long time.
    bool wait(int seconds)
    {
        const QDeadlineTimer end(seconds * 1000);
        while (m_socket.bytesAvailable() == 0) {
            if (m_server->m_over || end.hasExpired())
                return false;
            if (!m_socket.waitForReadyRead(500) && m_socket.state() != QAbstractSocket::ConnectedState)
                return m_socket.bytesAvailable() > 0;
        }
        return true;
    }

    // Everything is on its way, apart from a small rest.
    bool send(const QByteArray &data)
    {
        if (!data.isEmpty())
            m_socket.write(data);
        while (m_socket.bytesToWrite() > (data.isEmpty() ? 0 : 1 << 20)) {
            if (m_server->m_over || (!m_socket.waitForBytesWritten(30'000) && m_socket.state() != QAbstractSocket::ConnectedState))
                return false;
        }
        return m_socket.state() == QAbstractSocket::ConnectedState;
    }

    bool line(QByteArray &text)
    {
        text.clear();
        while (!text.endsWith('\n')) {
            if (text.size() > 32'000 || !wait(60))
                return false;
            text += m_socket.readLine(32'000);
        }
        text = text.trimmed();
        return true;
    }

    bool readRequest()
    {
        QByteArray text;
        if (!line(text))
            return false;
        const QList<QByteArray> words = text.split(' ');
        if (words.size() != 3)
            return false;
        m_method = words[0];
        m_target = words[1];
        m_headers.clear();
        while (line(text) && !text.isEmpty()) {
            const qsizetype colon = text.indexOf(':');
            if (colon > 0)
                m_headers[text.first(colon).toLower()] = text.sliced(colon + 1).trimmed();
        }
        if (m_socket.state() != QAbstractSocket::ConnectedState)
            return false;
        m_chunked = m_headers.value("transfer-encoding").toLower() == "chunked";
        m_left = m_chunked ? 0 : m_headers.value("content-length").toLongLong();
        m_close = m_headers.value("connection").toLower() == "close";
        if (m_headers.value("expect").toLower() == "100-continue")
            send("HTTP/1.1 100 Continue\r\n\r\n");
        return true;
    }

    // The next piece of what belongs to the request, empty at its end.
    QByteArray body()
    {
        if (m_chunked && m_left == 0) {
            QByteArray size;
            if (!line(size) || (size.isEmpty() && !line(size)))
                return {};
            m_left = size.split(';').first().toLongLong(nullptr, 16);
            if (m_left == 0) {
                m_chunked = false;
                line(size);
            }
        }
        if (m_left <= 0 || !wait(60))
            return {};
        const QByteArray piece = m_socket.read(std::min<qint64>(m_left, SecureSocket::kPiece));
        m_left -= piece.size();
        return piece;
    }

    // Whatever nobody wanted has to be gone before the next request.
    void drain()
    {
        for (qint64 thrown = 0; m_left > 0 || m_chunked;) {
            const QByteArray piece = body();
            thrown += piece.size();
            if ((piece.isEmpty() && (m_left > 0 || m_chunked)) || thrown > (4 << 20)) {
                m_close = true;
                return;
            }
        }
    }

    void answer(int code, const char *reason, const QByteArray &content = {}, const Headers &headers = {}, qint64 length = -1)
    {
        QByteArray head = "HTTP/1.1 " + QByteArray::number(code) + ' ' + reason + "\r\nDAV: 1\r\nContent-Length: " + QByteArray::number(length >= 0 ? length : content.size()) + "\r\n";
        for (const auto &[name, value] : headers)
            head += name + ": " + value + "\r\n";
        if (m_close)
            head += "Connection: close\r\n";
        send(head + "\r\n" + (m_method == "HEAD" ? QByteArray() : content));
    }

    void refuse(int code, const char *reason, const QString &why = {}) { answer(code, reason, why.toUtf8(), {{"Content-Type", "text/plain; charset=utf-8"}}); }

    // --- the files --------------------------------------------------------------------------------------

    struct Place {
        QStringList parts;  // below the address of the server, the first one is the name of the storage
        QString path;       // on the phone
        bool top() const { return parts.size() <= 1; }
    };

    // Which file is meant, or nothing if the address is not one of ours.
    std::optional<Place> find(const QByteArray &target)
    {
        QByteArray path = target;
        if (const qsizetype scheme = path.indexOf("://"); scheme > 0)
            path = path.sliced(std::max<qsizetype>(scheme + 3, path.indexOf('/', scheme + 3)));
        QStringList parts = QUrl::fromPercentEncoding(path.split('?').first()).split(u'/', Qt::SkipEmptyParts);
        if (parts.isEmpty() || parts.takeFirst() != m_server->m_secret || parts.contains(QStringLiteral("..")) || parts.contains(QStringLiteral(".")))
            return std::nullopt;
        if (parts.isEmpty())
            return Place{};
        for (const QJsonValue root : roots()) {
            if (root[QStringLiteral("name")].toString() == parts.first())
                return Place{parts, (QStringList{root[QStringLiteral("path")].toString()} + parts.sliced(1)).join(u'/')};
        }
        return std::nullopt;
    }

    const QJsonArray &roots()
    {
        if (m_roots.isEmpty())
            m_roots = m_disk.ask(question("roots", {}))[QStringLiteral("entries")].toArray();
        return m_roots;
    }

    std::optional<QJsonObject> look(const QString &path)
    {
        const QJsonObject answer = m_disk.ask(question("stat", path));
        return fine(answer) ? std::optional(answer[QStringLiteral("entry")].toObject()) : std::nullopt;
    }

    QByteArray describe(const QStringList &parts, const QJsonObject &entry) const
    {
        const bool folder = entry[QStringLiteral("folder")].toBool();
        QByteArray address = '/' + m_server->m_secret.toLatin1();
        for (const QString &part : parts)
            address += '/' + QUrl::toPercentEncoding(part);
        QByteArray text = "<D:response><D:href>" + address + (folder ? "/" : "") + "</D:href><D:propstat><D:prop><D:displayname>"
            + (parts.isEmpty() ? QStringLiteral("Phone") : parts.last()).toHtmlEscaped().toUtf8() + "</D:displayname>";
        if (const qint64 time = entry[QStringLiteral("time")].toInteger(); time > 0)
            text += "<D:getlastmodified>" + httpTime(time) + "</D:getlastmodified>";
        if (folder) {
            text += "<D:resourcetype><D:collection/></D:resourcetype><D:getcontenttype>httpd/unix-directory</D:getcontenttype>";
        } else {
            text += "<D:resourcetype/><D:getcontentlength>" + QByteArray::number(entry[QStringLiteral("size")].toInteger()) + "</D:getcontentlength><D:getcontenttype>"
                + kind(parts.last()) + "</D:getcontenttype>";
        }
        if (entry.contains(QStringLiteral("free"))) {
            const qint64 free = entry[QStringLiteral("free")].toInteger();
            text += "<D:quota-available-bytes>" + QByteArray::number(free) + "</D:quota-available-bytes><D:quota-used-bytes>"
                + QByteArray::number(entry[QStringLiteral("total")].toInteger() - free) + "</D:quota-used-bytes>";
        }
        return text + "</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>\n";
    }

    static QByteArray kind(const QString &name) { return QMimeDatabase().mimeTypeForFile(name, QMimeDatabase::MatchExtension).name().toLatin1(); }

    void answerRequest()
    {
        if (m_method == "OPTIONS")
            return answer(200, "OK", {}, {{"Allow", "OPTIONS, PROPFIND, GET, HEAD, PUT, MKCOL, DELETE, MOVE, COPY"}, {"MS-Author-Via", "DAV"}});
        const std::optional<Place> place = find(m_target);
        if (!place)
            return m_roots.isEmpty() && m_target.startsWith('/' + m_server->m_secret.toLatin1()) ? refuse(503, "Service Unavailable", QStringLiteral("The phone is not connected."))
                                                                                                : refuse(404, "Not Found");
        if (m_method == "PROPFIND")
            return list(*place);
        if (m_method == "GET" || m_method == "HEAD")
            return get(*place);
        if (place->top())
            return refuse(403, "Forbidden");
        if (m_method == "PUT")
            return put(*place);
        if (m_method == "MKCOL") {
            if (look(place->path))
                return refuse(405, "Method Not Allowed", QStringLiteral("There is already something with this name"));
            return changed(m_disk.ask(question("mkdir", place->path)), true);
        }
        if (m_method == "DELETE")
            return look(place->path) ? changed(m_disk.ask(question("delete", place->path)), false) : refuse(404, "Not Found");
        if (m_method == "MOVE" || m_method == "COPY")
            return move(*place);
        refuse(405, "Method Not Allowed");
    }

    void changed(const QJsonObject &result, bool made)
    {
        if (!fine(result))
            return refuse(409, "Conflict", result[QStringLiteral("error")].toString());
        made ? answer(201, "Created") : answer(204, "No Content");
    }

    void list(const Place &place)
    {
        const bool below = m_headers.value("depth", "1") != "0";
        QByteArray text = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<D:multistatus xmlns:D=\"DAV:\">\n";
        if (place.parts.isEmpty()) {
            text += describe({}, {{QStringLiteral("folder"), true}});
            if (roots().isEmpty())
                return refuse(503, "Service Unavailable", QStringLiteral("The phone is not connected."));
            for (const QJsonValue root : roots()) {
                if (below)
                    text += describe({root[QStringLiteral("name")].toString()}, root.toObject());
            }
        } else {
            std::optional<QJsonObject> self = look(place.path);
            if (!self)
                return refuse(404, "Not Found");
            for (const QJsonValue root : roots()) {
                if (place.top() && root[QStringLiteral("path")].toString() == place.path)
                    self = root.toObject();
            }
            text += describe(place.parts, *self);
            if (below && (*self)[QStringLiteral("folder")].toBool()) {
                QJsonObject body = question("list", place.path);
                body[QStringLiteral("hidden")] = true;
                const QJsonObject answer = m_disk.ask(body);
                if (!fine(answer))
                    return refuse(403, "Forbidden", answer[QStringLiteral("error")].toString());
                for (const QJsonValue entry : answer[QStringLiteral("entries")].toArray())
                    text += describe(place.parts + QStringList{entry[QStringLiteral("name")].toString()}, entry.toObject());
            }
        }
        answer(207, "Multi-Status", text + "</D:multistatus>\n", {{"Content-Type", "application/xml; charset=utf-8"}});
    }

    void get(const Place &place)
    {
        const std::optional<QJsonObject> entry = place.path.isEmpty() ? std::nullopt : look(place.path);
        if (!entry)
            return refuse(404, "Not Found");
        if ((*entry)[QStringLiteral("folder")].toBool())
            return refuse(405, "Method Not Allowed", QStringLiteral("This is a folder."));
        const qint64 size = (*entry)[QStringLiteral("size")].toInteger();
        qint64 first = 0;
        qint64 last = size - 1;
        const QByteArray range = m_headers.value("range");
        const bool part = range.startsWith("bytes=") && !range.contains(',') && size > 0;
        if (part) {
            const QByteArray from = range.sliced(6).split('-').value(0);
            const QByteArray to = range.sliced(6).split('-').value(1);
            first = from.isEmpty() ? std::max<qint64>(0, size - to.toLongLong()) : from.toLongLong();
            if (!from.isEmpty() && !to.isEmpty())
                last = std::min(last, to.toLongLong());
            if (first > last)
                return answer(416, "Range Not Satisfiable", {}, {{"Content-Range", "bytes */" + QByteArray::number(size)}});
        }
        Headers headers{{"Content-Type", kind(place.parts.last())}, {"Accept-Ranges", "bytes"}, {"Last-Modified", httpTime((*entry)[QStringLiteral("time")].toInteger())}};
        if (part)
            headers.append({"Content-Range", "bytes " + QByteArray::number(first) + '-' + QByteArray::number(last) + '/' + QByteArray::number(size)});
        const qint64 length = last - first + 1;
        answer(part ? 206 : 200, part ? "Partial Content" : "OK", {}, headers, length);
        if (m_method == "HEAD" || length <= 0)
            return;
        qint64 left = length;
        m_disk.read(place.path, first, length, [this, &left](View piece) {
            left -= static_cast<qint64>(piece.size());
            return send(QByteArray(reinterpret_cast<const char *>(piece.data()), static_cast<qsizetype>(piece.size())));
        });
        // less than announced: only the end of the connection tells the other side
        if (left != 0)
            m_close = true;
    }

    void put(const Place &place)
    {
        const std::optional<QJsonObject> there = look(place.path);
        if (there && (*there)[QStringLiteral("folder")].toBool())
            return refuse(405, "Method Not Allowed", QStringLiteral("This is a folder."));
        QString error;
        if (m_chunked) {
            // the phone wants to know the size in advance
            QTemporaryFile whole;
            if (!whole.open())
                return refuse(507, "Insufficient Storage");
            for (QByteArray piece = body(); !piece.isEmpty(); piece = body())
                whole.write(piece);
            if (m_chunked || !whole.flush())
                return refuse(507, "Insufficient Storage");
            whole.seek(0);
            error = m_disk.write(place.path, whole.size(), 0, [&whole] { return whole.read(SecureSocket::kPiece); });
        } else {
            error = m_disk.write(place.path, m_left, 0, [this] { return body(); });
        }
        if (!error.isEmpty())
            return refuse(507, "Insufficient Storage", error);
        there ? answer(204, "No Content") : answer(201, "Created");
    }

    void move(const Place &place)
    {
        const std::optional<Place> to = find(m_headers.value("destination"));
        if (!to || to->top())
            return refuse(403, "Forbidden");
        if (!look(place.path))
            return refuse(404, "Not Found");
        const std::optional<QJsonObject> there = to->path == place.path ? std::nullopt : look(to->path);
        if (there) {
            // a whole folder is not thrown away for this
            if (m_headers.value("overwrite").toUpper() == "F" || (*there)[QStringLiteral("folder")].toBool())
                return refuse(412, "Precondition Failed", QStringLiteral("There is already something with this name"));
            m_disk.ask(question("delete", to->path));
        }
        QJsonObject body = question(m_method == "MOVE" ? "move" : "copy", place.path);
        body[QStringLiteral("to")] = to->path;
        changed(m_disk.ask(body), !there);
    }

    DavServer *const m_server;
    PhoneDisk m_disk;
    QTcpSocket m_socket;
    QJsonArray m_roots;

    QByteArray m_method;
    QByteArray m_target;
    QHash<QByteArray, QByteArray> m_headers;
    qint64 m_left = 0;  // of the body, or of the piece of it
    bool m_chunked = false;
    bool m_close = false;
};

DavServer::DavServer(ChannelServer *channel, const Id &phone, QObject *parent) : QTcpServer(parent), m_channel(channel), m_phone(phone), m_secret(toHex(randomArray<16>()))
{
    m_pool.setMaxThreadCount(8);
    m_pool.setExpiryTimeout(10'000);
}

DavServer::~DavServer()
{
    close();
    m_over = true;
    {
        const std::scoped_lock lock(m_mutex);
        for (PhoneDisk *disk : std::as_const(m_disks))
            disk->close();
    }
    m_pool.clear();
    m_pool.waitForDone();
}

QUrl DavServer::address(const QString &path)
{
    if (!isListening() && !listen(QHostAddress::LocalHost))
        return {};
    QUrl url;
    url.setHost(QStringLiteral("127.0.0.1"));
    url.setPort(serverPort());
    url.setPath(u'/' + m_secret + u'/' + (path.isEmpty() ? QString() : path + u'/'));
    return url;
}

void DavServer::incomingConnection(qintptr handle)
{
    m_pool.start([this, handle] { DavConnection(this, handle).run(); });
}

}  // namespace symbolon
