#include "exchange.h"

#include "dialogs.h"
#include "http.h"
#include "notifier.h"
#include "transfers.h"

#include <QClipboard>
#include <QDir>
#include <QFileInfo>
#include <QGuiApplication>
#include <QHostAddress>
#include <QPointer>
#include <QStorageInfo>

#include <algorithm>

#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

namespace symbolon {

namespace {
constexpr size_t kMostConnections = 12;
}

QString oneLine(const QString &text, int most)
{
    QString line = text.simplified();
    line.removeIf([](QChar c) { return c.category() == QChar::Other_Control || c.category() == QChar::Other_Format; });
    return line.size() > most ? line.left(most - 1) + u'…' : line;
}

QString safeName(const QString &name)
{
    QStringList parts;
    for (QString part : harmless(QString(name).replace(u'\\', u'/')).split(u'/')) {
        while (part.startsWith(u'.'))
            part.remove(0, 1);
        parts += part.trimmed().isEmpty() ? QStringLiteral("file") : part;
    }
    return parts.join(u'/');
}

Exchange::Exchange(const Services &services, Around around, const QString &id, QObject *parent) : QObject(parent), m_services(services), m_around(std::move(around)), m_id(id)
{
    m_threads.setMaxThreadCount(16);
    m_progress.setInterval(200);
    connect(&m_progress, &QTimer::timeout, this, [this] {
        const std::scoped_lock lock(m_mutex);
        if (std::ranges::none_of(m_visits, [](const auto &visit) { return visit->state == Running; }))
            m_progress.stop();
        QMetaObject::invokeMethod(this, &Exchange::visitsChanged, Qt::QueuedConnection);
    });
}

// --- the door -----------------------------------------------------------------------------------------------

bool Exchange::openDoor()
{
    // The app itself may run here as well. The others are told the port, so the next one is just as good
    int listener = -1;
    for (quint16 port = m_around.port; listener < 0 && port < m_around.port + 4; ++port) {
        listener = ::socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
        const int yes = 1;
        setsockopt(listener, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof yes);
        sockaddr_in address{};
        address.sin_family = AF_INET;
        address.sin_port = htons(port);
        address.sin_addr.s_addr = htonl(m_around.onlyHere ? INADDR_LOOPBACK : INADDR_ANY);
        if (::bind(listener, reinterpret_cast<sockaddr *>(&address), sizeof address) != 0 || ::listen(listener, 16) != 0) {
            ::close(listener);
            listener = -1;
        }
        m_port = port;
    }
    if (listener < 0)
        return false;
    m_listener = listener;
    m_acceptor = std::thread([this, listener] { accept(listener); });
    return true;
}

void Exchange::closeDoor()
{
    const int listener = m_listener.exchange(-1);
    if (listener < 0)
        return;
    ::shutdown(listener, SHUT_RDWR);
    m_acceptor.join();
    ::close(listener);
}

void Exchange::accept(int listener)
{
    while (m_listener == listener) {
        sockaddr_in from{};
        socklen_t size = sizeof from;
        const int line = ::accept4(listener, reinterpret_cast<sockaddr *>(&from), &size, SOCK_CLOEXEC);
        if (line < 0) {
            if (m_listener == listener)
                std::this_thread::sleep_for(std::chrono::milliseconds(50));
            continue;
        }
        const QString address = QHostAddress(ntohl(from.sin_addr.s_addr)).toString();
        bool full;
        {
            const std::scoped_lock lock(m_mutex);
            full = m_lines.size() >= kMostConnections;
        }
        if (full || !nearby(address) || !enter(line)) {
            ::close(line);
            continue;
        }
        m_threads.start([this, line, address] { serve(line, address); });
    }
}

bool Exchange::enter(int line, const std::shared_ptr<Visit> &visit)
{
    const std::scoped_lock lock(m_mutex);
    if (!m_running || (visit && visit->cancelled))
        return false;
    m_lines.insert(line);
    if (visit)
        visit->lines.insert(line);
    return true;
}

void Exchange::leave(int line, const std::shared_ptr<Visit> &visit)
{
    const std::scoped_lock lock(m_mutex);
    m_lines.erase(line);
    if (visit)
        visit->lines.erase(line);
}

void Exchange::endLines()
{
    const std::scoped_lock lock(m_mutex);
    for (const int line : m_lines)
        ::shutdown(line, SHUT_RDWR);
    m_answered.notify_all();
}

// --- receiving ----------------------------------------------------------------------------------------------

Exchange::Place Exchange::place(Places &places, const QString &wanted)
{
    QString name = wanted;
    if (const qsizetype slash = name.indexOf(u'/'); slash > 0) {
        const QString top = name.left(slash);
        if (!places.tops.contains(top))
            places.tops[top] = freeName(places.folder, top);
        name = places.tops[top] + name.mid(slash);
        QDir().mkpath(QFileInfo(places.folder + u'/' + name).path());
    }
    name = freeName(places.folder, name);
    return {places.folder + u'/' + name, places.folder + u'/' + name.section(u'/', 0, 0)};
}

QString Exchange::cannotTake(const QString &folder, qint64 total) const
{
    if (!QDir().mkpath(folder) || !QFileInfo(folder).isWritable())
        return tr("The folder %1 cannot be written").arg(folder);
    if (QStorageInfo(folder).bytesAvailable() < total + 64 * 1024 * 1024)
        return tr("There is not enough space on the PC");
    return {};
}

void Exchange::question()
{
    std::shared_ptr<Offer> offer;
    {
        const std::scoped_lock lock(m_mutex);
        offer = m_offer && m_offer->answer == Offer::None ? m_offer : nullptr;
    }
    if (!offer)
        return closeQuestion();
    const int count = static_cast<int>(offer->names.size());
    const QString title = !offer->title.isEmpty() ? offer->title
                        : offer->isText           ? tr("%1 sends a text").arg(offer->who)
                        : count == 1              ? tr("%1 wants to send a file").arg(offer->who)
                                                  : tr("%1 wants to send %n files", nullptr, count).arg(offer->who);
    QString detail = offer->text.size() > 400 ? offer->text.left(399) + u'…' : offer->text;
    if (count > 0 && !offer->isText) {
        detail = offer->names.mid(0, 3).join(QStringLiteral(", "));
        if (count > 3)
            detail = tr("%1 and %n more", nullptr, count - 3).arg(detail);
        detail += QStringLiteral(", ") + sizeText(offer->total);
    }
    const QString pin = offer->pin.isEmpty() ? QString() : tr("The other device shows the PIN %1").arg(offer->pin);
    m_asking = {{QStringLiteral("title"), title}, {QStringLiteral("detail"), detail}, {QStringLiteral("pin"), pin}, {QStringLiteral("text"), offer->isText}};
    emit askingChanged();
    const auto answer = [self = QPointer(this)](bool yes) {
        if (self)
            self->answer(yes);
    };
    QStringList lines{detail, pin};
    lines.removeAll(QString());
    m_services.notifier->show({.id = m_id + QStringLiteral("-ask"), .title = title, .body = lines.join(u'\n'),
                               .actions = {{QStringLiteral("yes"), offer->isText ? tr("Copy") : tr("Accept")}, {QStringLiteral("no"), offer->isText ? tr("Close") : tr("Decline")}},
                               .urgent = true, .stays = true,
                               .activated = [answer](const QString &action, const QString &) {
                                   if (action != QLatin1String("default"))
                                       answer(action == QLatin1String("yes"));
                               },
                               .dismissed = [answer] { answer(false); }});
}

void Exchange::closeQuestion()
{
    m_services.notifier->close(m_id + QStringLiteral("-ask"));
    m_asking.clear();
    emit askingChanged();
}

void Exchange::answer(bool yes)
{
    QString text;
    {
        const std::scoped_lock lock(m_mutex);
        if (!m_offer || m_offer->answer != Offer::None)
            return;
        // a text has been read by now, whatever happens to it
        m_offer->answer = yes || m_offer->isText ? Offer::Yes : Offer::No;
        m_offer->folder = m_around.folder();
        if (yes && m_offer->isText)
            text = m_offer->text;
        m_answered.notify_all();
    }
    if (!text.isEmpty())
        m_services.copy(text);
    question();
}

// --- sending ------------------------------------------------------------------------------------------------

void Exchange::send(const QString &device, const QList<QUrl> &urls)
{
    if (urls.isEmpty())
        return;
    begin(device, urls.size() == 1 ? QFileInfo(urls.first().toLocalFile()).fileName() : tr("%n files", nullptr, static_cast<int>(urls.size())), [urls] {
        QList<Item> items;
        for (const LocalFile &file : localFiles(urls))
            items += Item{.path = file.path, .name = file.name, .size = file.size, .time = file.time};
        return items;
    }, {});
}

void Exchange::sendText(const QString &device, const QString &text)
{
    if (text.isEmpty())
        return;
    begin(device, tr("Text"), [text] { return QList<Item>{Item{.data = text.toUtf8(), .name = QStringLiteral("text.txt"), .size = text.toUtf8().size()}}; }, text);
}

void Exchange::sendClipboard(const QString &device)
{
    const QString text = QGuiApplication::clipboard()->text();
    if (text.isEmpty())
        return m_services.warn(tr("There is no text on the clipboard"), tr("Copy one first, then send it"));
    sendText(device, text);
}

void Exchange::chooseFiles(const QString &device)
{
    const QString name = nameOf(device);
    if (name.isEmpty())
        return;
    auto *dialog = new QFileDialog(nullptr, tr("Files for %1").arg(name));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::filesSelected, this, [this, dialog, device] { send(device, dialog->selectedUrls()); });
    openDialog(dialog);
}

std::shared_ptr<Exchange::Visit> Exchange::depart(const QString &who, const QString &name)
{
    std::shared_ptr<Visit> visit;
    {
        const std::scoped_lock lock(m_mutex);
        visit = add(who, name, false);
        visit->waiting = true;
    }
    showProgress();
    return visit;
}

// --- what is shown ------------------------------------------------------------------------------------------

std::shared_ptr<Exchange::Visit> Exchange::add(const QString &who, const QString &name, bool incoming)
{
    const auto visit = std::make_shared<Visit>();
    visit->id = ++m_lastVisit;
    visit->incoming = incoming;
    visit->who = who;
    visit->name = name;
    m_visits.prepend(visit);
    while (m_visits.size() > 30 && m_visits.last()->state != Running)
        m_visits.removeLast();
    return visit;
}

void Exchange::showProgress()
{
    m_progress.start();
    emit visitsChanged();
}

void Exchange::end(const std::shared_ptr<Visit> &visit, const QString &problem)
{
    {
        const std::scoped_lock lock(m_mutex);
        if (visit->state != Running)
            return;
        visit->problem = visit->cancelled && visit->problem.isEmpty() && !visit->incoming ? tr("Cancelled") : problem;
        visit->state = visit->problem.isEmpty() && !visit->cancelled ? Done : Failed;
    }
    QMetaObject::invokeMethod(this, [this, visit] {
        emit visitsChanged();
        if (visit->state == Done && visit->incoming)
            arrived(visit);
    });
}

QVariantList Exchange::visits() const
{
    const std::scoped_lock lock(m_mutex);
    QVariantList list;
    for (const auto &visit : m_visits) {
        const int state = visit->state;
        const qint64 total = visit->total;
        const qint64 done = std::clamp<qint64>(visit->done, 0, total);
        const QString waiting = visit->pin.isEmpty() ? tr("Waiting for %1").arg(visit->who) : tr("Waiting for %1, which shows the PIN %2").arg(visit->who, visit->pin);
        list.append(QVariantMap{
            {QStringLiteral("key"), visit->id},
            {QStringLiteral("time"), visit->since},
            {QStringLiteral("name"), visit->name},
            {QStringLiteral("incoming"), visit->incoming},
            {QStringLiteral("state"), state == Running ? QStringLiteral("running") : state == Done ? QStringLiteral("done") : QStringLiteral("failed")},
            {QStringLiteral("progress"), total > 0 ? double(done) / double(total) : 0.0},
            {QStringLiteral("detail"), state == Failed    ? (visit->problem.isEmpty() ? tr("%1, was not finished").arg(visit->who) : visit->problem)
                                       : state == Running ? (visit->waiting ? waiting : tr("%1, %2 of %3").arg(visit->who, sizeText(done), sizeText(total)))
                                       : visit->incoming  ? tr("From: %1, %2").arg(visit->who, sizeText(total))
                                                          : tr("To: %1, %2").arg(visit->who, sizeText(total))}});
    }
    return list;
}

std::shared_ptr<Exchange::Visit> Exchange::find(int visit) const
{
    const std::scoped_lock lock(m_mutex);
    const auto found = std::ranges::find_if(m_visits, [visit](const auto &one) { return one->id == visit; });
    return found == m_visits.end() ? nullptr : *found;
}

void Exchange::cancel(int key)
{
    const auto visit = find(key);
    if (!visit || visit->state != Running)
        return;
    {
        const std::scoped_lock lock(m_mutex);
        visit->cancelled = true;
        dropped(visit);
    }
    if (visit->incoming)
        end(visit, tr("Cancelled"));
}

void Exchange::open(int key)
{
    const auto visit = find(key);
    if (!visit || visit->state != Done)
        return;
    // nothing is added any more
    if (visit->paths.size() == 1)
        openWithDesktop(QUrl::fromLocalFile(visit->paths.first()));
    else
        showInFolder(key);
}

void Exchange::showInFolder(int key)
{
    if (const auto visit = find(key); visit && visit->state == Done && !visit->paths.isEmpty())
        showInFileManager(visit->paths);
}

void Exchange::arrived(const std::shared_ptr<Visit> &visit)
{
    if (visit->paths.isEmpty())
        return;
    m_services.notifier->show({.id = m_id + QStringLiteral("-%1").arg(visit->id),
                               .title = visit->name,
                               .body = tr("From: %1. It is in %2.").arg(visit->who, QFileInfo(visit->paths.first()).dir().dirName()),
                               .actions = {{QStringLiteral("default"), tr("Open")}, {QStringLiteral("folder"), tr("Show in folder")}},
                               .activated = [self = QPointer(this), key = visit->id](const QString &action, const QString &) {
                                   if (!self)
                                       return;
                                   if (action == QLatin1String("folder"))
                                       self->showInFolder(key);
                                   else
                                       self->open(key);
                               }});
}

}  // namespace symbolon
