#include "zip.h"

#include "transfers.h"

#include <QFile>

#include <array>

namespace symbolon {

namespace {
constexpr qint64 kLimit = 0xffff'ffff;
constexpr qint64 kInMemory = 8 * 1024 * 1024;

template <typename T>
void put(QByteArray &out, T value)
{
    for (size_t i = 0; i < sizeof(T); ++i)
        out.append(static_cast<char>(static_cast<quint64>(value) >> (8 * i)));
}

quint32 dosTime(qint64 milliseconds)
{
    const QDateTime when = QDateTime::fromMSecsSinceEpoch(milliseconds);
    const QDate date = when.date();
    const QTime time = when.time();
    if (date.year() < 1980 || date.year() > 2107)
        return 0x0021'0000;  // the first day there is
    return quint32(date.year() - 1980) << 25 | quint32(date.month()) << 21 | quint32(date.day()) << 16 | quint32(time.hour()) << 11 | quint32(time.minute()) << 5
           | quint32(time.second() / 2);
}

constexpr auto kTables = [] {
    std::array<std::array<quint32, 256>, 8> tables{};
    for (quint32 i = 0; i < 256; ++i) {
        quint32 c = i;
        for (int k = 0; k < 8; ++k)
            c = c & 1 ? 0xedb88320u ^ (c >> 1) : c >> 1;
        tables[0][i] = c;
    }
    for (size_t t = 1; t < 8; ++t) {
        for (size_t i = 0; i < 256; ++i)
            tables[t][i] = tables[0][tables[t - 1][i] & 0xff] ^ (tables[t - 1][i] >> 8);
    }
    return tables;
}();
}  // namespace

quint32 checksum(quint32 before, QByteArrayView data)
{
    quint32 c = ~before;
    const auto *p = reinterpret_cast<const uchar *>(data.data());
    qsizetype n = data.size();
    for (; n >= 8; n -= 8, p += 8) {
        const quint32 low = c ^ (p[0] | quint32(p[1]) << 8 | quint32(p[2]) << 16 | quint32(p[3]) << 24);
        c = kTables[7][low & 0xff] ^ kTables[6][low >> 8 & 0xff] ^ kTables[5][low >> 16 & 0xff] ^ kTables[4][low >> 24] ^ kTables[3][p[4]] ^ kTables[2][p[5]]
            ^ kTables[1][p[6]] ^ kTables[0][p[7]];
    }
    for (; n > 0; --n, ++p)
        c = kTables[0][(c ^ *p) & 0xff] ^ (c >> 8);
    return ~c;
}

bool Zip::Entry::large() const { return size >= kLimit; }
bool Zip::Entry::far() const { return at >= kLimit; }

Zip::Zip(const QList<LocalFile> &files)
{
    qint64 at = 0;
    for (const LocalFile &file : files) {
        const Entry entry{file.path, file.name.toUtf8(), file.size, at, dosTime(file.time)};
        at += head(entry, 0).size() + entry.size;
        m_entries.append(entry);
    }
    m_listAt = at;
    for (const Entry &entry : std::as_const(m_entries))
        m_listSize += listed(entry, 0).size();
    m_size = m_listAt + m_listSize + 22 + (m_listAt + m_listSize >= kLimit || m_entries.size() >= 0xffff ? 76 : 0);
}

QByteArray Zip::head(const Entry &entry, quint32 sum) const
{
    QByteArray out("PK\3\4");
    put<quint16>(out, entry.large() ? 45 : 20);
    put<quint16>(out, 0x0800);  // names in UTF-8
    put<quint16>(out, 0);       // as it is
    put<quint32>(out, entry.time);
    put<quint32>(out, sum);
    put<quint32>(out, std::min(entry.size, kLimit));
    put<quint32>(out, std::min(entry.size, kLimit));
    put<quint16>(out, entry.name.size());
    put<quint16>(out, entry.large() ? 20 : 0);
    out += entry.name;
    if (entry.large()) {
        put<quint16>(out, 1);
        put<quint16>(out, 16);
        put<quint64>(out, entry.size);
        put<quint64>(out, entry.size);
    }
    return out;
}

QByteArray Zip::listed(const Entry &entry, quint32 sum) const
{
    QByteArray more;
    if (entry.large()) {
        put<quint64>(more, entry.size);
        put<quint64>(more, entry.size);
    }
    if (entry.far())
        put<quint64>(more, entry.at);
    QByteArray out("PK\1\2");
    put<quint16>(out, 3 << 8 | 45);  // made on a Unix system
    put<quint16>(out, more.isEmpty() ? 20 : 45);
    put<quint16>(out, 0x0800);
    put<quint16>(out, 0);
    put<quint32>(out, entry.time);
    put<quint32>(out, sum);
    put<quint32>(out, std::min(entry.size, kLimit));
    put<quint32>(out, std::min(entry.size, kLimit));
    put<quint16>(out, entry.name.size());
    put<quint16>(out, more.isEmpty() ? 0 : more.size() + 4);
    put<quint16>(out, 0);
    put<quint16>(out, 0);
    put<quint16>(out, 0);
    put<quint32>(out, 0100644u << 16);
    put<quint32>(out, std::min(entry.at, kLimit));
    out += entry.name;
    if (!more.isEmpty()) {
        put<quint16>(out, 1);
        put<quint16>(out, more.size());
        out += more;
    }
    return out;
}

bool Zip::write(const std::function<bool(QByteArrayView)> &out) const
{
    QByteArray list;
    QByteArray piece(256 * 1024, Qt::Uninitialized);
    for (const Entry &entry : m_entries) {
        QFile file(entry.path);
        if (!file.open(QIODevice::ReadOnly) || file.size() != entry.size)
            return false;
        // the sum stands before the contents: small files are read once, large ones twice
        quint32 sum = 0;
        if (entry.size <= kInMemory) {
            const QByteArray all = file.readAll();
            if (all.size() != entry.size)
                return false;
            sum = checksum(0, all);
            if (!out(head(entry, sum)) || (!all.isEmpty() && !out(all)))
                return false;
        } else {
            qint64 n;
            while ((n = file.read(piece.data(), piece.size())) > 0)
                sum = checksum(sum, QByteArrayView(piece.constData(), n));
            if (!file.seek(0) || !out(head(entry, sum)))
                return false;
            for (qint64 left = entry.size; left > 0; left -= n) {
                n = file.read(piece.data(), std::min<qint64>(left, piece.size()));
                if (n <= 0 || !out(QByteArrayView(piece.constData(), n)))
                    return false;
            }
        }
        list += listed(entry, sum);
    }
    const bool large = m_listAt + m_listSize >= kLimit || m_entries.size() >= 0xffff;
    if (large) {
        list += "PK\6\6";
        put<quint64>(list, 44);
        put<quint16>(list, 3 << 8 | 45);
        put<quint16>(list, 45);
        put<quint32>(list, 0);
        put<quint32>(list, 0);
        put<quint64>(list, m_entries.size());
        put<quint64>(list, m_entries.size());
        put<quint64>(list, m_listSize);
        put<quint64>(list, m_listAt);
        list += "PK\6\7";
        put<quint32>(list, 0);
        put<quint64>(list, m_listAt + m_listSize);
        put<quint32>(list, 1);
    }
    list += "PK\5\6";
    put<quint32>(list, 0);
    put<quint16>(list, std::min<qsizetype>(m_entries.size(), 0xffff));
    put<quint16>(list, std::min<qsizetype>(m_entries.size(), 0xffff));
    put<quint32>(list, std::min(m_listSize, kLimit));
    put<quint32>(list, std::min(m_listAt, kLimit));
    put<quint16>(list, 0);
    return out(list);
}

}  // namespace symbolon
