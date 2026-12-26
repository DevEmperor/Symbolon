#include "engine.h"

#include <QDebug>

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstring>
#include <ctime>

#include <arpa/inet.h>
#include <linux/input-event-codes.h>
#include <netinet/ip.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <unistd.h>

namespace symbolon {

namespace {
constexpr int64_t kMs = 1000;
constexpr int64_t kTick = 2 * kMs;             // while something moves
constexpr int64_t kLetGoAfter = 1500 * kMs;    // silence with a held button
constexpr int64_t kGoneAfter = 6000 * kMs;
constexpr int64_t kPairingGoneAfter = 10'000 * kMs;
constexpr int kPairingAttempts = 5;
constexpr int64_t kKeyPause = 1500;            // between two key presses while typing

int64_t clockUs()
{
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return int64_t(ts.tv_sec) * 1'000'000 + ts.tv_nsec / 1000;
}

// How far a running total has moved, also across the wrap-around of its 32 bits.
int32_t wrapped(int32_t now, int32_t before)
{
    return static_cast<int32_t>(static_cast<uint32_t>(now) - static_cast<uint32_t>(before));
}

bool isShortcutModifier(uint16_t code)
{
    switch (code) {
    case KEY_LEFTCTRL: case KEY_RIGHTCTRL: case KEY_LEFTALT: case KEY_RIGHTALT: case KEY_LEFTMETA: case KEY_RIGHTMETA:
        return true;
    default:
        return false;
    }
}

QString addressText(const sockaddr_in &address)
{
    char buffer[INET_ADDRSTRLEN] = {};
    inet_ntop(AF_INET, &address.sin_addr, buffer, sizeof buffer);
    return QString::fromLatin1(buffer);
}
}  // namespace

Engine::Engine(Setup setup, QObject *parent)
    : QObject(parent), m_setup(std::move(setup)), m_output(std::move(m_setup.output))
{
    m_keymap.loadNames("pc105", "us", "", "");  // until the desktop's own keymap is known
}

Engine::~Engine() { stop(); }

bool Engine::start(QString &error)
{
    m_socket = socket(AF_INET, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    sockaddr_in any{};
    any.sin_family = AF_INET;
    any.sin_port = htons(m_setup.port);
    any.sin_addr.s_addr = htonl(INADDR_ANY);
    if (m_socket < 0 || bind(m_socket, reinterpret_cast<sockaddr *>(&any), sizeof any) != 0) {
        error = QString::fromLocal8Bit(std::strerror(errno));
        if (m_socket >= 0)
            close(m_socket);
        m_socket = -1;
        return false;
    }
    const int voice = 0xb8;  // Wi-Fi sends these packets first
    setsockopt(m_socket, IPPROTO_IP, IP_TOS, &voice, sizeof voice);
    m_event = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    m_running = true;
    m_thread = std::thread([this] { run(); });
    return true;
}

void Engine::stop()
{
    if (!m_thread.joinable())
        return;
    m_running = false;
    wake();
    m_thread.join();
    close(m_socket);
    close(m_event);
    m_socket = m_event = -1;
}

void Engine::post(std::function<void()> command)
{
    {
        const std::lock_guard lock(m_mutex);
        m_commands.push_back(std::move(command));
    }
    wake();
}

void Engine::wake()
{
    const uint64_t one = 1;
    [[maybe_unused]] const ssize_t written = write(m_event, &one, sizeof one);
}

// --- called from the main thread -----------------------------------------------------------------------

void Engine::setPairingOpen(bool open)
{
    post([this, open] {
        m_pairingOpen = open;
        m_pairingAttempts = 0;
        if (!open && m_pairing && !m_pairing->stored)
            endPairing();
    });
}

void Engine::setPairingSecret(const Bytes &secret)
{
    post([this, secret] { m_pairingSecret = secret; });
}

void Engine::answerPairing(bool accept)
{
    post([this, accept] {
        if (!m_pairing || !m_pairing->pairKey)
            return;
        (accept ? m_pairing->pcConfirmed : m_pairing->refused) = true;
    });
}

void Engine::removeDevice(const Id &id)
{
    post([this, id] {
        std::erase_if(m_setup.devices, [&id](const Device &d) { return d.id == id; });
        if (m_session && m_session->phoneId == id)
            endSession(true);
    });
}

void Engine::setApart(const Id &id, bool apart)
{
    post([this, id, apart] {
        if (Device *device = deviceById(id))
            device->apart = apart;
        if (apart && m_session && m_session->phoneId == id)
            endSession(true);
    });
}

void Engine::setPaused(bool paused)
{
    post([this, paused] {
        m_paused = paused;
        if (paused) {
            dropOps();
            releaseAll();
        }
        if (m_session)
            sendData(clockUs());
    });
}

void Engine::setUnitsPerPixel(double units)
{
    post([this, units] {
        m_unitsPerPixel = units;
        m_sent[0] = std::llround(m_playback.position().x * units);
        m_sent[1] = std::llround(m_playback.position().y * units);
    });
}

void Engine::setKeymap(const std::string &keymapText)
{
    post([this, keymapText] {
        if (!m_keymap.load(keymapText))
            qWarning("The keymap of the desktop could not be read");
    });
}

void Engine::setKeymapNames(const std::string &model, const std::string &layouts, const std::string &variants, const std::string &options)
{
    post([=, this] { m_keymap.loadNames(model.c_str(), layouts.c_str(), variants.c_str(), options.c_str()); });
}

void Engine::setActiveLayout(int index)
{
    post([this, index] {
        // while something is typed in another layout, the desktop reports that one; it does not stay
        if (!m_layoutAway)
            m_activeLayout = index;
    });
}

void Engine::setScreen(int width, int height)
{
    post([this, width, height] {
        m_screenWidth = width;
        m_screenHeight = height;
        if (m_session)
            sendInfo();
    });
}

void Engine::deskTaskDone(int token)
{
    post([this, token] {
        if (m_waitingFor == token)
            m_waitingFor = 0;
    });
}

// Slides can also be turned and texts typed while nobody steers.
void Engine::openForKeys()
{
    const bool fresh = !m_outputOpen;
    openOutput();
    if (fresh)
        m_nextOp = clockUs() + 400 * kMs;  // the desktop has to notice the new keyboard first
}

void Engine::typeText(const QString &text)
{
    post([this, text = text.normalized(QString::NormalizationForm_C).toStdU32String()] {
        if (m_paused)
            return;
        openForKeys();
        queueText(text);
    });
}

void Engine::pressKeys(const std::vector<uint16_t> &codes)
{
    post([this, codes] {
        if (m_paused)
            return;
        openForKeys();
        for (const uint16_t code : codes)
            queueKey(code, true, 4 * kMs);
        for (auto it = codes.rbegin(); it != codes.rend(); ++it)
            queueKey(*it, false, kKeyPause);
    });
}

void Engine::nudge(double dx, double dy)
{
    post([this, dx, dy] {
        if (m_paused || !m_outputOpen)
            return;
        // what is too small for a step now counts for the next one
        m_nudgeX += dx * m_unitsPerPixel;
        m_nudgeY += dy * m_unitsPerPixel;
        const int x = static_cast<int>(m_nudgeX);
        const int y = static_cast<int>(m_nudgeY);
        m_nudgeX -= x;
        m_nudgeY -= y;
        m_output->move(x, y);
    });
}

void Engine::knock(const std::string &address)
{
    post([this, address] {
        sockaddr_in to{};
        to.sin_family = AF_INET;
        // in tests, both sides may run on one machine
        to.sin_port = htons(m_setup.port == kPort ? kPort : m_setup.port + 1);
        if (inet_pton(AF_INET, address.c_str(), &to.sin_addr) != 1)
            return;
        const uint64_t time = static_cast<uint64_t>(std::time(nullptr));
        for (const Device &device : m_setup.devices) {
            if (device.address != address)
                continue;
            Writer w = Writer::packet(Knock);
            w.raw(m_setup.pcId).u64(time).raw(randomArray<8>());
            const Key mac = hmac(device.key, {asBytes("knock"), w.data});
            sendTo(w.raw(mac).data, to);
        }
    });
}

void Engine::setAddress(const Id &id, const std::string &address)
{
    post([this, id, address] {
        if (Device *device = deviceById(id))
            device->address = address;
    });
}

void Engine::note(const std::string &text)
{
    post([this, text] {
        m_output->note(text);
    });
}

// --- the loop -------------------------------------------------------------------------------------------

void Engine::run()
{
    prctl(PR_SET_NAME, "symbolon-engine");
    prctl(PR_SET_TIMERSLACK, 1);
    int64_t nextTick = 0;

    while (m_running) {
        int64_t now = clockUs();
        const bool busy = m_playback.moving() || m_zooming || (!m_ops.empty() && !m_waitingFor);
        int64_t wait = -1;
        if (busy) {
            nextTick = std::max(nextTick, now - kTick);
            wait = std::max<int64_t>(0, nextTick - now);
        } else if (m_waitingFor || (m_session && (m_session->held || !m_session->unconfirmed.empty() || !m_keysDown.empty() || !m_buttonsDown.empty()))) {
            wait = 20 * kMs;
        } else if (m_session || m_pairing) {
            wait = 250 * kMs;
        }

        if (m_pad && wait < 0)
            wait = 1000 * kMs;

        // poll() skips what is -1
        pollfd fds[] = {{m_socket, POLLIN, 0}, {m_event, POLLIN, 0}, {m_output->padEvents(), POLLIN, 0}};
        timespec timeout{wait / 1'000'000, (wait % 1'000'000) * 1000};
        ppoll(fds, 3, wait < 0 ? nullptr : &timeout, nullptr);
        now = clockUs();
        if (fds[2].revents & POLLIN)
            rumble();
        if (m_pad && now - m_padHeard > m_setup.padStays) {
            m_output->unplugPad();
            m_pad.reset();
        }

        if (fds[1].revents & POLLIN) {
            uint64_t count = 0;
            [[maybe_unused]] const ssize_t n = read(m_event, &count, sizeof count);
            std::vector<std::function<void()>> commands;
            {
                const std::lock_guard lock(m_mutex);
                commands.swap(m_commands);
            }
            for (const auto &command : commands)
                command();
        }
        if (fds[0].revents & (POLLIN | POLLERR))
            receive(now);

        if (now >= nextTick) {
            nextTick += kTick;
            if (m_playback.moving())
                movePointer(m_playback.advance(now));
            if (m_zooming && now - m_lastZoom > 150 * kMs) {
                m_zooming = false;
                applyKey(KEY_LEFTCTRL, false);
            }
        }
        runOps(now);

        if (m_session) {
            const int64_t silence = now - m_session->lastHeard;
            if (silence > kLetGoAfter && (!m_keysDown.empty() || !m_buttonsDown.empty() || m_penNear || (m_pad && *m_pad != Pad{})))
                releaseAll();
            if (silence > kGoneAfter)
                endSession(false);
            else if (!m_session->unconfirmed.empty() && now - m_session->unconfirmed.front().sentAt > 40 * kMs)
                sendData(now);
        }
        if (m_finishing && m_ops.empty() && !m_waitingFor) {
            m_finishing = false;
            releaseAll();
        }
        if (m_pairing && now - m_pairing->lastHeard > kPairingGoneAfter)
            endPairing();
    }
    endSession(true);
    releaseAll();
}

void Engine::receive(int64_t now)
{
    uint8_t buffer[2048];
    for (int i = 0; i < 64; ++i) {
        sockaddr_in from{};
        socklen_t length = sizeof from;
        const ssize_t n = recvfrom(m_socket, buffer, sizeof buffer, 0, reinterpret_cast<sockaddr *>(&from), &length);
        if (n < 0)
            return;
        try {
            handlePacket(View(buffer, static_cast<size_t>(n)), from, now);
        } catch (const std::exception &e) {
            qWarning("Packet dropped: %s", e.what());
        }
    }
}

void Engine::handlePacket(View packet, const sockaddr_in &from, int64_t now)
{
    if (packet.size() < kHeader || packet[0] != 'S' || packet[1] != 'Y' || packet[2] != kVersion)
        return;
    Reader reader(packet);
    reader.raw(kHeader);
    // whoever comes over the internet is paired already
    if (packet[3] < Hello && from.sin_addr.s_addr == inet_addr(kOutside))
        return;
    switch (packet[3]) {
    case Discover: return handleDiscover(reader, from);
    case PairStart: return handlePairStart(reader, from, now);
    case PairReveal: return handlePairReveal(reader, from, now);
    case Hello: return handleHello(packet, reader, from, now);
    case Data: return handleData(packet, from, now);
    default: return;
    }
}

// --- finding and pairing --------------------------------------------------------------------------------

void Engine::handleDiscover(Reader &reader, const sockaddr_in &from)
{
    const auto nonce = reader.array<8>();
    // the answer must not be longer than the question, or the PC could be used to flood others
    if (!reader.ok || reader.position() + reader.left() < 120)
        return;
    std::string_view name = m_setup.name;
    sendTo(Writer::packet(Announce).raw(nonce).raw(m_setup.pcId).u8(m_pairingOpen).string(name.substr(0, 80)).data, from);
}

void Engine::handlePairStart(Reader &reader, const sockaddr_in &from, int64_t now)
{
    const Id phoneId = reader.array<16>();
    const Key commit = reader.array<32>();
    const std::string name = reader.string();
    if (!reader.ok)
        return;

    const bool known = m_pairing && m_pairing->phoneId == phoneId && m_pairing->commit == commit;
    if (m_pairingOpen && !known && m_pairingAttempts >= kPairingAttempts) {
        m_pairingOpen = false;
        emit pairingExhausted();
    }
    uint8_t status = 0;
    if (!m_pairingOpen)
        status = 1;
    else if (m_pairing && m_pairing->phoneId != phoneId && !m_pairing->refused && !m_pairing->stored)
        status = 2;
    if (status) {
        sendTo(Writer::packet(PairAnswer).raw(phoneId).u8(status).raw(m_setup.pcId).raw(PublicKey{}).raw(Nonce{}).string(m_setup.name).data, from);
        return;
    }
    if (!known) {
        if (m_pairing)
            endPairing();
        ++m_pairingAttempts;
        m_pairing.emplace();
        m_pairing->phoneId = phoneId;
        m_pairing->phoneName = name;
        m_pairing->commit = commit;
        m_pairing->keys = std::make_unique<KeyPair>();
        m_pairing->nonce = randomArray<16>();
    }
    m_pairing->address = from;
    m_pairing->lastHeard = now;
    sendTo(Writer::packet(PairAnswer).raw(phoneId).u8(0).raw(m_setup.pcId).raw(m_pairing->keys->publicKey()).raw(m_pairing->nonce).string(m_setup.name).data, from);
}

void Engine::handlePairReveal(Reader &reader, const sockaddr_in &from, int64_t now)
{
    const Id phoneId = reader.array<16>();
    const PublicKey phonePublic = reader.array<65>();
    const Nonce phoneNonce = reader.array<16>();
    const uint8_t confirmed = reader.u8();
    const Key mac = reader.array<32>();
    if (!reader.ok || !m_pairing || m_pairing->phoneId != phoneId)
        return;
    const bool scanned = reader.left() >= 32;
    const Key proof = scanned ? reader.array<32>() : Key{};
    if (sha256({phonePublic, phoneNonce}) != m_pairing->commit)
        return;

    if (!m_pairing->pairKey) {
        const auto shared = m_pairing->keys->agree(phonePublic);
        if (!shared)
            return;
        Bytes salt(phoneNonce.begin(), phoneNonce.end());
        salt.insert(salt.end(), m_pairing->nonce.begin(), m_pairing->nonce.end());
        const Bytes key = hkdf(*shared, salt, "symbolon pair", 32);
        m_pairing->pairKey.emplace();
        std::copy(key.begin(), key.end(), m_pairing->pairKey->begin());

        if (!scanned) {
            const Key digest = sha256({asBytes("symbolon code"), phonePublic, m_pairing->keys->publicKey(), phoneNonce, m_pairing->nonce, phoneId, m_setup.pcId});
            const uint32_t number = (uint32_t(digest[0]) << 24 | uint32_t(digest[1]) << 16 | uint32_t(digest[2]) << 8 | digest[3]) % 1'000'000;
            emit pairingRequested(QString::fromStdString(m_pairing->phoneName), QString::number(number).rightJustified(6, u'0'));
        }
    }
    if (!equalConstantTime(mac, hmac(*m_pairing->pairKey, {asBytes("phone"), phoneId, View(&confirmed, 1)})))
        return;
    // Both sides prove that they know what the QR code says, for exactly these keys. Nobody in between can do that.
    const auto prove = [&](std::string_view who, View state) {
        return hmac(m_pairing->secret, {asBytes(who), phonePublic, m_pairing->keys->publicKey(), phoneNonce, m_pairing->nonce, phoneId, m_setup.pcId, state});
    };
    if (scanned && !m_pairing->stored && !m_pairing->refused && m_pairing->secret.empty()) {
        m_pairing->secret = m_pairingSecret;
        if (!m_pairing->secret.empty() && equalConstantTime(proof, prove("scanned", {}))) {
            m_pairing->phoneConfirmed = m_pairing->pcConfirmed = true;
            m_pairingSecret.clear();
            emit pairingSecretUsed();
        } else {
            m_pairing->refused = true;
        }
    }
    m_pairing->lastHeard = now;
    m_pairing->phoneConfirmed |= confirmed == 1;

    if (m_pairing->phoneConfirmed && m_pairing->pcConfirmed && !m_pairing->refused && !m_pairing->stored) {
        std::erase_if(m_setup.devices, [&phoneId](const Device &d) { return d.id == phoneId; });
        const Device device{phoneId, m_pairing->phoneName, *m_pairing->pairKey, 0, addressText(from).toStdString()};
        m_setup.devices.push_back(device);
        m_pairing->stored = true;
        emit devicePaired(device);
    }
    const uint8_t state = m_pairing->refused ? 2 : m_pairing->stored ? 1 : 0;
    Bytes answer = Writer::packet(PairState).raw(phoneId).u8(state).raw(hmac(*m_pairing->pairKey, {asBytes("pc"), phoneId, View(&state, 1)})).data;
    if (scanned) {
        const Key own = prove("shown", View(&state, 1));
        answer.insert(answer.end(), own.begin(), own.end());
    }
    sendTo(answer, from);
}

void Engine::endPairing()
{
    m_pairing.reset();
    emit pairingEnded();
}

Device *Engine::deviceById(const Id &id)
{
    const auto found = std::ranges::find(m_setup.devices, id, &Device::id);
    return found == m_setup.devices.end() ? nullptr : &*found;
}

// --- sessions -------------------------------------------------------------------------------------------

void Engine::handleHello(View packet, Reader &reader, const sockaddr_in &from, int64_t now)
{
    const Id phoneId = reader.array<16>();
    const PublicKey phonePublic = reader.array<65>();
    const Nonce phoneNonce = reader.array<16>();
    const size_t signedLength = reader.position();
    const Key mac = reader.array<32>();
    if (!reader.ok || reader.left())
        return;

    const Device *device = deviceById(phoneId);
    if (!device || !equalConstantTime(mac, hmac(device->key, {asBytes("hello"), packet.first(signedLength)}))) {
        sendTo(Writer::packet(Unknown).raw(phoneId).raw(phoneNonce).data, from);
        return;
    }
    if (device->apart)
        return;
    for (const auto *known : {&m_session, &m_nextSession}) {
        if (*known && std::ranges::equal((*known)->helloSeen, packet)) {
            sendTo((*known)->welcomeSent, from);
            return;
        }
    }

    const KeyPair keys;
    const auto shared = keys.agree(phonePublic);
    if (!shared)
        return;
    const Nonce nonce = randomArray<16>();
    uint32_t number = 0;
    randomBytes(reinterpret_cast<uint8_t *>(&number), sizeof number);

    Bytes secret(shared->begin(), shared->end());
    secret.insert(secret.end(), device->key.begin(), device->key.end());
    Bytes salt(phoneNonce.begin(), phoneNonce.end());
    salt.insert(salt.end(), nonce.begin(), nonce.end());
    const Bytes sessionKeys = hkdf(secret, salt, "symbolon session", 64);

    Session session;
    session.number = number;
    session.phoneId = phoneId;
    session.phoneName = device->name;
    session.address = from;
    session.in = std::make_unique<Cipher>(View(sessionKeys).first(32));
    session.out = std::make_unique<Cipher>(View(sessionKeys).last(32));
    session.helloSeen.assign(packet.begin(), packet.end());
    session.lastHeard = now;

    Writer w = Writer::packet(Welcome);
    w.raw(phoneId).u32(number).raw(keys.publicKey()).raw(nonce);
    const Key welcomeMac = hmac(device->key, {asBytes("welcome"), packet, w.data});
    w.raw(welcomeMac);
    session.welcomeSent = w.data;
    m_nextSession = std::move(session);
    sendTo(w.data, from);
}

void Engine::handleData(View packet, const sockaddr_in &from, int64_t now)
{
    if (packet.size() < kDataHeader + 16)
        return;
    Reader head(packet);
    head.raw(kHeader);
    const uint32_t number = head.u32();
    const uint64_t counter = head.u64();
    const View header = packet.first(kDataHeader);
    const View sealed = packet.subspan(kDataHeader);

    Session *session = nullptr;
    if (m_session && m_session->number == number)
        session = &*m_session;
    else if (m_nextSession && m_nextSession->number == number)
        session = &*m_nextSession;
    if (!session)
        return;
    const auto plain = session->in->open(counter, header, sealed);
    if (!plain || !session->replay.accept(counter))
        return;

    if (!m_session || session != &*m_session) {
        // the phone has proved that it knows the new keys: now it replaces what was there
        std::optional<Session> next = std::move(m_nextSession);
        m_nextSession.reset();
        if (m_session)
            endSession(m_session->phoneId != next->phoneId);
        m_session = std::move(next);
        session = &*m_session;
        m_playback.reset();
        std::ranges::fill(m_sent, 0);
        openOutput();
        emit connected(QString::fromStdString(session->phoneName), addressText(from));
        emit deviceSeen(session->phoneId);
        sendInfo();
    }
    session->address = from;
    session->lastHeard = now;

    Reader r(*plain);
    const uint32_t sampleTime = r.u32();
    const uint32_t sendTime = r.u32();
    const uint32_t confirmed = r.u32();
    int32_t raw[5];
    for (int32_t &value : raw)
        value = r.i32();
    const uint8_t flags = r.u8();
    const uint8_t count = r.u8();
    if (!r.ok)
        return;

    if (!session->haveTotals) {
        session->haveTotals = true;
        session->rawTime = sampleTime;
        session->time = int64_t(1) << 32;
    }
    while (!session->unconfirmed.empty() && static_cast<int32_t>(session->unconfirmed.front().id - confirmed) <= 0)
        session->unconfirmed.pop_front();
    session->held = flags & FlagHeld;
    session->echoTime = sendTime;

    bool news = false;
    for (int i = 0; i < count && r.ok; ++i) {
        const uint32_t id = r.u32();
        const uint32_t time = r.u32();
        const int32_t x = r.i32();
        const int32_t y = r.i32();
        const uint8_t type = r.u8();
        const View payload = r.raw(r.u16());
        if (!r.ok)
            break;
        news = true;  // also for a repeated one: the confirmation was lost
        if (id != session->lastEvent + 1)
            continue;
        session->lastEvent = id;
        if (m_paused)
            continue;
        const double px = static_cast<double>(session->total[0] + wrapped(x, session->raw[0])) / 256;
        const double py = static_cast<double>(session->total[1] + wrapped(y, session->raw[1])) / 256;
        m_eventTime = session->time + static_cast<int32_t>(time - session->rawTime);
        handleEvent(type, payload, px, py);
        runOps(now);
    }

    // also the packets without movement keep the comparison of the clocks fresh
    m_playback.observe(session->time + static_cast<int32_t>(sendTime - session->rawTime), now);
    const int32_t step = static_cast<int32_t>(sampleTime - session->rawTime);
    if (step >= 0) {
        session->rawTime = sampleTime;
        session->time += step;
        for (int i = 0; i < 5; ++i) {
            session->total[i] += wrapped(raw[i], session->raw[i]);
            session->raw[i] = raw[i];
        }
        const auto value = [session](int i) { return static_cast<double>(session->total[i]) / 256; };
        m_playback.add(session->time, now, {value(0), value(1), value(2), value(3), value(4)});
    }

    if (flags & FlagGoodbye) {
        endSession(false, true);
        return;
    }
    if (news || !session->unconfirmed.empty() || now - session->lastSent >= 40 * kMs)
        sendData(now);
}

void Engine::endSession(bool sayGoodbye, bool finishTyping)
{
    if (!m_session)
        return;
    if (sayGoodbye)
        sendData(clockUs(), FlagGoodbye);
    m_session.reset();
    // a long text goes on after the app has been left; clicks do not, their place belongs to the session
    std::erase_if(m_ops, [](const Op &op) { return op.kind == Op::ButtonOp; });
    m_finishing = finishTyping && !m_ops.empty();
    if (!m_finishing) {
        dropOps();
        releaseAll();
    }
    m_playback.reset();
    std::ranges::fill(m_sent, 0);
    emit disconnected();
}

// Throws away what has not been typed yet, but the layout and the clipboard still get back to what they were.
void Engine::dropOps()
{
    m_ops.clear();
    if (m_layoutAway)
        queueTask(SwitchLayout, m_activeLayout);
    if (m_clipboardAway)
        queueTask(RestoreClipboard, 0);
}

void Engine::handleEvent(uint8_t type, View payload, double x, double y)
{
    Reader r(payload);
    switch (type) {
    case EvButton: {
        Op op;
        op.kind = Op::ButtonOp;
        op.code = r.u8();
        op.down = r.u8() != 0;
        op.x = x;
        op.y = y;
        op.time = m_eventTime;
        if (r.ok)
            m_ops.push_back(op);
        break;
    }
    case EvKey: {
        const uint16_t code = r.u16();
        const bool down = r.u8() != 0;
        if (r.ok)
            queueKey(code, down, 500);
        break;
    }
    case EvText:
        queueText(QString::fromUtf8(reinterpret_cast<const char *>(payload.data()), static_cast<qsizetype>(payload.size()))
                      .normalized(QString::NormalizationForm_C).toStdU32String());
        break;
    case EvErase: {
        const int count = std::min<int>(r.u16(), 5000);
        for (int i = 0; i < count; ++i)
            queueStroke({KEY_BACKSPACE, 0});
        break;
    }
    case EvAction:
        emit actionRequested(r.u8());
        break;
    case EvPen: {
        const uint16_t px = r.u16();
        const uint16_t py = r.u16();
        const uint16_t pressure = r.u16();
        const uint8_t flags = r.u8();
        if (r.ok && m_outputOpen) {
            m_output->pen(px, py, pressure, flags);
            m_penNear = flags != 0;
        }
        break;
    }
    case EvPad: {
        if (!m_outputOpen)
            break;
        if (payload.empty()) {
            // put away
            if (m_pad)
                m_output->unplugPad();
            m_pad.reset();
            break;
        }
        Pad pad;
        pad.buttons = r.u16();
        for (int16_t *stick : {&pad.leftX, &pad.leftY, &pad.rightX, &pad.rightY})
            *stick = static_cast<int16_t>(r.u16());
        pad.leftTrigger = r.u8();
        pad.rightTrigger = r.u8();
        m_padHeard = clockUs();
        if (r.ok)
            setPad(pad);
        break;
    }
    default:
        // from a newer app
        break;
    }
}

// --- typing and clicking --------------------------------------------------------------------------------

void Engine::queueKey(uint16_t code, bool down, int64_t pause)
{
    Op op;
    op.kind = Op::KeyOp;
    op.code = code;
    op.down = down;
    op.pause = pause;
    m_ops.push_back(op);
}

void Engine::queueStroke(const Stroke &stroke)
{
    if (stroke.mods & ModAltGr)
        queueKey(KEY_RIGHTALT, true, 300);
    if (stroke.mods & ModShift)
        queueKey(KEY_LEFTSHIFT, true, 300);
    queueKey(stroke.code, true, kKeyPause);
    queueKey(stroke.code, false, stroke.mods ? 300 : kKeyPause);
    if (stroke.mods & ModShift)
        queueKey(KEY_LEFTSHIFT, false, stroke.mods & ModAltGr ? 300 : kKeyPause);
    if (stroke.mods & ModAltGr)
        queueKey(KEY_RIGHTALT, false, kKeyPause);
}

void Engine::queueTask(DeskTask task, int number, std::u32string text)
{
    Op op;
    op.kind = Op::Task;
    op.task = task;
    op.number = number;
    op.text = std::move(text);
    m_ops.push_back(std::move(op));
}

void Engine::queueText(std::u32string text)
{
    // A modifier that is held on the phone turns the letters into a shortcut: Ctrl and then "c".
    // Keys still waiting in the queue count as well.
    bool shortcut = std::ranges::any_of(m_keysDown, isShortcutModifier);
    for (const Op &op : m_ops) {
        if (op.kind == Op::KeyOp && isShortcutModifier(op.code) && op.pause == 500)
            shortcut = op.down;
    }
    if (shortcut) {
        for (const char32_t character : text) {
            const char32_t lower = QChar::toLower(character);
            Stroke stroke = m_keymap.shortcutKey(lower, m_activeLayout);
            if (!stroke.code)
                continue;
            if (lower != character)
                stroke.mods |= ModShift;
            queueStroke(stroke);
        }
        return;
    }

    const auto runs = m_keymap.plan(text, m_activeLayout, m_output->capsLock());
    int layout = m_activeLayout;
    for (const TextRun &run : runs) {
        if (run.layout < 0) {
            queueTask(PasteText, 0, run.text);
            queueStroke({KEY_INSERT, ModShift});
            m_ops.back().pause = 120 * kMs;  // the program fetches the text from the clipboard
            queueTask(RestoreClipboard, 0);
            continue;
        }
        if (run.layout != layout) {
            queueTask(SwitchLayout, run.layout);
            layout = run.layout;
        }
        for (const Stroke &stroke : run.strokes)
            queueStroke(stroke);
        if (layout != m_activeLayout && !m_ops.empty())
            m_ops.back().pause = 40 * kMs;   // everything typed must be through before the layout changes
    }
    if (layout != m_activeLayout)
        queueTask(SwitchLayout, m_activeLayout);
}

void Engine::runOps(int64_t now)
{
    if (m_waitingFor && now > m_waitUntil) {
        m_waitingFor = 0;
        // the text has not reached the clipboard: do not paste what is there instead
        if (m_clipboardAway) {
            while (!m_ops.empty() && m_ops.front().kind != Op::Task)
                m_ops.pop_front();
        }
    }
    while (!m_ops.empty() && !m_waitingFor && now >= m_nextOp) {
        const Op op = std::move(m_ops.front());
        m_ops.pop_front();
        switch (op.kind) {
        case Op::KeyOp:
            applyKey(op.code, op.down);
            break;
        case Op::ButtonOp:
            m_playback.jumpTo(op.time, op.x, op.y);
            movePointer(m_playback.position());
            applyButton(op.code, op.down);
            break;
        case Op::Task:
            m_waitingFor = ++m_lastToken;
            // what is on the clipboard has to be saved first, and a program may take its time to hand over a picture
            m_waitUntil = now + (op.task == PasteText ? 2500 : 600) * kMs;
            if (op.task == SwitchLayout)
                m_layoutAway = op.number != m_activeLayout;
            else
                m_clipboardAway = op.task == PasteText;
            emit deskTask(m_waitingFor, op.task, op.number, QString::fromStdU32String(op.text));
            break;
        }
        m_nextOp = now + op.pause;
    }
}

void Engine::applyKey(uint16_t code, bool down)
{
    const auto held = std::ranges::find(m_keysDown, code);
    if (down == (held != m_keysDown.end()))
        return;
    if (down)
        m_keysDown.push_back(code);
    else
        m_keysDown.erase(held);
    if (m_outputOpen)
        m_output->key(code, down);
}

void Engine::openOutput()
{
    if (m_outputOpen)
        return;
    std::string error;
    m_outputOpen = m_output->open(error);
    if (m_outputOpen)
        emit outputOpened(QString::fromStdString(m_output->mouseNode()));
    else
        emit outputFailed(QString::fromStdString(error));
}

void Engine::applyButton(int button, bool down)
{
    const auto held = std::ranges::find(m_buttonsDown, button);
    if (down == (held != m_buttonsDown.end()))
        return;
    if (down)
        m_buttonsDown.push_back(button);
    else
        m_buttonsDown.erase(held);
    if (m_outputOpen)
        m_output->button(button, down);
}

void Engine::releaseAll()
{
    m_zooming = false;
    while (!m_buttonsDown.empty())
        applyButton(m_buttonsDown.back(), false);
    while (!m_keysDown.empty())
        applyKey(m_keysDown.back(), false);
    if (std::exchange(m_penNear, false) && m_outputOpen)
        m_output->pen(0, 0, 0, 0);
    if (m_pad)
        setPad({});
}

void Engine::setPad(const Pad &pad)
{
    if (m_pad == pad)
        return;
    m_pad = pad;
    if (m_outputOpen)
        m_output->pad(pad);
}

// A game shakes the controller: the phone in the hand vibrates.
void Engine::rumble()
{
    const auto now = m_output->readPad();
    if (!now || !m_session)
        return;
    Writer w;
    w.u16(now->strong).u16(now->weak).u16(now->milliseconds);
    queueOwnEvent(PcRumble, std::move(w.data));
    sendData(clockUs());
}

void Engine::movePointer(const Motion &to)
{
    const int64_t target[5] = {
        std::llround(to.x * m_unitsPerPixel), std::llround(to.y * m_unitsPerPixel),
        std::llround(to.scrollX), std::llround(to.scrollY), std::llround(to.zoom),
    };
    int step[5];
    for (int i = 0; i < 5; ++i) {
        step[i] = static_cast<int>(std::clamp<int64_t>(target[i] - m_sent[i], -20'000, 20'000));
        m_sent[i] = target[i];
    }
    if (m_paused || !m_outputOpen)
        return;
    m_output->move(step[0], step[1]);
    if (step[4]) {
        if (!m_zooming && std::ranges::find(m_keysDown, KEY_LEFTCTRL) == m_keysDown.end()) {
            m_zooming = true;
            applyKey(KEY_LEFTCTRL, true);
        }
        m_lastZoom = clockUs();
        m_output->wheel(step[4], 0);
    } else if (step[2] || step[3]) {
        if (m_zooming) {
            m_zooming = false;
            applyKey(KEY_LEFTCTRL, false);
        }
        m_output->wheel(step[3], step[2]);
    }
}

// --- sending --------------------------------------------------------------------------------------------

void Engine::queueOwnEvent(uint8_t type, Bytes payload)
{
    if (m_session)
        m_session->unconfirmed.push_back({m_session->nextOwnEvent++, type, std::move(payload), 0});
}

void Engine::sendInfo()
{
    Writer w;
    w.u16(static_cast<uint16_t>(m_screenWidth)).u16(static_cast<uint16_t>(m_screenHeight)).string(m_setup.name);
    queueOwnEvent(PcInfo, std::move(w.data));
    sendData(clockUs());
}

void Engine::sendData(int64_t now, uint8_t extraFlags)
{
    Session &session = *m_session;
    Writer events;
    uint8_t count = 0;
    for (auto &event : session.unconfirmed) {
        if (count == 255 || events.data.size() + event.payload.size() + 7 > kMaxPacket - 80)
            break;
        events.u32(event.id).u8(event.type).u16(static_cast<uint16_t>(event.payload.size())).raw(event.payload);
        event.sentAt = now;
        ++count;
    }
    Writer plain;
    plain.u32(session.echoTime).u32(session.lastEvent).u8((m_paused ? FlagPaused : 0) | extraFlags).u8(count).raw(events.data);
    session.echoTime = 0;  // only the direct answer says something about the round trip

    Writer packet = Writer::packet(Data);
    packet.u32(session.number).u64(++session.counter);
    const Bytes sealed = session.out->seal(session.counter, packet.data, plain.data);
    packet.raw(sealed);
    session.lastSent = now;
    sendTo(packet.data, session.address);
}

void Engine::sendTo(const Bytes &packet, const sockaddr_in &to)
{
    sendto(m_socket, packet.data(), packet.size(), 0, reinterpret_cast<const sockaddr *>(&to), sizeof to);
}

}  // namespace symbolon
