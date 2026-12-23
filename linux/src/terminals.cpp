#include "terminals.h"

#include "notifier.h"

#include <QJsonArray>

#include <algorithm>

namespace symbolon {

namespace {
using Clock = std::chrono::steady_clock;
constexpr auto kGrantTime = std::chrono::minutes(5);  // after the last connection
constexpr auto kForgotten = std::chrono::hours(24);

QJsonObject refusal(const QString &why) { return {{QStringLiteral("ok"), false}, {QStringLiteral("error"), why}}; }

QString hexOf(View bytes) { return QString::fromLatin1(QByteArray(reinterpret_cast<const char *>(bytes.data()), static_cast<qsizetype>(bytes.size())).toHex()); }

Bytes bytesOf(const QString &hex)
{
    const QByteArray bytes = QByteArray::fromHex(hex.toLatin1());
    return {bytes.begin(), bytes.end()};
}

template <size_t N> std::optional<std::array<uint8_t, N>> arrayOf(const QString &hex)
{
    const Bytes bytes = bytesOf(hex);
    std::array<uint8_t, N> out;
    if (bytes.size() != N)
        return {};
    std::ranges::copy(bytes, out.begin());
    return out;
}
}  // namespace

// --- the shells of one phone ------------------------------------------------------------------------------

ShellDesk::~ShellDesk()
{
    for (const auto &shell : m_shells)
        shell->end();  // all at once, waiting for them comes afterwards
    m_shells.clear();  // they still tell when they are over
}

void ShellDesk::setKey(const std::optional<PublicKey> &key)
{
    const std::scoped_lock lock(m_mutex);
    m_key = key;
    m_grant.reset();
}

std::optional<PublicKey> ShellDesk::key() const
{
    const std::scoped_lock lock(m_mutex);
    return m_key;
}

void ShellDesk::watch(std::function<void()> changed, std::function<void()> opened)
{
    const std::scoped_lock lock(m_watchMutex);
    m_changed = std::move(changed);
    m_opened = std::move(opened);
}

void ShellDesk::tell(const std::function<void()> ShellDesk::*call)
{
    const std::scoped_lock lock(m_watchMutex);
    if (this->*call)
        (this->*call)();
}

std::vector<std::shared_ptr<Shell>> ShellDesk::shells() const
{
    const std::scoped_lock lock(m_mutex);
    return m_shells;
}

void ShellDesk::end(int number)
{
    for (const auto &shell : shells()) {
        if (number == 0 || shell->number == number)
            shell->end();
    }
}

void ShellDesk::tidy()
{
    std::vector<std::shared_ptr<Shell>> gone;  // destroyed without the lock, that takes a moment
    {
        const std::scoped_lock lock(m_mutex);
        for (auto it = m_shells.begin(); it != m_shells.end();) {
            // one that is being shown stays until the phone knows how it ended
            if ((*it)->over() && !(*it)->shown()) {
                gone.push_back(std::move(*it));
                it = m_shells.erase(it);
                continue;
            }
            if (Clock::now() - (*it)->lastShown() > kForgotten)
                (*it)->end();
            ++it;
        }
    }
    if (!gone.empty())
        tell(&ShellDesk::m_changed);
}

std::shared_ptr<Shell> ShellDesk::shellFor(const Message &request, QString &error)
{
    const int number = request.body[QStringLiteral("number")].toInt();
    const int columns = request.body[QStringLiteral("columns")].toInt(80);
    const int rows = request.body[QStringLiteral("rows")].toInt(24);
    const std::scoped_lock lock(m_mutex);
    if (number != 0) {
        const auto found = std::ranges::find_if(m_shells, [number](const auto &shell) { return shell->number == number; });
        if (found != m_shells.end())
            return *found;
        error = QObject::tr("This terminal has been closed");
        return {};
    }
    if (m_shells.size() >= kMost) {
        error = QObject::tr("%1 terminals are open already").arg(m_shells.size());
        return {};
    }
    const auto shell = std::make_shared<Shell>(++m_lastNumber, columns, rows, [this] { tell(&ShellDesk::m_changed); });
    error = shell->error();
    if (!error.isEmpty())
        return {};
    m_shells.push_back(shell);
    return shell;
}

void ShellDesk::serve(const Id &pc, const Id &phone, const Message &request, SecureSocket &socket)
{
    const auto key = this->key();
    if (!key) {
        QJsonObject answer = refusal(QObject::tr("This PC does not allow it"));
        answer[QStringLiteral("allowed")] = false;
        socket.writeMessage({answer, {}});
        return;
    }
    const auto shown = arrayOf<32>(request.text("grant"));
    bool granted = false;
    {
        const std::scoped_lock lock(m_mutex);
        granted = shown && m_grant && equalConstantTime(*shown, *m_grant) && (m_serving > 0 || Clock::now() - m_granted < kGrantTime);
        if (granted)
            ++m_serving;
    }
    if (!granted) {
        const Key challenge = randomArray<32>();
        socket.writeMessage({{{QStringLiteral("ok"), true}, {QStringLiteral("challenge"), hexOf(challenge)}}, {}});
        const auto answer = socket.readMessage();
        if (!answer)
            return;
        Bytes text = Writer().raw(asBytes("symbolon terminal")).raw(pc).raw(phone).raw(challenge).data;
        if (!verify(*key, text, bytesOf(answer->text("signature")))) {
            socket.writeMessage({refusal(QObject::tr("The phone could not prove that its owner is there")), {}});
            return;
        }
        const std::scoped_lock lock(m_mutex);
        if (m_key != key)
            return;  // no longer allowed
        if (!m_grant || m_serving == 0)
            m_grant = randomArray<32>();
        ++m_serving;
    }
    // from here on this connection counts, however it ends
    const auto leave = [this] {
        const std::scoped_lock lock(m_mutex);
        --m_serving;
        m_granted = Clock::now();
    };
    Key grant;
    {
        const std::scoped_lock lock(m_mutex);
        grant = m_grant.value_or(Key{});
    }
    QString error;
    const auto shell = shellFor(request, error);
    if (!socket.writeMessage({{{QStringLiteral("ok"), true}, {QStringLiteral("grant"), hexOf(grant)}}, {}}) || !shell) {
        if (!shell)
            socket.writeMessage({refusal(error), {}});
        leave();
        return;
    }
    if (!granted)
        tell(&ShellDesk::m_opened);
    socket.setTimeout(75);
    // its owner learns about it once it is really being shown
    tell(&ShellDesk::m_changed);
    shell->serve(socket, request.body[QStringLiteral("have")].toInteger(), request.body[QStringLiteral("columns")].toInt(80), request.body[QStringLiteral("rows")].toInt(24));
    leave();
    tell(&ShellDesk::m_changed);
}

std::shared_ptr<ShellDesk> ShellDesks::of(const Id &phone)
{
    const std::scoped_lock lock(m_mutex);
    auto &desk = m_desks[phone];
    if (!desk)
        desk = std::make_shared<ShellDesk>();
    return desk;
}

std::shared_ptr<ShellDesk> ShellDesks::find(const Id &phone)
{
    const std::scoped_lock lock(m_mutex);
    const auto found = m_desks.find(phone);
    return found == m_desks.end() ? nullptr : found->second;
}

void ShellDesks::remove(const Id &phone)
{
    const std::scoped_lock lock(m_mutex);
    m_desks.erase(phone);
}

// --- in the main thread -----------------------------------------------------------------------------------

Terminal::Terminal(Phone *phone) : Feature(phone), m_desk(m_services.shells->of(phone->id()))
{
    m_desk->setKey(arrayOf<65>(m_services.terminalKey(phone->id())));
    m_desk->watch(
        [this] {
            QMetaObject::invokeMethod(this, [this] {
                m_desk->tidy();
                tell();
                emit changed();
            }, Qt::QueuedConnection);
        },
        [this] {
            QMetaObject::invokeMethod(this, [this] {
                m_services.notifier->show({.id = QStringLiteral("terminal-open-") + m_phone->hexId(), .title = tr("Terminal opened"),
                                           .body = tr("%1 is using a terminal on this PC").arg(m_phone->name()), .icon = QStringLiteral("utilities-terminal"),
                                           .actions = {{QStringLiteral("end"), tr("Close it")}}, .transient = true,
                                           .activated = [this](const QString &action, const QString &) {
                                               if (action == QLatin1String("end"))
                                                   end(0);
                                           }});
            }, Qt::QueuedConnection);
        });
    m_tidy.setInterval(10 * 60 * 1000);
    connect(&m_tidy, &QTimer::timeout, this, [this] { m_desk->tidy(); });
    m_tidy.start();
}

Terminal::~Terminal()
{
    m_desk->watch({}, {});
    m_desk->setKey({});
    m_desk->end(0);
    m_services.shells->remove(m_phone->id());
}

QVariantList Terminal::shells() const
{
    QVariantList list;
    for (const auto &shell : m_desk->shells()) {
        if (!shell->over())
            list.append(QVariantMap{{QStringLiteral("number"), shell->number}, {QStringLiteral("name"), shell->program()}, {QStringLiteral("shown"), shell->shown()}});
    }
    return list;
}

void Terminal::tell()
{
    send(QStringLiteral("terminals"), {{QStringLiteral("allowed"), allowed()}, {QStringLiteral("shells"), QJsonArray::fromVariantList(shells())}});
}

void Terminal::connected() { tell(); }

void Terminal::allow(bool on)
{
    if (on && !m_wanted)
        return;
    m_desk->setKey(on ? m_wanted : std::nullopt);
    m_services.keepTerminalKey(m_phone->id(), on ? hexOf(*m_wanted) : QString());
    m_services.notifier->close(QStringLiteral("terminal-") + m_phone->hexId());
    if (!on)
        m_desk->end(0);
    tell();
    emit changed();
}

void Terminal::end(int number) { m_desk->end(number); }

void Terminal::showAsk()
{
    m_services.notifier->show({.id = QStringLiteral("terminal-") + m_phone->hexId(), .title = tr("Allow a terminal on %1?").arg(m_phone->name()),
                               .body = tr("With the fingerprint or the PIN of the phone, it can then do everything on this PC that you can do here"),
                               .icon = QStringLiteral("utilities-terminal"), .actions = {{QStringLiteral("allow"), tr("Allow")}}, .stays = true,
                               .activated = [this](const QString &action, const QString &) {
                                   if (action == QLatin1String("allow"))
                                       allow(true);
                               }});
}

bool Terminal::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("terminal-ask")) {
        const auto key = arrayOf<65>(message.text("key"));
        if (!key)
            return true;
        m_wanted = key;
        if (m_desk->key() == key)
            tell();
        else
            showAsk();
        emit changed();
    } else if (type == QLatin1String("terminals-wanted")) {
        tell();
    } else if (type == QLatin1String("terminal-end")) {
        m_desk->end(message.body[QStringLiteral("number")].toInt(-1));
    } else {
        return false;
    }
    return true;
}

}  // namespace symbolon
