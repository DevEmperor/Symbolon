#include "quickshare.h"

#include "beacon.h"
#include "notifier.h"
#include "quickline.h"
#include "settings.h"
#include "share.h"
#include "tls.h"
#include "transfers.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QMimeDatabase>
#include <QtEndian>

#include <algorithm>
#include <map>

#include <sys/socket.h>
#include <unistd.h>

namespace symbolon {

namespace {
// The first bytes of SHA-256("NearbySharing"), and what stands around a name in the network
const QByteArray kType = "_FC9F5ED42C8A._tcp";
const QByteArray kService = QByteArray::fromHex("fc9f5e");
constexpr auto kPlain = QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals;
constexpr qint64 kPiece = 512 * 1024;
constexpr size_t kMostOpen = 16;     // files that come at the same time
constexpr int kCall = 180'000;       // ms that the phones close by are called

View view(QByteArrayView data) { return {reinterpret_cast<const uint8_t *>(data.data()), size_t(data.size())}; }
QByteArray bytes(View data) { return QByteArray(reinterpret_cast<const char *>(data.data()), qsizetype(data.size())); }

qint64 randomNumber()
{
    const auto raw = randomArray<8>();
    return qint64(qFromBigEndian<quint64>(raw.data()) >> 1);
}

// FileMetadata.Type
int typeOf(const QString &mime)
{
    if (mime.startsWith(QLatin1String("image/")))
        return 1;
    if (mime.startsWith(QLatin1String("video/")))
        return 2;
    if (mime == QLatin1String("application/vnd.android.package-archive"))
        return 3;
    if (mime.startsWith(QLatin1String("audio/")))
        return 4;
    return mime.startsWith(QLatin1String("text/")) || mime == QLatin1String("application/pdf") ? 5 : 0;
}

QString pathIn(const QString &folder, const QString &name)
{
    return safeName(folder.isEmpty() ? name.section(u'/', -1) : folder + u'/' + name.section(u'/', -1));
}
}  // namespace

QuickShare::QuickShare(const Services &services, Around around, quint16 searchPort, QObject *parent)
    : Exchange(services, around, QStringLiteral("quickshare"), parent), m_mdns(kType, searchPort, around.onlyHere), m_beacon(Beacon::make(services.dryRun))
{
    static const char kLetters[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    for (const uint8_t byte : randomArray<4>())
        m_endpoint += kLetters[byte % 36];
    m_random = bytes(randomArray<16>());
    m_running = true;  // sending is always possible
    connect(&m_mdns, &Mdns::changed, this, &QuickShare::look);
    m_quiet.setSingleShot(true);
    m_quiet.setInterval(kCall);
    connect(&m_quiet, &QTimer::timeout, this, [this] { m_beacon->set(false); });
    m_brief.setSingleShot(true);
    m_brief.setInterval(kCall);
    connect(&m_brief, &QTimer::timeout, this, [this] { m_mdns.search(false); });
    if (m_services.settings->on("quickShare"))
        start();
}

QuickShare::~QuickShare()
{
    m_running = false;
    m_mdns.withdraw();
    closeDoor();
    endLines();
    m_threads.waitForDone();
}

void QuickShare::setOn(bool on)
{
    m_services.settings->set(QStringLiteral("quickShare"), on);
    if (on == this->on())
        return;
    if (!on)
        stop();
    else
        start();
    emit changed();
}

void QuickShare::start()
{
    m_problem.clear();
    if (!openDoor())
        m_problem = tr("Quick Share cannot start, because other programs use its ports");
    else
        publish();
}

void QuickShare::stop()
{
    m_problem.clear();
    m_mdns.withdraw();
    closeDoor();
    const std::scoped_lock lock(m_mutex);
    for (const int line : m_guests)
        ::shutdown(line, SHUT_RDWR);
}

// --- finding each other -------------------------------------------------------------------------------------

// EndpointInfo: a version, whether it hides and what it is, 16 random bytes, and a name with its length before
QByteArray QuickShare::about() const
{
    QByteArray name = m_around.name().toUtf8();
    while (name.size() > 100)  // the whole has to fit into one text of the network
        name = QString::fromUtf8(name).chopped(1).toUtf8();
    return char(3 << 1) + m_random + char(name.size()) + name;
}

QuickShare::About QuickShare::readAbout(QByteArrayView data)
{
    About about;
    if (data.size() < 17)
        return about;
    about.good = true;
    about.type = data[0] >> 1 & 7;
    const bool hides = data[0] & 0x10;
    data = data.sliced(17);
    if (!hides) {
        const qsizetype size = data.isEmpty() ? 0 : quint8(data[0]);
        if (data.size() < 1 + size)
            return about;
        about.name = oneLine(QString::fromUtf8(data.sliced(1, size)), 60);
        data = data.sliced(1 + size);
    }
    while (data.size() >= 2 && data.size() >= 2 + quint8(data[1])) {
        if (data[0] == 1)
            about.code = data.sliced(2, quint8(data[1])).toByteArray();
        data = data.sliced(2 + quint8(data[1]));
    }
    return about;
}

void QuickShare::publish()
{
    const QByteArray name = ('\x23' + m_endpoint + kService + QByteArray(2, '\0')).toBase64(kPlain);
    if (!m_mdns.publish(name, m_port, "n=" + about().toBase64(kPlain)))
        m_problem = tr("Another program keeps this PC from being found");
}

void QuickShare::watch(bool on)
{
    m_brief.stop();
    m_mdns.search(on);
    if (!on)
        call(false);
}

void QuickShare::refresh()
{
    // a command of the terminal wants to know it as well, without the page
    if (m_brief.isActive() || !m_mdns.searching())
        m_brief.start();
    if (m_mdns.searching())
        m_mdns.ask();
    m_mdns.search(true);
    if (on())
        publish();
    if (m_calling)
        call(true);
}

void QuickShare::call(bool on)
{
    m_calling = on;
    m_beacon->set(on);
    if (on)
        m_quiet.start();
    else
        m_quiet.stop();
}

void QuickShare::look()
{
    emit devicesChanged();
    if (!m_codeKey)
        return;
    for (const Mdns::Service &service : m_mdns.found()) {
        About about = readAbout(QByteArray::fromBase64(textOf(service), kPlain));
        if (about.code.isEmpty() || service.port == 0)
            continue;
        if (!equalConstantTime(view(about.code), m_codeToken)) {
            // a phone that hides has put its name in there
            const auto name = gcmOpen(m_codeName, m_codeToken, view(about.code));
            if (!name)
                continue;
            about.name = oneLine(QString::fromUtf8(bytes(*name)), 60);
        }
        m_scanned = Scanned{about.name.isEmpty() ? tr("A phone") : about.name, *m_codeKey};
        const auto urls = m_codeUrls;
        const QString text = m_codeText;
        const QString device = QString::fromLatin1(service.name);
        hideCode();
        if (urls.isEmpty())
            sendText(device, text);
        else
            send(device, urls);
        m_scanned.reset();
        return;
    }
}

void QuickShare::showCode(const QList<QUrl> &urls, const QString &text)
{
    if (urls.isEmpty() && text.isEmpty())
        return;
    m_codeKey.emplace();
    m_codeUrls = urls;
    m_codeText = text;
    const View point(m_codeKey->publicKey());
    // the key in its short form, with two bytes for the version before it
    const QByteArray key = QByteArray(2, '\0') + char(2 | (point[64] & 1)) + bytes(point.subspan(1, 32));
    m_codeToken = hkdf(view(key), {}, "advertisingContext", 16);
    m_codeName = hkdf(view(key), {}, "encryptionKey", 16);
    m_code = QStringLiteral("https://quickshare.google/qrcode#key=") + QString::fromLatin1(key.toBase64(kPlain));
    emit codeChanged();
    look();
}

void QuickShare::hideCode()
{
    m_codeKey.reset();
    m_codeUrls.clear();
    m_codeText.clear();
    if (std::exchange(m_code, QString()).isEmpty())
        return;
    emit codeChanged();
}

QByteArray QuickShare::textOf(const Mdns::Service &service)
{
    for (QByteArrayView rest = service.entry; !rest.isEmpty();) {
        const qsizetype size = quint8(rest[0]);
        if (rest.size() < 1 + size)
            break;
        if (const QByteArrayView text = rest.sliced(1, size); text.startsWith("n="))
            return text.sliced(2).toByteArray();
        rest = rest.sliced(1 + size);
    }
    return {};
}

QVariantList QuickShare::devices() const
{
    QList<QPair<About, const Mdns::Service *>> list;
    for (const Mdns::Service &service : m_mdns.found()) {
        const About about = readAbout(QByteArray::fromBase64(textOf(service), kPlain));
        if (about.name.isEmpty() || service.port == 0)
            continue;
        // a phone takes a new name in the network from time to time, and does not always take back the old one
        const auto twin = std::ranges::find_if(list, [&](const auto &one) { return one.first.name == about.name && one.second->address == service.address; });
        if (twin == list.end())
            list += {about, &service};
        else if (service.seen.elapsed() < twin->second->seen.elapsed())
            *twin = {about, &service};
    }
    std::ranges::sort(list, [](const auto &a, const auto &b) { return a.first.name.localeAwareCompare(b.first.name) < 0; });
    QVariantList out;
    for (const auto &[about, service] : std::as_const(list)) {
        const bool small = about.type == 1 || about.type == 2;
        out.append(QVariantMap{{QStringLiteral("key"), QString::fromLatin1(service->name)},
                               {QStringLiteral("name"), about.name},
                               {QStringLiteral("detail"), about.type == 1 ? tr("Phone") : about.type == 2 ? tr("Tablet") : about.type == 3 ? tr("Computer") : QString()},
                               {QStringLiteral("icon"), small ? QStringLiteral("phone") : QStringLiteral("monitor")},
                               {QStringLiteral("small"), small},
                               {QStringLiteral("usable"), true}});
    }
    return out;
}

// --- somebody sends something -------------------------------------------------------------------------------

void QuickShare::serve(int line, const QString &address)
{
    {
        const std::scoped_lock lock(m_mutex);
        m_guests.insert(line);
    }
    {
        std::shared_ptr<Visit> visit;
        QuickLine talk(line, [&] { return !m_running || !on() || (visit && visit->cancelled); });
        if (auto wish = hear(talk, address)) {
            visit = ask(talk, *wish);
            if (visit) {
                const QString problem = take(talk, *wish, *visit);
                end(visit, problem);
                if (!problem.isEmpty())
                    talk.sendSetup(QuickLine::Cancel);
            }
            talk.finish();
        }
    }
    {
        const std::scoped_lock lock(m_mutex);
        m_guests.erase(line);
    }
    leave(line);
    ::close(line);
}

std::optional<QuickShare::Wish> QuickShare::hear(QuickLine &line, const QString &address)
{
    using Event = QuickLine::Event;
    QByteArray about;
    if (!line.welcome(about) || !line.sendPairing())
        return {};
    ProtoReader introduction;
    Event event;
    QElapsedTimer waited;
    waited.start();
    while (!introduction.has(1) && !introduction.has(2) && !introduction.has(4) && !introduction.has(5)) {
        if (waited.hasExpired(30'000) || !on() || !m_running)
            return {};
        event = line.next(1000);
        if (event.what == Event::Nothing)
            continue;
        if (event.what != Event::Bytes || event.type == QuickLine::Cancel)
            return {};
        if (event.type == QuickLine::PairedKeyEncryption)
            line.sendResult();
        else if (event.type == QuickLine::Introduction)
            introduction = ProtoReader(event.data).part(2).part(2);
    }

    // IntroductionFrame { file_metadata = 1 { name = 1, payload_id = 3, size = 4, parent_folder = 7 },
    // text_metadata = 2 { text_title = 2, type = 3 (2 = a link), payload_id = 4, size = 5 },
    // wifi_credentials_metadata = 4 { ssid = 2, payload_id = 4 },
    // app_metadata = 5 { app_name = 1, payload_id = 3, file_name = 5, file_size = 6 } }
    Wish wish;
    wish.offer = std::make_shared<Offer>();
    Offer &offer = *wish.offer;
    offer.who = readAbout(about).name;
    if (offer.who.isEmpty())
        offer.who = tr("Another device");
    offer.address = address;
    offer.pin = line.pin();
    bool good = true;
    const auto add = [&](quint64 id, Thing::Kind kind, const QString &name, quint64 size) {
        good = good && size <= quint64(1) << 50 && !wish.things.contains(qint64(id)) && wish.things.size() < kMostFiles;
        if (!good)
            return;
        wish.things.insert(qint64(id), Thing{.kind = kind, .name = name, .size = qint64(size)});
        if (kind == Thing::File) {
            offer.names += name;
            offer.total += qint64(size);
        }
    };
    for (const QByteArrayView one : introduction.all(1)) {
        const ProtoReader file(one);
        add(file.number(3), Thing::File, pathIn(file.text(7), file.text(1)), file.number(4));
    }
    for (const QByteArrayView one : introduction.all(5)) {
        const ProtoReader app(one);
        const auto ids = app.numbers(3);
        const auto names = app.all(5);
        const auto sizes = app.numbers(6);
        const QString title = app.text(1).replace(u'/', u' ');
        for (qsizetype i = 0; i < ids.size(); ++i) {
            const QString name = ids.size() == 1 ? pathIn({}, title + QStringLiteral(".apk")) : pathIn(title, QString::fromUtf8(names.value(i)));
            add(ids[i], Thing::File, name, i < sizes.size() ? sizes[i] : ids.size() == 1 ? app.number(2) : quint64(-1));
        }
    }
    for (const QByteArrayView one : introduction.all(2)) {
        const ProtoReader text(one);
        const bool link = text.number(3) == 2;
        add(text.number(4), link ? Thing::Link : Thing::Text, text.text(2), text.number(5));
        offer.title = link ? tr("%1 wants to send a link").arg(offer.who) : tr("%1 wants to send a text").arg(offer.who);
        offer.text = oneLine(text.text(2), 200);
    }
    for (const QByteArrayView one : introduction.all(4)) {
        const ProtoReader wifi(one);
        add(wifi.number(4), Thing::Password, oneLine(wifi.text(2), 60), 0);
        offer.title = tr("%1 wants to send the password of a Wi-Fi").arg(offer.who);
        offer.text = oneLine(wifi.text(2), 60);
    }
    if (!offer.names.isEmpty())  // the question is about files then
        offer.title.clear(), offer.text.clear();
    if (!good || wish.things.isEmpty()) {
        line.sendAnswer(QuickLine::UnsupportedType);
        line.finish();
        return {};
    }
    return wish;
}

std::shared_ptr<Exchange::Visit> QuickShare::ask(QuickLine &line, const Wish &wish)
{
    using Event = QuickLine::Event;
    const auto offer = wish.offer;
    bool busy;
    {
        const std::scoped_lock lock(m_mutex);
        busy = m_offer != nullptr;
        if (!busy)
            m_offer = offer;
    }
    if (busy) {
        line.sendAnswer(QuickLine::Reject);
        return {};
    }
    QMetaObject::invokeMethod(this, &QuickShare::question);
    QElapsedTimer waited;
    waited.start();
    auto result = Offer::None;
    while (result == Offer::None) {
        const Event event = line.next(200);
        const bool gone = !m_running || !on() || event.what == Event::Gone || event.what == Event::Bye || event.what == Event::Cancelled || event.type == QuickLine::Cancel;
        const std::scoped_lock lock(m_mutex);
        if (offer->answer == Offer::None && (gone || waited.durationElapsed() > kThink))
            offer->answer = gone ? Offer::Gone : Offer::No;
        result = offer->answer;
        if (result != Offer::None)
            m_offer.reset();
    }
    QMetaObject::invokeMethod(this, &QuickShare::question);  // it is over
    if (result == Offer::Gone)
        return {};
    if (result == Offer::No) {
        line.sendAnswer(waited.durationElapsed() > kThink ? QuickLine::TimedOut : QuickLine::Reject);
        return {};
    }
    if (const QString why = offer->names.isEmpty() ? QString() : cannotTake(offer->folder, offer->total); !why.isEmpty()) {
        QMetaObject::invokeMethod(this, [this, why] { m_services.warn(tr("That did not work"), why); });
        line.sendAnswer(QuickLine::NotEnoughSpace);
        return {};
    }
    std::shared_ptr<Visit> visit;
    {
        const std::scoped_lock lock(m_mutex);
        const auto &first = *wish.things.cbegin();
        visit = add(offer->who, offer->names.size() == 1 ? offer->names.first()
                                : offer->names.size() > 1 ? tr("%n files", nullptr, static_cast<int>(offer->names.size()))
                                : first.kind == Thing::Link ? tr("Link")
                                : first.kind == Thing::Text ? tr("Text")
                                                            : tr("Password of a Wi-Fi"), true);
        for (const Thing &thing : wish.things)
            visit->total += thing.size;
    }
    QMetaObject::invokeMethod(this, &QuickShare::showProgress);
    line.sendAnswer(QuickLine::Accept);
    return visit;
}

QString QuickShare::take(QuickLine &line, Wish &wish, Visit &visit)
{
    using Event = QuickLine::Event;
    struct Coming {
        QFile file;
        Place place;
        ~Coming()
        {
            if (file.isOpen())
                file.remove();
        }
    };
    std::map<qint64, Coming> open;
    Places places{.folder = wish.offer->folder};
    const QString &who = wish.offer->who;
    for (auto left = wish.things.size(); left > 0;) {
        const Event event = line.next(1000);
        if (visit.cancelled)
            return tr("Cancelled");
        if (!m_running || !on())
            return tr("Quick Share was switched off");
        const auto thing = wish.things.find(event.id);
        switch (event.what) {
        case Event::Nothing: continue;
        case Event::Gone: return tr("The connection to %1 was lost").arg(who);
        case Event::Bye: return tr("%1 has stopped sending").arg(who);
        case Event::Cancelled: return tr("%1 has cancelled").arg(who);
        case Event::Bytes:
            if (thing == wish.things.end() || thing->kind == Thing::File) {
                if (event.type == QuickLine::Cancel)
                    return tr("%1 has cancelled").arg(who);
                continue;
            }
            if (thing->here)
                continue;
            thing->here = true;
            visit.done += thing->size;
            --left;
            // WifiCredentials { password = 1 }
            QMetaObject::invokeMethod(this, [this, who, thing = *thing, text = thing->kind == Thing::Password ? ProtoReader(event.data).text(1) : QString::fromUtf8(event.data)] { show(who, thing, text); });
            continue;
        case Event::Piece: break;
        }
        if (thing == wish.things.end() || thing->kind != Thing::File || thing->here)
            continue;
        if (event.at != thing->done || event.data.size() > thing->size - thing->done || (event.last && thing->done + event.data.size() != thing->size))
            return tr("%1 has not sent all of it").arg(who);
        Coming &coming = open[event.id];
        if (!coming.file.isOpen()) {
            const std::scoped_lock lock(m_mutex);
            coming.place = place(places, thing->name);
            coming.file.setFileName(coming.place.path + QStringLiteral(".part"));
            if (open.size() > kMostOpen || !coming.file.open(QIODevice::WriteOnly | QIODevice::NewOnly))
                return tr("The PC cannot save it");
        }
        if (coming.file.write(event.data) != event.data.size() || (event.last && !coming.file.flush()))
            return tr("There is not enough space on the PC");
        thing->done += event.data.size();
        visit.done += event.data.size();
        if (!event.last)
            continue;
        const QString top = coming.place.top;
        coming.file.close();
        if (!coming.file.rename(coming.place.path)) {
            coming.file.remove();
            return tr("The PC cannot save it");
        }
        open.erase(event.id);
        thing->here = true;
        --left;
        const std::scoped_lock lock(m_mutex);
        if (!visit.paths.contains(top))
            visit.paths += top;
    }
    return {};
}

void QuickShare::show(const QString &who, const Thing &thing, const QString &text)
{
    if (text.isEmpty())
        return;
    static int last = 0;
    const QString id = m_id + QStringLiteral("-text-%1").arg(++last % 5);
    if (thing.kind == Thing::Link && isLink(text)) {
        const QUrl url(text.trimmed());
        m_services.notifier->show({.id = id, .title = tr("Link from %1").arg(who), .body = text.trimmed().left(400),
                                   .actions = {{QStringLiteral("open"), tr("Open")}, {QStringLiteral("copy"), tr("Copy")}},
                                   .activated = [url, copy = m_services.copy](const QString &action, const QString &) {
                                       if (action == QLatin1String("copy"))
                                           copy(url.toString());
                                       else
                                           openWithDesktop(url);
                                   }});
        return;
    }
    m_services.copy(text);
    if (thing.kind == Thing::Password)
        m_services.notifier->show({.id = id, .title = tr("Password of the Wi-Fi %1").arg(thing.name), .body = tr("It is on the clipboard")});
    else
        m_services.notifier->show({.id = id, .title = tr("Text from %1").arg(who), .body = text.left(400) + tr("\nIt is on the clipboard")});
}

// --- sending ------------------------------------------------------------------------------------------------

QString QuickShare::nameOf(const QString &device) const
{
    const auto service = m_mdns.found().constFind(device.toLatin1());
    return service == m_mdns.found().cend() ? QString() : readAbout(QByteArray::fromBase64(textOf(*service), kPlain)).name;
}

void QuickShare::begin(const QString &device, const QString &name, std::function<QList<Item>()> items, const QString &text)
{
    const auto service = m_mdns.found().constFind(device.toLatin1());
    const QString who = m_scanned ? m_scanned->name : nameOf(device);
    if (service == m_mdns.found().cend() || who.isEmpty())
        return;
    const Greeting greeting{.endpoint = m_endpoint, .about = about(), .name = m_around.name(), .key = m_scanned ? std::optional(m_scanned->key) : std::nullopt};
    m_threads.start([this, visit = depart(who, name), peer = Peer{service->address, service->port}, greeting, items = std::move(items), text] { deliver(visit, peer, greeting, items(), text); });
}

void QuickShare::deliver(const std::shared_ptr<Visit> &visit, const Peer &peer, const Greeting &greeting, const QList<Item> &items, const QString &text)
{
    if (items.isEmpty())
        return end(visit, tr("Nothing in it can be read"));
    if (items.size() > kMostFiles)
        return end(visit, tr("More than %1 files at once are too many").arg(kMostFiles));
    for (const Item &item : items)
        visit->total += item.size;
    const int socket = dial(peer.address, peer.port, 5);
    if (socket < 0 || !enter(socket, visit)) {
        if (socket >= 0)
            ::close(socket);
        return end(visit, tr("%1 does not answer").arg(visit->who));
    }
    {
        QuickLine line(socket, [&] { return !m_running || visit->cancelled; });
        const QString problem = talk(line, *visit, greeting, items, text);
        end(visit, problem);
        if (!problem.isEmpty()) {
            line.sendSetup(QuickLine::Cancel);
            line.finish();
        }
    }
    leave(socket, visit);
    ::close(socket);
}

QString QuickShare::talk(QuickLine &line, Visit &visit, const Greeting &greeting, const QList<Item> &items, const QString &text)
{
    using Event = QuickLine::Event;
    const QString &who = visit.who;
    if (!line.greet(greeting.endpoint, greeting.about, greeting.name))
        return tr("%1 does not answer").arg(who);
    {
        const std::scoped_lock lock(m_mutex);
        visit.pin = line.pin();
    }
    QMetaObject::invokeMethod(this, &QuickShare::visitsChanged);
    line.sendPairing(greeting.key ? bytes(greeting.key->sign(line.sharedKey())) : QByteArray());

    // what there is, with a number for each
    ProtoWriter introduction;
    QList<qint64> ids;
    for (const Item &item : items) {
        ids += randomNumber();
        ProtoWriter one;
        if (!text.isEmpty()) {
            const bool link = isLink(text);
            one.bytes(2, oneLine(text, 80).toUtf8()).number(3, link ? 2 : 1).number(4, quint64(ids.last())).number(5, quint64(item.size)).number(6, quint64(randomNumber()));
            introduction.part(2, one);
            continue;
        }
        const QString mime = QMimeDatabase().mimeTypeForFile(item.name, QMimeDatabase::MatchExtension).name();
        one.bytes(1, item.name.section(u'/', -1).toUtf8()).number(2, quint64(typeOf(mime))).number(3, quint64(ids.last())).number(4, quint64(item.size)).bytes(5, mime.toUtf8()).number(6, quint64(randomNumber()));
        if (item.name.contains(u'/'))
            one.bytes(7, item.name.section(u'/', 0, -2).toUtf8());
        introduction.part(1, one);
    }

    const auto over = [&](const Event &event) {
        return visit.cancelled || !m_running                                      ? tr("Cancelled")
             : event.what == Event::Gone                                          ? tr("The connection to %1 was lost").arg(who)
             : event.what == Event::Cancelled || event.type == QuickLine::Cancel || event.what == Event::Bye ? tr("%1 has cancelled").arg(who)
                                                                                  : QString();
    };
    QElapsedTimer waited;
    waited.start();
    for (bool introduced = false; visit.waiting;) {
        const Event event = line.next(500);
        if (const QString problem = over(event); !problem.isEmpty())
            return problem;
        if (waited.hasExpired(introduced ? 180'000 : 20'000))
            return introduced ? tr("Nobody has answered on %1").arg(who) : tr("%1 does not answer").arg(who);
        if (event.what != Event::Bytes)
            continue;
        if (event.type == QuickLine::PairedKeyEncryption) {
            line.sendResult();
        } else if (event.type == QuickLine::PairedKeyResult && !introduced) {
            introduced = line.sendSetup(QuickLine::Introduction, 2, introduction);
            waited.start();
        } else if (event.type == QuickLine::Response) {
            switch (ProtoReader(event.data).part(2).part(3).number(1)) {
            case QuickLine::Accept: visit.waiting = false; break;
            case QuickLine::NotEnoughSpace: return tr("There is not enough space on %1").arg(who);
            case QuickLine::UnsupportedType: return tr("%1 cannot take this kind of file").arg(who);
            case QuickLine::TimedOut: return tr("Nobody has answered on %1").arg(who);
            default: return tr("%1 has declined").arg(who);
            }
        }
    }

    for (qsizetype i = 0; i < items.size(); ++i) {
        const Item &item = items[i];
        if (item.path.isEmpty()) {
            if (!line.sendBytes(ids[i], item.data))
                return over({.what = Event::Gone});
            visit.done += item.size;
            continue;
        }
        QFile file(item.path);
        if (!file.open(QIODevice::ReadOnly) || file.size() != item.size)
            return tr("%1 has changed in the meantime").arg(item.name);
        QByteArray piece(kPiece, Qt::Uninitialized);
        for (qint64 at = 0; at <= item.size;) {
            // the last one has nothing in it any more, that is how Android does it as well
            const qint64 n = at < item.size ? file.read(piece.data(), std::min(item.size - at, kPiece)) : 0;
            if (at < item.size && n <= 0)
                return tr("%1 has changed in the meantime").arg(item.name);
            const bool last = at == item.size;
            const bool sent = line.sendPiece(ids[i], item.size, at, QByteArrayView(piece.constData(), n), last);
            if (const QString problem = over(sent ? line.next(0) : Event{.what = Event::Gone}); !problem.isEmpty())
                return problem;
            visit.done += n;
            if (last)
                break;
            at += n;
        }
    }
    return line.finish() ? QString() : over({.what = Event::Gone});
}

}  // namespace symbolon
