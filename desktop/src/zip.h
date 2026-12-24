// Many files as one ZIP that is made while it is on its way. Nothing is packed smaller, so that its length is known from
// the beginning, and a browser can show how much is still to come.
#pragma once

#include <QByteArrayView>
#include <QList>
#include <QString>

#include <functional>

namespace symbolon {

struct LocalFile;

class Zip {
public:
    explicit Zip(const QList<LocalFile> &files);

    qint64 size() const { return m_size; }
    // False if somebody does not want any more, or if a file is no longer what it was.
    bool write(const std::function<bool(QByteArrayView)> &out) const;

private:
    struct Entry {
        QString path;
        QByteArray name;
        qint64 size = 0;
        qint64 at = 0;
        quint32 time = 0;
        bool large() const;  // needs the longer numbers
        bool far() const;
    };
    QByteArray head(const Entry &entry, quint32 sum) const;
    QByteArray listed(const Entry &entry, quint32 sum) const;

    QList<Entry> m_entries;
    qint64 m_listAt = 0;
    qint64 m_listSize = 0;
    qint64 m_size = 0;
};

quint32 checksum(quint32 before, QByteArrayView data);  // CRC-32, begins with 0

}  // namespace symbolon
