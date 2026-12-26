#include "http.h"

#include "wire.h"

#include <QDeadlineTimer>
#include <QHostAddress>
#include <QList>
#include <QNetworkInterface>
#include <QUrl>

#include <algorithm>
#include <ranges>

namespace symbolon {

namespace {
constexpr qsizetype kHeadLimit = 16 * 1024;
constexpr qint64 kPiece = 256 * 1024;

// Takes from what has already been read, and then from the line.
class BodyReader {
public:
    BodyReader(const HttpHead &head, const HttpSource &source) : m_kept(head.rest), m_source(source) {}

    qint64 read(char *out, qint64 most)
    {
        if (m_at >= m_kept.size())
            return m_source(out, most);
        const qint64 n = std::min<qint64>(most, m_kept.size() - m_at);
        std::copy_n(m_kept.constData() + m_at, n, out);
        m_at += n;
        return n;
    }
    // One line without its end; nothing if it is too long for the size of a chunk.
    std::optional<QByteArray> line()
    {
        QByteArray line;
        char c = 0;
        while (line.size() < 1024) {
            if (read(&c, 1) != 1)
                return {};
            if (c == '\n')
                return line.trimmed();
            line += c;
        }
        return {};
    }

private:
    const QByteArray m_kept;
    qsizetype m_at = 0;
    const HttpSource &m_source;
};
}  // namespace

std::optional<HttpHead> readHttpHead(const HttpSource &source)
{
    QByteArray text;
    qsizetype end = -1;
    char piece[4096];
    const QDeadlineTimer patience(std::chrono::seconds(20));
    while (end < 0) {
        const qint64 n = source(piece, sizeof piece);
        if (n <= 0 || patience.hasExpired())
            return {};
        const qsizetype before = std::max<qsizetype>(0, text.size() - 3);
        text.append(piece, n);
        end = text.indexOf("\r\n\r\n", before);
        if (end < 0 && text.size() > kHeadLimit)
            return {};
    }
    HttpHead head;
    head.rest = text.mid(end + 4);
    const QList<QByteArray> lines = text.left(end).split('\n');
    const QList<QByteArray> first = lines.first().trimmed().split(' ');
    if (first.first().startsWith("HTTP/1.")) {
        head.status = first.value(1).toInt();
        if (head.status < 100 || head.status > 599)
            return {};
    } else {
        if (first.size() != 3 || !first[2].startsWith("HTTP/1.") || !first[1].startsWith('/'))
            return {};
        head.verb = first[0];
        const qsizetype mark = first[1].indexOf('?');
        head.path = QUrl::fromPercentEncoding(mark < 0 ? first[1] : first[1].left(mark));
        head.query = mark < 0 ? QString() : QString::fromLatin1(first[1].mid(mark + 1));
    }
    for (const QByteArray &line : lines | std::views::drop(1)) {
        if (const qsizetype colon = line.indexOf(':'); colon > 0)
            head.headers.insert(line.left(colon).trimmed().toLower(), line.mid(colon + 1).trimmed());
    }
    return head;
}

bool readHttpBody(const HttpHead &head, const HttpSource &source, qint64 most, const std::function<bool(QByteArrayView)> &take)
{
    BodyReader reader(head, source);
    QByteArray piece(kPiece, Qt::Uninitialized);
    qint64 all = 0;
    const auto pass = [&](qint64 left) {
        while (left > 0) {
            const qint64 n = reader.read(piece.data(), std::min(left, kPiece));
            if (n <= 0 || !take(QByteArrayView(piece.constData(), n)))
                return false;
            left -= n;
        }
        return true;
    };
    if (head.headers.value("transfer-encoding").toLower() == "chunked") {
        while (true) {
            const auto line = reader.line();
            bool good = false;
            const qint64 size = line ? line->split(';').first().trimmed().toLongLong(&good, 16) : 0;
            if (!good || size < 0 || size > most - all)
                return false;
            if (size == 0)
                break;
            all += size;
            if (!pass(size) || reader.line() != QByteArray())
                return false;
        }
        // further headers may follow
        for (int i = 0; i < 20; ++i) {
            const auto line = reader.line();
            if (!line || line->isEmpty())
                return true;
        }
        return false;
    }
    bool known = false;
    const qint64 size = head.headers.value("content-length", "0").toLongLong(&known);
    return known && size >= 0 && size <= most && pass(size);
}

std::optional<QByteArray> readHttpBody(const HttpHead &head, const HttpSource &source, qint64 most)
{
    QByteArray body;
    if (!readHttpBody(head, source, most, [&body](QByteArrayView piece) {
            body.append(piece);
            return true;
        }))
        return {};
    return body;
}

QByteArray httpStatus(int status)
{
    switch (status) {
    case 200: return "200 OK";
    case 204: return "204 No Content";
    case 206: return "206 Partial Content";
    case 301: return "301 Moved Permanently";
    case 400: return "400 Bad Request";
    case 403: return "403 Forbidden";
    case 404: return "404 Not Found";
    case 409: return "409 Conflict";
    case 411: return "411 Length Required";
    case 416: return "416 Range Not Satisfiable";
    case 422: return "422 Unprocessable Content";
    case 507: return "507 Insufficient Storage";
    default: return "500 Internal Server Error";
    }
}

bool nearby(const QString &address)
{
    if (address == QLatin1StringView(kOutside))
        return false;
    const QHostAddress from(address);
    if (from.isLoopback())
        return true;
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        for (const QNetworkAddressEntry &entry : interface.addressEntries()) {
            if (entry.ip().protocol() == QAbstractSocket::IPv4Protocol && entry.prefixLength() > 0 && from.isInSubnet(entry.ip(), entry.prefixLength()))
                return true;
        }
    }
    return false;
}

QList<QNetworkInterface> networksAround(bool onlyHere)
{
    QList<QNetworkInterface> found;
    for (const QNetworkInterface &interface : QNetworkInterface::allInterfaces()) {
        const auto flags = interface.flags();
        const bool here = flags.testFlag(QNetworkInterface::IsLoopBack);
        // a VPN does not have to know the name of this PC
        if (!flags.testFlag(QNetworkInterface::IsUp) || here != onlyHere || (!here && (!flags.testFlag(QNetworkInterface::CanMulticast) || flags.testFlag(QNetworkInterface::IsPointToPoint))))
            continue;
        if (std::ranges::any_of(interface.addressEntries(), [](const QNetworkAddressEntry &entry) { return entry.ip().protocol() == QAbstractSocket::IPv4Protocol; }))
            found += interface;
    }
    return found;
}

}  // namespace symbolon
