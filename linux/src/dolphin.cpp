#include "dolphin.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QFile>
#include <QSaveFile>
#include <QStandardPaths>

namespace symbolon {

namespace {
const auto kSetting = QStringLiteral("showInDolphin");
const auto kKnown = QStringLiteral("dolphinPlaces");
}  // namespace

Dolphin::Dolphin(const Services &services, Phones *phones) : m_services(services), m_phones(phones)
{
    m_later.setSingleShot(true);
    m_later.setInterval(m_services.dryRun ? 1000 : 30'000);
    connect(&m_later, &QTimer::timeout, this, [this] { update(true); });
    connect(phones, &Phones::added, this, [this](Phone *phone) { connect(phone, &Phone::changed, this, [this] { update(false); }); });
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == kSetting)
            update(true);
    });
    m_later.start();
}

Dolphin::~Dolphin()
{
    // nobody can open them now
    for (const Phone *phone : m_phones->all()) {
        if (m_set.value(host(phone), Gone) == Shown)
            set(host(phone), phone->name(), Hidden);
    }
}

bool Dolphin::installed()
{
    static const bool there = [] {
        for (const QString &folder : QCoreApplication::libraryPaths()) {
            if (QFile::exists(folder + QStringLiteral("/kf6/kio/symbolon.so")))
                return true;
        }
        return false;
    }();
    return there;
}

QString Dolphin::file() const
{
    return (m_services.dryRun ? m_services.settings->folder() : QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation)) + QStringLiteral("/user-places.xbel");
}

void Dolphin::update(bool late)
{
    if (!installed())
        return;
    const bool wanted = m_services.settings->on("showInDolphin");
    for (const Phone *phone : m_phones->all()) {
        const bool open = phone->connected() && phone->can().value(QStringLiteral("files")).toString() == QLatin1String("yes");
        if (!wanted)
            set(host(phone), phone->name(), Gone);
        else if (open)
            set(host(phone), phone->name(), Shown);
        else if (late)
            set(host(phone), phone->name(), Hidden);
        else if (m_set.value(host(phone), Gone) == Shown && !m_later.isActive())
            m_later.start();
    }
}

void Dolphin::forget(const Phone *phone)
{
    if (installed())
        set(host(phone), phone->name(), Gone);
}

void Dolphin::set(const QString &host, const QString &name, Place place)
{
    if (const auto last = m_set.constFind(host); last != m_set.constEnd() && *last == place)
        return;
    QFile file(this->file());
    if (!file.open(QIODevice::ReadOnly))
        return;
    const QByteArray before = file.readAll();
    file.close();
    m_set[host] = place;
    // One that was there once and is missing now was removed by the user.
    const bool add = place == Shown && !m_services.settings->list("dolphinPlaces").contains(host);
    const QByteArray after = changed(before, host, name, place, add);
    if (place != Hidden)
        m_services.settings->setListed(kKnown, host, place == Shown);
    if (after == before)
        return;
    QSaveFile save(this->file());
    if (save.open(QIODevice::WriteOnly) && save.write(after) == after.size())
        save.commit();
}

QByteArray Dolphin::changed(QByteArray places, const QString &host, const QString &name, Place place, bool add)
{
    const QByteArray address = "href=\"symbolon://" + host.toLatin1() + "/\"";
    const qsizetype at = places.indexOf(address);
    if (at < 0) {
        const qsizetype end = places.lastIndexOf("</xbel>");
        if (place != Shown || !add || end < 0 || !places.contains("xmlns:bookmark="))
            return places;
        const QByteArray entry = " <bookmark " + address + ">\n  <title>" + name.toHtmlEscaped().toUtf8()
            + "</title>\n  <info>\n   <metadata owner=\"http://freedesktop.org\">\n    <bookmark:icon name=\"smartphone\"/>\n   </metadata>\n"
              "   <metadata owner=\"http://www.kde.org\">\n    <ID>"
            + QByteArray::number(QDateTime::currentSecsSinceEpoch()) + "/symbolon</ID>\n    <IsHidden>false</IsHidden>\n   </metadata>\n  </info>\n </bookmark>\n";
        return places.insert(end, entry);
    }
    qsizetype begin = places.lastIndexOf("<bookmark ", at);
    qsizetype end = places.indexOf("</bookmark>", at);
    if (begin < 0 || end < 0)
        return places;
    end += qstrlen("</bookmark>");
    if (place == Gone) {
        while (begin > 0 && places[begin - 1] == ' ')
            --begin;
        if (end < places.size() && places[end] == '\n')
            ++end;
        return places.remove(begin, end - begin);
    }
    QByteArray entry = places.sliced(begin, end - begin);
    const QByteArray hidden = place == Hidden ? "<IsHidden>true</IsHidden>" : "<IsHidden>false</IsHidden>";
    const QByteArray other = place == Hidden ? "<IsHidden>false</IsHidden>" : "<IsHidden>true</IsHidden>";
    const QByteArray owner = "<metadata owner=\"http://www.kde.org\">";
    if (entry.contains(other))
        entry.replace(other, hidden);
    else if (place == Hidden && !entry.contains(hidden) && entry.contains(owner))
        entry.replace(owner, owner + "\n    " + hidden);
    return places.replace(begin, end - begin, entry);
}

}  // namespace symbolon
