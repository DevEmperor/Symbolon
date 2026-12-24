// The little of Protocol Buffers that Quick Share needs: numbers, and fields with bytes in them.
#pragma once

#include <QByteArray>
#include <QList>

#include <optional>

namespace symbolon {

class ProtoWriter {
public:
    ProtoWriter &number(int field, quint64 value)
    {
        raw(quint64(field) << 3);
        raw(value);
        return *this;
    }
    ProtoWriter &bytes(int field, QByteArrayView value)
    {
        m_data.reserve(m_data.size() + value.size() + 16);
        raw(quint64(field) << 3 | 2);
        raw(quint64(value.size()));
        m_data.append(value);
        return *this;
    }
    ProtoWriter &part(int field, const ProtoWriter &value) { return bytes(field, value.m_data); }
    const QByteArray &data() const { return m_data; }

private:
    void raw(quint64 value)
    {
        for (; value >= 0x80; value >>= 7)
            m_data.append(char(value | 0x80));
        m_data.append(char(value));
    }
    QByteArray m_data;
};

// Looks into bytes that somebody else keeps. A field that is not there counts as 0 or as empty.
class ProtoReader {
public:
    ProtoReader() = default;
    ProtoReader(QByteArrayView data)
    {
        while (!data.isEmpty()) {
            Field field;
            const auto key = varint(data);
            field.number = int(key.value_or(0) >> 3);
            const int kind = int(key.value_or(0) & 7);
            std::optional<quint64> value = 0;
            qint64 skip = 0;
            if (kind == 0)
                value = varint(data);
            else if (kind == 1 || kind == 5)
                skip = kind == 1 ? 8 : 4;
            else if (kind == 2)
                value = varint(data), skip = value && *value <= quint64(data.size()) ? qint64(*value) : -1;
            else
                skip = -1;
            if (!key || field.number == 0 || !value || skip < 0 || skip > data.size()) {
                m_good = false;
                m_fields.clear();
                return;
            }
            field.value = *value;
            field.packed = kind == 2;
            field.bytes = data.first(skip);
            data = data.sliced(skip);
            m_fields += field;
        }
    }

    bool good() const { return m_good; }
    bool has(int field) const { return find(field) != nullptr; }
    quint64 number(int field) const { return has(field) ? find(field)->value : 0; }
    QByteArrayView bytes(int field) const { return has(field) ? find(field)->bytes : QByteArrayView(); }
    QString text(int field) const { return QString::fromUtf8(bytes(field)); }
    ProtoReader part(int field) const { return ProtoReader(bytes(field)); }
    QList<QByteArrayView> all(int field) const
    {
        QList<QByteArrayView> list;
        for (const Field &one : m_fields) {
            if (one.number == field)
                list += one.bytes;
        }
        return list;
    }
    // Numbers that may stand together in one field
    QList<quint64> numbers(int field) const
    {
        QList<quint64> list;
        for (const Field &one : m_fields) {
            if (one.number != field)
                continue;
            if (!one.packed) {
                list += one.value;
                continue;
            }
            for (QByteArrayView rest = one.bytes; !rest.isEmpty();) {
                const auto value = varint(rest);
                if (!value)
                    break;
                list += *value;
            }
        }
        return list;
    }

private:
    struct Field {
        int number = 0;
        bool packed = false;
        quint64 value = 0;
        QByteArrayView bytes;
    };
    static std::optional<quint64> varint(QByteArrayView &data)
    {
        quint64 value = 0;
        for (int i = 0; i < 10 && i < data.size(); ++i) {
            value |= quint64(quint8(data[i]) & 0x7f) << (7 * i);
            if (!(data[i] & 0x80)) {
                data = data.sliced(i + 1);
                return value;
            }
        }
        return {};
    }
    // The last one counts
    const Field *find(int field) const
    {
        for (qsizetype i = m_fields.size(); i-- > 0;) {
            if (m_fields[i].number == field)
                return &m_fields[i];
        }
        return nullptr;
    }

    QList<Field> m_fields;
    bool m_good = true;
};

}  // namespace symbolon
