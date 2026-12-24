// A list for the window. QML asks for all of it again for every single entry it looks at, so it is put together only once:
// until something changes, or until today has become yesterday.
#pragma once

#include <QDate>
#include <QVariantList>

namespace symbolon {

class KeptList {
public:
    template <typename Make>
    const QVariantList &get(Make make)
    {
        if (const QDate today = QDate::currentDate(); m_day != today) {
            m_list = make();
            m_day = today;
        }
        return m_list;
    }
    void forget() { m_day = {}; }

private:
    QVariantList m_list;
    QDate m_day;
};

}  // namespace symbolon
