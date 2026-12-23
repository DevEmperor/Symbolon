#include "syncedlist.h"

#include <QSet>

namespace symbolon {

void SyncedList::setList(const QVariantList &list)
{
    QStringList wanted;
    for (const QVariant &entry : list)
        wanted += keyOf(entry);
    const QSet<QString> stay(wanted.begin(), wanted.end());

    for (qsizetype end = m_rows.size(); end > 0;) {
        if (stay.contains(keyOf(m_rows[end - 1]))) {
            --end;
            continue;
        }
        qsizetype begin = end - 1;
        while (begin > 0 && !stay.contains(keyOf(m_rows[begin - 1])))
            --begin;
        beginRemoveRows({}, static_cast<int>(begin), static_cast<int>(end - 1));
        m_rows.remove(begin, end - begin);
        endRemoveRows();
        end = begin;
    }

    QStringList there;  // the keys of the rows
    for (const QVariant &entry : std::as_const(m_rows))
        there += keyOf(entry);
    const QSet<QString> known(there.begin(), there.end());

    for (qsizetype i = 0; i < list.size();) {
        if (i < there.size() && there[i] == wanted[i]) {
            if (m_rows[i] != list[i]) {
                m_rows[i] = list[i];
                emit dataChanged(index(static_cast<int>(i)), index(static_cast<int>(i)));
            }
            ++i;
            continue;
        }
        if (const qsizetype from = known.contains(wanted[i]) ? there.indexOf(wanted[i], i) : -1; from >= 0) {
            beginMoveRows({}, static_cast<int>(from), static_cast<int>(from), {}, static_cast<int>(i));
            m_rows.move(from, i);
            endMoveRows();
            there.move(from, i);
            continue;
        }
        qsizetype end = i + 1;
        while (end < list.size() && !known.contains(wanted[end]))
            ++end;
        beginInsertRows({}, static_cast<int>(i), static_cast<int>(end - 1));
        m_rows.insert(i, end - i, QVariant());
        std::copy(list.begin() + i, list.begin() + end, m_rows.begin() + i);
        endInsertRows();
        there.insert(i, end - i, QString());
        std::copy(wanted.begin() + i, wanted.begin() + end, there.begin() + i);
        i = end;
    }
    if (m_rows.size() > list.size()) {
        beginRemoveRows({}, static_cast<int>(list.size()), static_cast<int>(m_rows.size() - 1));
        m_rows.resize(list.size());
        endRemoveRows();
    }
    emit listChanged();
}

}  // namespace symbolon
