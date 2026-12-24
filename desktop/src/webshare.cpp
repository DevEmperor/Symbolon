#include "webshare.h"

#include "channel.h"
#include "crypto.h"
#include "notifier.h"
#include "settings.h"
#include "zip.h"

#include <QBuffer>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QHostAddress>
#include <QImage>
#include <QImageReader>
#include <QJsonDocument>
#include <QMimeDatabase>
#include <QNetworkInterface>
#include <QPainter>
#include <QPointer>
#include <QStorageInfo>
#include <QThreadPool>
#include <QUrlQuery>

#include <ranges>

namespace symbolon {

namespace {
constexpr auto kTime = std::chrono::minutes(10);
constexpr auto kLongest = std::chrono::hours(1);
constexpr qsizetype kHeadLimit = 16 * 1024;
constexpr qsizetype kTextLimit = 64 * 1024;
constexpr qint64 kPiece = 256 * 1024;

enum State { Running, Done, Failed };

// Nobody from outside: the same network, or this PC itself.
bool nearby(const QString &address)
{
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

// What people call the device, as far as its browser says it
QString deviceOf(const QByteArray &agent)
{
    const auto has = [&agent](const char *word) { return agent.contains(word); };
    if (has("iPhone"))
        return WebShare::tr("iPhone");
    if (has("iPad"))
        return WebShare::tr("iPad");
    if (has("Android"))
        return has("Mobile") ? WebShare::tr("Android phone") : WebShare::tr("Android tablet");
    if (has("CrOS"))
        return WebShare::tr("Chromebook");
    if (has("Windows"))
        return WebShare::tr("Windows PC");
    if (has("Macintosh"))
        return WebShare::tr("Mac");
    if (has("Linux"))
        return WebShare::tr("Linux PC");
    return WebShare::tr("Another device");
}

QByteArray statusLine(int status)
{
    switch (status) {
    case 200: return "200 OK";
    case 206: return "206 Partial Content";
    case 301: return "301 Moved Permanently";
    case 400: return "400 Bad Request";
    case 403: return "403 Forbidden";
    case 404: return "404 Not Found";
    case 411: return "411 Length Required";
    case 416: return "416 Range Not Satisfiable";
    case 507: return "507 Insufficient Storage";
    default: return "500 Internal Server Error";
    }
}

QByteArray saveAsHeader(const QString &name)
{
    QByteArray plain;
    for (const QChar c : name)
        plain += c.unicode() >= 0x20 && c.unicode() < 0x7f && c != u'"' && c != u'\\' && c != u'%' ? c.toLatin1() : '_';
    return "Content-Disposition: attachment; filename=\"" + plain + "\"; filename*=UTF-8''" + QUrl::toPercentEncoding(name) + "\r\n";
}

QString iconFor(const QString &name)
{
    const QString type = QMimeDatabase().mimeTypeForFile(name, QMimeDatabase::MatchExtension).name();
    return type.startsWith(QLatin1String("image/")) ? QStringLiteral("image")
         : type.startsWith(QLatin1String("video/")) ? QStringLiteral("video")
         : type.startsWith(QLatin1String("audio/")) ? QStringLiteral("music")
         : type.contains(QLatin1String("zip")) || type.contains(QLatin1String("compressed")) || type.contains(QLatin1String("tar")) ? QStringLiteral("archive")
                                                                                                                                  : QStringLiteral("file");
}
}  // namespace

WebShare::WebShare(const Services &services, Around around, QObject *parent) : QObject(parent), m_services(services), m_around(std::move(around))
{
    m_second.setInterval(1000);
    connect(&m_second, &QTimer::timeout, this, &WebShare::look);
    m_progress.setInterval(200);
    connect(&m_progress, &QTimer::timeout, this, [this] {
        if (!busy())
            m_progress.stop();
        emit visitsChanged();
    });
}

// --- in the main thread -------------------------------------------------------------------------------------

QVariantList WebShare::items() const
{
    QVariantList list;
    for (const Item &item : m_items) {
        const QString icon = item.folder ? QStringLiteral("folder") : iconFor(item.name);
        list.append(QVariantMap{{QStringLiteral("key"), item.id},
                                {QStringLiteral("name"), item.name},
                                {QStringLiteral("detail"), item.folder ? tr("%n files, %1", nullptr, item.files).arg(sizeText(item.size)) : sizeText(item.size)},
                                {QStringLiteral("icon"), icon},
                                {QStringLiteral("picture"), icon == QLatin1String("image") ? QUrl::fromLocalFile(item.path).toString() : QString()}});
    }
    return list;
}

QVariantList WebShare::visits() const
{
    const std::scoped_lock lock(m_mutex);
    QVariantList list;
    for (const auto &visit : m_visits) {
        const int state = visit->state;
        const qint64 done = std::min<qint64>(visit->done, visit->total);
        list.append(QVariantMap{
            {QStringLiteral("key"), visit->id},
            {QStringLiteral("name"), visit->name},
            {QStringLiteral("incoming"), visit->incoming},
            {QStringLiteral("state"), state == Running ? QStringLiteral("running") : state == Done ? QStringLiteral("done") : QStringLiteral("failed")},
            {QStringLiteral("progress"), visit->total > 0 ? double(done) / double(visit->total) : 0.0},
            {QStringLiteral("detail"), state == Running ? tr("%1, %2 of %3").arg(visit->who, sizeText(done), sizeText(visit->total))
                                       : state == Failed ? tr("%1, was not finished").arg(visit->who)
                                       : visit->incoming ? tr("From: %1, %2").arg(visit->who, sizeText(visit->total))
                                                         : tr("To: %1, %2").arg(visit->who, sizeText(visit->total))}});
    }
    return list;
}

bool WebShare::busy() const
{
    const std::scoped_lock lock(m_mutex);
    return std::ranges::any_of(m_visits, [](const auto &visit) { return visit->state == Running; });
}

void WebShare::add(const QList<QUrl> &urls)
{
    for (const QUrl &url : urls) {
        const QFileInfo info(url.toLocalFile());
        if (!info.exists() || !info.isReadable() || std::ranges::find(m_items, info.absoluteFilePath(), &Item::path) != m_items.end())
            continue;
        Item item{.id = ++m_lastId, .path = info.absoluteFilePath(), .name = info.fileName(), .folder = info.isDir(), .size = info.size()};
        if (item.folder) {
            item.size = 0;
            const QList<LocalFile> files = localFiles({url});
            for (const LocalFile &file : files)
                item.size += file.size;
            item.files = static_cast<int>(files.size());
        }
        m_items.append(item);
    }
    if (!m_items.isEmpty() && !m_on)
        start();
    else
        publish();
}

void WebShare::chooseFiles()
{
    auto *dialog = new QFileDialog(nullptr, tr("Files to share"));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::filesSelected, this, [this, dialog] { add(dialog->selectedUrls()); });
    dialog->open();
}

void WebShare::chooseFolder()
{
    auto *dialog = new QFileDialog(nullptr, tr("Folder to share"));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::Directory);
    dialog->setOption(QFileDialog::ShowDirsOnly);
    connect(dialog, &QFileDialog::fileSelected, this, [this](const QString &folder) { add({QUrl::fromLocalFile(folder)}); });
    dialog->open();
}

void WebShare::remove(int item)
{
    m_items.removeIf([item](const Item &entry) { return entry.id == item; });
    publish();
}

void WebShare::clear()
{
    stop();
    m_items.clear();
    m_text.clear();
    m_receive = false;
    {
        const std::scoped_lock lock(m_mutex);
        m_visits.removeIf([](const auto &visit) { return visit->state != Running; });
    }
    publish();
    emit visitsChanged();
}

void WebShare::setText(const QString &text)
{
    if (text == m_text)
        return;
    m_text = text.left(kTextLimit);
    publish();
}

void WebShare::setReceive(bool on)
{
    if (on == m_receive)
        return;
    m_receive = on;
    publish();
}

void WebShare::start()
{
    m_until.setRemainingTime(kTime);
    if (!m_on) {
        // an old link does not open anything new
        const auto bytes = randomArray<16>();
        m_secret = QByteArray(reinterpret_cast<const char *>(bytes.data()), bytes.size()).toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals);
        m_on = true;
        m_second.start();
    }
    publish();
}

void WebShare::stop()
{
    if (!m_on)
        return;
    m_on = false;
    m_second.stop();
    m_until.setRemainingTime(0);
    publish();
}

void WebShare::more()
{
    m_until.setRemainingTime(std::min<std::chrono::nanoseconds>(m_until.remainingTimeAsDuration() + kTime, kLongest));
    emit tick();
}

int WebShare::left() const { return m_on ? static_cast<int>((m_until.remainingTime() + 999) / 1000) : 0; }

void WebShare::look()
{
    if (m_until.hasExpired()) {
        // what is under way is still finished
        if (!busy())
            return stop();
        m_until.setRemainingTime(std::chrono::seconds(20));
    }
    emit tick();
}

void WebShare::publish()
{
    ++m_version;
    std::shared_ptr<Shelf> shelf;
    if (m_on) {
        shelf = std::make_shared<Shelf>();
        *shelf = {m_secret, m_items, m_text, m_receive, m_version, m_around.name(), m_around.folder()};
    }
    {
        const std::scoped_lock lock(m_mutex);
        m_shelf = shelf;
    }
    emit tick();
    emit changed();
}

QString WebShare::link() const
{
    if (!m_on)
        return {};
    const QStringList all = m_around.addresses();
    if (all.isEmpty())
        return {};
    return QStringLiteral("http://%1:%2/%3/").arg(all.contains(m_address) ? m_address : all.first()).arg(m_around.port).arg(QString::fromLatin1(m_secret));
}

int WebShare::addressCount() const { return static_cast<int>(m_around.addresses().size()); }

void WebShare::nextAddress()
{
    const QStringList all = m_around.addresses();
    if (all.isEmpty())
        return;
    m_address = all[(std::max<qsizetype>(0, all.indexOf(m_address)) + 1) % all.size()];
    emit changed();
}

void WebShare::copyLink()
{
    if (m_on)
        m_services.copy(link());
}

std::shared_ptr<WebShare::Visit> WebShare::find(const QString &visit) const
{
    const std::scoped_lock lock(m_mutex);
    const auto found = std::ranges::find_if(m_visits, [&](const auto &one) { return QString::number(one->id) == visit; });
    return found == m_visits.end() ? nullptr : *found;
}

void WebShare::open(const QString &visit)
{
    if (const auto found = find(visit); found && found->state == Done && !found->path.isEmpty())
        openWithDesktop(QUrl::fromLocalFile(found->path));
}

void WebShare::showInFolder(const QString &visit)
{
    if (const auto found = find(visit); found && found->state == Done && !found->path.isEmpty())
        showInFileManager({found->path});
}

void WebShare::arrived(const std::shared_ptr<Visit> &visit)
{
    const QString key = QString::number(visit->id);
    m_services.notifier->show({.id = QStringLiteral("web-") + key,
                               .title = visit->name,
                               .body = tr("From: %1. It is in %2").arg(visit->who, QFileInfo(visit->path).dir().dirName()),
                               .icon = QStringLiteral("net.devemperor.Symbolon"),
                               .actions = {{QStringLiteral("default"), tr("Open")}, {QStringLiteral("folder"), tr("Show in folder")}},
                               .activated = [self = QPointer(this), key](const QString &action, const QString &) {
                                   if (!self)
                                       return;
                                   if (action == QLatin1String("folder"))
                                       self->showInFolder(key);
                                   else
                                       self->open(key);
                               }});
}

// --- in the thread of a connection -----------------------------------------------------------------------------

std::optional<WebShare::Request> WebShare::readRequest(PlainSocket &socket)
{
    QByteArray head;
    qsizetype end = -1;
    char piece[4096];
    const QDeadlineTimer patience(std::chrono::seconds(20));
    while (end < 0) {
        const qint64 n = socket.read(piece, sizeof piece);
        if (n <= 0 || patience.hasExpired())
            return {};
        const qsizetype before = std::max<qsizetype>(0, head.size() - 3);
        head.append(piece, n);
        end = head.indexOf("\r\n\r\n", before);
        if (end < 0 && head.size() > kHeadLimit)
            return {};
    }
    Request request;
    request.rest = head.mid(end + 4);
    const QList<QByteArray> lines = head.left(end).split('\n');
    const QList<QByteArray> first = lines.first().trimmed().split(' ');
    if (first.size() != 3 || !first[2].startsWith("HTTP/1.") || !first[1].startsWith('/'))
        return {};
    request.verb = first[0];
    const qsizetype mark = first[1].indexOf('?');
    request.path = QUrl::fromPercentEncoding(mark < 0 ? first[1] : first[1].left(mark));
    request.query = mark < 0 ? QString() : QString::fromLatin1(first[1].mid(mark + 1));
    for (const QByteArray &line : lines | std::views::drop(1)) {
        if (const qsizetype colon = line.indexOf(':'); colon > 0)
            request.headers.insert(line.left(colon).trimmed().toLower(), line.mid(colon + 1).trimmed());
    }
    request.who = deviceOf(request.headers.value("user-agent"));
    return request;
}

void WebShare::answer(PlainSocket &socket, const Request &request, int status, const QByteArray &type, const QByteArray &body, const QByteArray &more)
{
    QByteArray out = "HTTP/1.1 " + statusLine(status) + "\r\nContent-Type: " + type + "\r\nContent-Length: " + QByteArray::number(body.size())
                     + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nX-Robots-Tag: noindex\r\nConnection: close\r\n" + more + "\r\n";
    if (request.verb != "HEAD")
        out += body;
    if (socket.write(out))
        socket.finish();
}

void WebShare::serve(PlainSocket &socket, const QString &address)
{
    socket.setTimeout(20);
    auto request = readRequest(socket);
    if (!request)
        return;
    std::shared_ptr<const Shelf> shelf;
    {
        const std::scoped_lock lock(m_mutex);
        shelf = m_shelf;
    }
    const auto nothing = [&] {
        answer(socket, *request, 404, "text/html; charset=utf-8",
               "<!doctype html><meta name=viewport content='width=device-width'><meta name=color-scheme content='light dark'><title>Symbolon</title>"
               "<body style='font:17px system-ui;display:grid;place-content:center;min-height:90vh;margin:0;padding:24px;text-align:center'>"
               "<h1 style='font-size:22px;margin:0 0 8px'>Nothing is shared here</h1>The link has ended. Ask for a new one on the PC");
    };
    const QByteArray path = request->path.toUtf8();
    const QByteArray given = path.mid(1, 22);
    if (!shelf || given.size() != shelf->secret.size() || !equalConstantTime(View(reinterpret_cast<const uint8_t *>(given.constData()), size_t(given.size())), View(reinterpret_cast<const uint8_t *>(shelf->secret.constData()), size_t(shelf->secret.size())))
        || !nearby(address))
        return nothing();
    request->secret = shelf->secret;
    // the rest of the address
    const QString place = request->path.mid(1 + shelf->secret.size());
    if (place.isEmpty())
        return answer(socket, *request, 301, "text/plain", {}, "Location: /" + shelf->secret + "/\r\n");
    const QStringList parts = place.mid(1).split(u'/');
    const bool reading = request->verb != "POST";
    socket.setTimeout(600);

    if (parts.first().isEmpty() && reading) {
        return answer(socket, *request, 200, "text/html; charset=utf-8", page(*shelf),
                      "Content-Security-Policy: default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; font-src 'self'; "
                      "form-action 'none'; frame-ancestors 'none'; base-uri 'none'\r\n");
    }
    if (parts.first() == QLatin1String("state") && reading) {
        const QJsonObject state{{QStringLiteral("version"), shelf->version}, {QStringLiteral("free"), shelf->receive ? QStringLiteral("%1").arg(QStorageInfo(shelf->folder).bytesAvailable()) : QString()}};
        return answer(socket, *request, 200, "application/json", QJsonDocument(state).toJson(QJsonDocument::Compact));
    }
    if (parts.first() == QLatin1String("font") && reading) {
        QFile font(QStringLiteral(":/design/fonts/commissioner-%1.ttf").arg(parts.value(1).toInt()));
        if (!font.open(QIODevice::ReadOnly))
            return nothing();
        return answer(socket, *request, 200, "font/ttf", font.readAll());
    }
    if (parts.first() == QLatin1String("all") && reading && !shelf->items.isEmpty())
        return downloadZip(socket, *request, shelf->items, tr("From %1").arg(shelf->name) + QStringLiteral(".zip"));
    if (parts.first() == QLatin1String("up") && !reading)
        return upload(socket, *request, *shelf);
    if ((parts.first() == QLatin1String("file") || parts.first() == QLatin1String("small")) && reading) {
        const auto item = std::ranges::find(shelf->items, parts.value(1).toInt(), &Item::id);
        if (item == shelf->items.end())
            return nothing();
        if (parts.first() == QLatin1String("small")) {
            const QByteArray picture = smallPicture(*item);
            return picture.isEmpty() ? nothing() : answer(socket, *request, 200, "image/jpeg", picture);
        }
        if (item->folder)
            return downloadZip(socket, *request, {*item}, item->name + QStringLiteral(".zip"));
        return download(socket, *request, *item);
    }
    nothing();
}

QByteArray WebShare::page(const Shelf &shelf) const
{
    static const QString form = [] {
        QFile file(QStringLiteral(":/web/page.html"));
        return file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()) : QString();
    }();
    static const QHash<QString, QString> signs{
        {QStringLiteral("file"), QStringLiteral("<path d='M13.5 3h-6A2.5 2.5 0 0 0 5 5.500v13A2.500 2.500 0 0 0 7.500 21h9a2.500 2.500 0 0 0 2.500-2.500V8.500z'/><path d='M13.500 3v5.500H19'/>")},
        {QStringLiteral("folder"), QStringLiteral("<path d='M3.500 7A2.500 2.500 0 0 1 6 4.500h3.200l2.300 2.500H18A2.500 2.500 0 0 1 20.500 9.500V17a2.500 2.500 0 0 1-2.500 2.500H6A2.500 2.500 0 0 1 3.500 17z'/>")},
        {QStringLiteral("image"), QStringLiteral("<rect x='3.500' y='4.500' width='17' height='15' rx='2.500'/><circle cx='9' cy='9.700' r='1.600'/><path d='M4 17l4.700-4.300 3.300 3 3-2.700 5 4.500'/>")},
        {QStringLiteral("video"), QStringLiteral("<rect x='3.500' y='5' width='17' height='14' rx='2.500'/><path d='M10.300 9.200v5.600l4.700-2.800z'/>")},
        {QStringLiteral("music"), QStringLiteral("<circle cx='7.500' cy='17.500' r='2.500'/><circle cx='17' cy='15.500' r='2.500'/><path d='M10 17.500V6.500l9.500-2v11'/>")},
        {QStringLiteral("archive"), QStringLiteral("<rect x='3.500' y='4.500' width='17' height='5' rx='1.500'/><path d='M5 9.500V17a2.500 2.500 0 0 0 2.500 2.500h9A2.500 2.500 0 0 0 19 17V9.500M10 13.500h4'/>")},
        {QStringLiteral("receive"), QStringLiteral("<path d='M12 4v10.500M7.700 10.500l4.300 4.300 4.300-4.300M4.500 19.500h15'/>")},
        {QStringLiteral("send"), QStringLiteral("<path d='M12 15V4.500M7.700 8.700L12 4.500l4.300 4.200M4.500 19.500h15'/>")},
        {QStringLiteral("copy"), QStringLiteral("<rect x='8.500' y='8.500' width='11.500' height='12' rx='2.500'/><path d='M15.500 8.500V6A2.500 2.500 0 0 0 13 3.500H6.500A2.500 2.500 0 0 0 4 6v7a2.500 2.500 0 0 0 2.500 2.500h2'/>")}};
    const auto sign = [](const QString &name, int size = 24) { return QStringLiteral("<svg width=\"%1\" height=\"%1\" viewBox=\"0 0 24 24\" aria-hidden=\"true\">%2</svg>").arg(size).arg(signs.value(name)); };
    const auto safe = [](const QString &text) { return text.toHtmlEscaped(); };

    QString items;
    for (const Item &item : shelf.items) {
        const QString icon = item.folder ? QStringLiteral("folder") : iconFor(item.name);
        const QString plate = icon == QLatin1String("image") ? QStringLiteral("<img src=\"small/%1\" alt=\"\" loading=\"lazy\">").arg(item.id) : sign(icon);
        items += QStringLiteral("<a class=\"row\" href=\"file/%1/%2\" download><span class=\"plate\">%3</span><span class=\"said\"><b>%4</b><small>%5</small></span>%6</a>")
                     .arg(QString::number(item.id), QString::fromLatin1(QUrl::toPercentEncoding(item.name + (item.folder ? QStringLiteral(".zip") : QString()))), plate, safe(item.name),
                          item.folder ? tr("Folder with %n files, %1", nullptr, item.files).arg(sizeText(item.size)) : sizeText(item.size), sign(QStringLiteral("receive")));
    }
    if (!items.isEmpty())
        items = QStringLiteral("<div class=\"group\">") + items + QStringLiteral("</div>");
    if (shelf.items.size() > 1)
        items += QStringLiteral("<a class=\"main\" href=\"all\" download>%1<span>%2</span></a>").arg(sign(QStringLiteral("receive"), 21), tr("Download everything as a ZIP"));
    QString text;
    if (!shelf.text.trimmed().isEmpty()) {
        text = QStringLiteral("<div class=\"words\"><pre id=\"words\">%1</pre><button class=\"main quiet\" id=\"copy\">%2<span>%3</span></button></div>")
                   .arg(safe(shelf.text), sign(QStringLiteral("copy"), 21), tr("Copy the text"));
    }
    QString upload;
    if (shelf.receive) {
        upload = QStringLiteral("<h2>%1</h2><div class=\"drop\" id=\"drop\">%2<p>%3</p><button class=\"main\" id=\"pick\">%4</button><input type=\"file\" id=\"files\" multiple hidden></div><div class=\"group\" id=\"sent\" aria-live=\"polite\"></div>")
                     .arg(tr("Send something to %1").arg(safe(shelf.name)), sign(QStringLiteral("send"), 32), tr("Photos, videos or any other files, up to the space that is free on the PC"), tr("Choose files"));
    }
    const bool only = shelf.receive && shelf.items.isEmpty() && text.isEmpty();
    // everything at once, so that nothing in a name or a text is taken for a placeholder
    const QHash<QString, QString> values{{QStringLiteral("version"), QString::number(shelf.version)},
                                         {QStringLiteral("name"), safe(shelf.name)},
                                         {QStringLiteral("title"), only ? tr("%1 takes your files").arg(safe(shelf.name)) : shelf.items.isEmpty() && text.isEmpty() ? tr("There is nothing here yet") : tr("%1 has something for you").arg(safe(shelf.name))},
                                         {QStringLiteral("text"), text},
                                         {QStringLiteral("items"), items},
                                         {QStringLiteral("upload"), upload}};
    QString out;
    qsizetype at = 0;
    for (qsizetype mark; (mark = form.indexOf(QLatin1String("{{"), at)) >= 0;) {
        const qsizetype end = form.indexOf(QLatin1String("}}"), mark);
        out += QStringView(form).mid(at, mark - at) + values.value(form.mid(mark + 2, end - mark - 2));
        at = end + 2;
    }
    return (out + QStringView(form).mid(at)).toUtf8();
}

QByteArray WebShare::smallPicture(const Item &item)
{
    QImageReader reader(item.path);
    reader.setAutoTransform(true);
    const QSize size = reader.size();
    if (!size.isValid() || size.width() > 20'000 || size.height() > 20'000)
        return {};
    reader.setScaledSize(size.scaled(200, 200, Qt::KeepAspectRatioByExpanding).boundedTo(size));
    QByteArray jpeg;
    QBuffer buffer(&jpeg);
    const QImage image = reader.read();
    if (image.isNull())
        return {};
    QImage flat(image.size(), QImage::Format_RGB32);
    flat.fill(Qt::white);
    QPainter(&flat).drawImage(0, 0, image);
    flat.save(&buffer, "JPEG", 80);
    return jpeg;
}

// False after somebody has pressed "Stop sharing"
bool WebShare::going(const QByteArray &secret) const
{
    const std::scoped_lock lock(m_mutex);
    return m_shelf && m_shelf->secret == secret;
}

std::shared_ptr<WebShare::Visit> WebShare::begin(const Request &request, const QString &name, qint64 total, bool incoming)
{
    const QString who = request.who;
    std::shared_ptr<Visit> visit;
    {
        const std::scoped_lock lock(m_mutex);
        // the same file for the same device again, or the rest of it
        const auto found = std::ranges::find_if(m_visits, [&](const auto &one) { return !incoming && !one->incoming && one->name == name && one->who == who && one->total == total; });
        if (found != m_visits.end()) {
            visit = *found;
        } else {
            static std::atomic<int> last = 0;
            visit = std::make_shared<Visit>();
            visit->id = ++last;
            visit->incoming = incoming;
            visit->name = name;
            visit->who = who;
            visit->total = total;
            m_visits.prepend(visit);
            while (m_visits.size() > 60 && m_visits.last()->state != Running)
                m_visits.removeLast();
        }
        visit->state = Running;
        ++visit->running;
    }
    QMetaObject::invokeMethod(this, [this] {
        m_progress.start();
        emit visitsChanged();
    });
    return visit;
}

void WebShare::end(const std::shared_ptr<Visit> &visit, bool good)
{
    if (--visit->running <= 0)
        visit->state = good ? Done : Failed;
    QMetaObject::invokeMethod(this, [this, visit, good] {
        emit visitsChanged();
        if (good && visit->incoming)
            arrived(visit);
    });
}

void WebShare::download(PlainSocket &socket, const Request &request, const Item &item)
{
    QFile file(item.path);
    if (!file.open(QIODevice::ReadOnly))
        return answer(socket, request, 404, "text/plain; charset=utf-8", tr("This file is no longer there").toUtf8());
    const qint64 size = file.size();
    qint64 from = 0;
    qint64 to = size - 1;
    bool part = false;
    // the rest of a download that was interrupted
    if (const QByteArray range = request.headers.value("range"); range.startsWith("bytes=") && !range.contains(',')) {
        const QList<QByteArray> ends = range.mid(6).split('-');
        bool a = false;
        bool b = false;
        const qint64 first = ends.value(0).toLongLong(&a);
        const qint64 last = ends.value(1).toLongLong(&b);
        if (ends.size() == 2 && (a || b)) {
            part = true;
            from = a ? first : std::max<qint64>(0, size - last);
            to = a && b ? std::min(last, size - 1) : size - 1;
            if (from >= size || from > to)
                return answer(socket, request, 416, "text/plain", {}, "Content-Range: bytes */" + QByteArray::number(size) + "\r\n");
        }
    }
    const qint64 length = to - from + 1;
    QByteArray head = "HTTP/1.1 " + statusLine(part ? 206 : 200) + "\r\nContent-Type: " + QMimeDatabase().mimeTypeForFile(item.name, QMimeDatabase::MatchExtension).name().toLatin1()
                      + "\r\nContent-Length: " + QByteArray::number(length) + "\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n"
                      + saveAsHeader(item.name);
    if (part)
        head += "Content-Range: bytes " + QByteArray::number(from) + '-' + QByteArray::number(to) + '/' + QByteArray::number(size) + "\r\n";
    if (!socket.write(head + "\r\n"))
        return;
    if (request.verb == "HEAD")
        return socket.finish();

    const auto visit = begin(request, item.name, size, false);
    visit->done = from;
    bool good = file.seek(from);
    QByteArray piece(kPiece, Qt::Uninitialized);
    for (qint64 left = length; good && left > 0;) {
        const qint64 n = file.read(piece.data(), std::min(left, kPiece));
        good = n > 0 && going(request.secret) && socket.write(QByteArrayView(piece.constData(), n));
        left -= n;
        visit->done += std::max<qint64>(0, n);
    }
    if (good)
        socket.finish();
    end(visit, good);
}

void WebShare::downloadZip(PlainSocket &socket, const Request &request, const QList<Item> &items, const QString &name)
{
    QList<QUrl> urls;
    for (const Item &item : items)
        urls += QUrl::fromLocalFile(item.path);
    QList<LocalFile> files = localFiles(urls);
    // two files of the same name out of different folders
    QSet<QString> taken;
    for (LocalFile &file : files) {
        file.name = freeName(file.name, [&taken](const QString &candidate) { return taken.contains(candidate); });
        taken.insert(file.name);
    }
    const Zip zip(files);
    if (!socket.write("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: " + QByteArray::number(zip.size())
                      + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n" + saveAsHeader(name) + "\r\n"))
        return;
    if (request.verb == "HEAD")
        return socket.finish();
    const auto visit = begin(request, name, zip.size(), false);
    visit->done = 0;
    const bool good = zip.write([&](QByteArrayView piece) {
        visit->done += piece.size();
        return going(request.secret) && socket.write(piece);
    });
    if (good)
        socket.finish();
    end(visit, good);
}

void WebShare::upload(PlainSocket &socket, const Request &request, const Shelf &shelf)
{
    const auto refuse = [&](int status, const QString &reason) { answer(socket, request, status, "text/plain; charset=utf-8", reason.toUtf8()); };
    if (!shelf.receive)
        return refuse(403, tr("The PC does not take any files"));
    bool known = false;
    const qint64 size = request.headers.value("content-length").toLongLong(&known);
    if (!known || size < 0)
        return refuse(411, tr("The browser does not say how large the file is"));
    if (!QDir().mkpath(shelf.folder) || !QFileInfo(shelf.folder).isWritable())
        return refuse(500, tr("The PC cannot save it"));
    if (QStorageInfo(shelf.folder).bytesAvailable() < size + 64 * 1024 * 1024)
        return refuse(507, tr("There is not enough space on the PC"));
    // only a name, never a folder
    QString wanted = QUrlQuery(request.query).queryItemValue(QStringLiteral("name"), QUrl::FullyDecoded);
    wanted = harmless(wanted.section(u'/', -1).section(u'\\', -1));
    while (wanted.startsWith(u'.'))
        wanted.remove(0, 1);
    if (wanted.isEmpty())
        wanted = QStringLiteral("file");

    QFile file;
    QString path;
    {
        // two at the same time do not take the same name
        static std::mutex naming;
        const std::scoped_lock lock(naming);
        path = shelf.folder + u'/' + freeName(shelf.folder, wanted);
        file.setFileName(path + QStringLiteral(".part"));
        if (!file.open(QIODevice::WriteOnly | QIODevice::NewOnly))
            return refuse(500, tr("The PC cannot save it"));
    }
    if (request.headers.value("expect").toLower() == "100-continue")
        socket.write("HTTP/1.1 100 Continue\r\n\r\n");
    const auto visit = begin(request, QFileInfo(path).fileName(), size, true);
    socket.setTimeout(60);
    qint64 left = size;
    bool good = true;
    const auto take = [&](const char *data, qint64 n) {
        n = std::min(n, left);
        good = file.write(data, n) == n;
        left -= n;
        visit->done += n;
    };
    take(request.rest.constData(), request.rest.size());
    QByteArray piece(kPiece, Qt::Uninitialized);
    bool lost = false;
    while (good && left > 0) {
        const qint64 n = socket.read(piece.data(), std::min<qint64>(kPiece, left));
        if (n <= 0) {
            lost = true;
            break;
        }
        take(piece.constData(), n);
        lost = !going(request.secret);
        if (lost)
            break;
    }
    good = good && !lost && file.flush();
    file.close();
    if (good && !file.rename(path))
        good = false;
    if (!good)
        file.remove();
    visit->path = path;
    end(visit, good);
    if (good)
        answer(socket, request, 200, "text/plain; charset=utf-8", "ok");
    else if (!lost)
        refuse(507, tr("There is not enough space on the PC"));
}

}  // namespace symbolon
