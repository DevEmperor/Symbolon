#include "dolphin.h"

#include "phonefiles.h"

#include <QCoreApplication>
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
    connect(phones, &Phones::added, this, [this](Phone *phone) {
        connect(phone, &Phone::changed, this, [this] { update(false); });
        connect(phone, &Phone::renamed, this, [this, phone, before = phone->name()](const QString &name) mutable {
            if (possible())
                write([&](const QByteArray &places) { return renamed(places, host(phone), before, name); });
            before = name;
        });
    });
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

bool Dolphin::possible() { return installed() || qgetenv("XDG_CURRENT_DESKTOP").contains("KDE"); }

QString Dolphin::file() const
{
    return (m_services.dryRun ? m_services.settings->folder() : QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation)) + QStringLiteral("/user-places.xbel");
}

void Dolphin::update(bool late)
{
    if (!possible() || !QFile::exists(file()))
        return;
    const bool wanted = m_services.settings->on("showInDolphin");
    for (Phone *phone : m_phones->all()) {
        const bool open = phone->connected() && phone->can().value(QStringLiteral("files")).toString() == QLatin1String("yes");
        if (!wanted)
            set(host(phone), phone->name(), Gone);
        else if (open && m_set.value(host(phone), Gone) != Shown)
            set(host(phone), phone->name(), Shown, installed() ? QUrl() : phone->files()->serve({}));
        else if (open)
            continue;
        else if (late)
            set(host(phone), phone->name(), Hidden);
        else if (m_set.value(host(phone), Gone) == Shown && !m_later.isActive())
            m_later.start();
    }
}

void Dolphin::forget(const Phone *phone)
{
    if (possible())
        set(host(phone), phone->name(), Gone);
}

void Dolphin::set(const QString &host, const QString &name, Place place, const QUrl &link)
{
    if (const auto last = m_set.constFind(host); last != m_set.constEnd() && *last == place)
        return;
    // One that was there once and is missing now was removed by the user.
    const bool add = place == Shown && !m_services.settings->list("dolphinPlaces").contains(host);
    if (!write([&](const QByteArray &places) { return changed(places, host, name, place, add, link); }))
        return;
    m_set[host] = place;
    if (place != Hidden)
        m_services.settings->setListed(kKnown, host, place == Shown);
}

bool Dolphin::write(const std::function<QByteArray(const QByteArray &)> &how)
{
    QFile file(this->file());
    if (!file.open(QIODevice::ReadOnly))
        return false;
    const QByteArray before = file.readAll();
    file.close();
    const QByteArray after = how(before);
    if (after == before)
        return true;
    QSaveFile save(this->file());
    if (save.open(QIODevice::WriteOnly) && save.write(after) == after.size())
        save.commit();
    return true;
}

QByteArray Dolphin::renamed(QByteArray places, const QString &host, const QString &before, const QString &name)
{
    const auto title = [](const QString &text) { return "<title>" + text.toHtmlEscaped().toUtf8() + "</title>"; };
    const qsizetype at = places.indexOf(host.toLatin1() + "/symbolon</ID>");
    const qsizetype begin = places.lastIndexOf("<bookmark ", at);
    const qsizetype old = begin < 0 ? -1 : places.indexOf(title(before), begin);
    return at < 0 || old < 0 || old > at ? places : places.replace(old, title(before).size(), title(name));
}

QByteArray Dolphin::changed(QByteArray places, const QString &host, const QString &name, Place place, bool add, const QUrl &link)
{
    const QByteArray own = "href=\"symbolon://" + host.toLatin1() + "/\"";
    const QByteArray address = link.isEmpty() ? own : "href=\"" + link.toEncoded().replace("&", "&amp;") + "\"";
    const QByteArray id = host.toLatin1() + "/symbolon</ID>";
    // the address may be another one each time, so the number of the entry counts as well
    qsizetype at = places.indexOf(own);
    if (at < 0)
        at = places.indexOf(id);
    if (at < 0) {
        const qsizetype end = places.lastIndexOf("</xbel>");
        if (place != Shown || !add || end < 0 || !places.contains("xmlns:bookmark="))
            return places;
        const QByteArray entry = " <bookmark " + address + ">\n  <title>" + name.toHtmlEscaped().toUtf8()
            + "</title>\n  <info>\n   <metadata owner=\"http://freedesktop.org\">\n    <bookmark:icon name=\"smartphone\"/>\n   </metadata>\n"
              "   <metadata owner=\"http://www.kde.org\">\n    <ID>"
            + id + "\n    <IsHidden>false</IsHidden>\n   </metadata>\n  </info>\n </bookmark>\n";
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
    if (place == Shown) {
        const qsizetype from = entry.indexOf("href=\"");
        const qsizetype to = entry.indexOf('"', from + 6);
        if (from > 0 && to > 0)
            entry.replace(from, to + 1 - from, address);
        // older versions have given it another number
        const qsizetype number = entry.indexOf("<ID>") + 4;
        if (const qsizetype last = entry.indexOf("/symbolon</ID>", number); number > 4 && last > 0)
            entry.replace(number, last - number, host.toLatin1());
    }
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
