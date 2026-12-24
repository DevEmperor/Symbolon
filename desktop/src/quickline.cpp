#include "quickline.h"

#include <QtEndian>

#include <algorithm>

#ifdef Q_OS_LINUX
#include <linux/sockios.h>
#endif
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/socket.h>

namespace symbolon {

namespace {
constexpr qint64 kMostFrame = 5 * 1024 * 1024;
constexpr int kHandshake = 15'000;   // ms for each step
constexpr int kAlive = 10'000;       // ms until the other side gets a sign of life
constexpr int kSilence = 90'000;     // ms without one until it counts as gone
constexpr int kStall = 30'000;       // ms that it may take no byte
const QByteArray kNextProtocol = "AES_256_CBC-HMAC_SHA256";
constexpr int kP256 = 100;           // P256_SHA512

enum OfflineType { ConnectionRequest = 1, ConnectionResponse = 2, PayloadTransfer = 3, KeepAlive = 5, Disconnection = 6 };
enum UkeyType { Alert = 1, ClientInit = 2, ServerInit = 3, ClientFinish = 4 };
enum PayloadType { BytesPayload = 1, FilePayload = 2 };

View view(QByteArrayView data) { return {reinterpret_cast<const uint8_t *>(data.data()), size_t(data.size())}; }
QByteArray bytes(View data) { return QByteArray(reinterpret_cast<const char *>(data.data()), qsizetype(data.size())); }
QByteArray randomText(size_t size)
{
    QByteArray data(qsizetype(size), Qt::Uninitialized);
    randomBytes(reinterpret_cast<uint8_t *>(data.data()), size);
    return data;
}

// OfflineFrame { version = 1, v1 = 2 { type = 1, … } }
ProtoWriter offline(OfflineType type, int field, const ProtoWriter &body)
{
    return ProtoWriter().number(1, 1).part(2, ProtoWriter().number(1, type).part(field, body));
}

// Ukey2Message { message_type = 1, message_data = 2 }
QByteArray ukey(UkeyType type, const ProtoWriter &body) { return ProtoWriter().number(1, type).part(2, body).data(); }

// ConnectionResponseFrame { status = 1, response = 3, os_info = 4 { type = 1 } }
QByteArray accepted() { return offline(ConnectionResponse, 3, ProtoWriter().number(1, 0).number(3, 1).part(4, ProtoWriter().number(1, 100))).data(); }

// A number as Java writes it: without zeros before it, except for one if it would be negative without it
QByteArray coordinate(View value)
{
    QByteArray out = bytes(value);
    while (out.size() > 1 && out[0] == '\0' && !(out[1] & 0x80))
        out.remove(0, 1);
    return out[0] & 0x80 ? out.prepend('\0') : out;
}

// GenericPublicKey { type = 1, ec_p256_public_key = 2 { x = 1, y = 2 } }
ProtoWriter publicKey(const KeyPair &key)
{
    const View all(key.publicKey());
    return ProtoWriter().number(1, 1).part(2, ProtoWriter().bytes(1, coordinate(all.subspan(1, 32))).bytes(2, coordinate(all.subspan(33, 32))));
}

std::optional<PublicKey> readKey(const ProtoReader &key)
{
    const ProtoReader point = key.part(2);
    PublicKey out{};
    out[0] = 4;
    for (int i = 0; i < 2; ++i) {
        QByteArrayView number = point.bytes(1 + i);
        while (number.size() > 32 && number[0] == '\0')
            number = number.sliced(1);
        if (number.isEmpty() || number.size() > 32)
            return {};
        std::ranges::copy(view(number), out.begin() + 33 + 32 * i - number.size());
    }
    return out;
}

// Both devices show the same four digits if nobody sits between them.
QString pinOf(View key)
{
    int hash = 0;
    int factor = 1;
    for (const uint8_t byte : key) {
        hash = (hash + int8_t(byte) * factor) % 9973;
        factor = factor * 31 % 9973;
    }
    return QStringLiteral("%1").arg(std::abs(hash), 4, 10, QLatin1Char('0'));
}
}  // namespace

QuickLine::QuickLine(int line, std::function<bool()> stop) : m_line(line), m_stop(std::move(stop))
{
    const int yes = 1;  // many small messages, and each one is waited for
    setsockopt(m_line, IPPROTO_TCP, TCP_NODELAY, &yes, sizeof yes);
    m_lastSent.start();
    m_lastHeard.start();
}

// --- bytes --------------------------------------------------------------------------------------------------

bool QuickLine::put(const QByteArray &frame)
{
    QByteArray out(4, Qt::Uninitialized);
    qToBigEndian(quint32(frame.size()), out.data());
    out += frame;
    QByteArrayView rest(out);
    QElapsedTimer stalled;
    stalled.start();
    while (!rest.isEmpty() && !m_over) {
        const ssize_t n = ::send(m_line, rest.data(), size_t(rest.size()), MSG_DONTWAIT | MSG_NOSIGNAL);
        if (n > 0) {
            rest = rest.sliced(n);
            stalled.start();
            continue;
        }
        if (n < 0 && errno != EAGAIN && errno != EINTR)
            m_over = true;
        pollfd ask{m_line, POLLOUT, 0};
        ::poll(&ask, 1, 200);
        // half a frame would make all that follows unreadable, so stopping here means hanging up
        if (stalled.hasExpired(kStall) || (stalled.hasExpired(1000) && m_stop()))
            m_over = true;
    }
    m_lastSent.start();
    return !m_over;
}

std::optional<QByteArray> QuickLine::get(int ms)
{
    QElapsedTimer waited;
    waited.start();
    while (!m_over) {
        if (m_in.size() >= 4) {
            const quint32 size = qFromBigEndian<quint32>(m_in.constData());
            if (size > kMostFrame) {
                m_over = true;
                return {};
            }
            if (m_in.size() >= 4 + qsizetype(size)) {
                const QByteArray frame = m_in.mid(4, size);
                m_in.remove(0, 4 + size);
                m_lastHeard.start();
                return frame;
            }
        }
        const qint64 left = ms - waited.elapsed();
        pollfd ask{m_line, POLLIN, 0};
        const int ready = ::poll(&ask, 1, int(std::clamp<qint64>(left, 0, 200)));
        if (ready > 0) {
            char piece[64 * 1024];
            const ssize_t n = ::recv(m_line, piece, sizeof piece, MSG_DONTWAIT);
            if (n > 0)
                m_in.append(piece, n);
            else if (n == 0 || (errno != EAGAIN && errno != EINTR))
                m_over = true;
            continue;
        }
        if (left <= 0 || m_stop())
            return {};
    }
    return {};
}

// --- the exchange of keys (UKEY2) ---------------------------------------------------------------------------

bool QuickLine::alert(int why)
{
    put(ukey(Alert, ProtoWriter().number(1, quint64(why))));
    m_over = true;
    return false;
}

bool QuickLine::agree(const KeyPair &own, const ProtoReader &other, const QByteArray &first, const QByteArray &second, bool server)
{
    const auto theirs = readKey(other);
    const auto common = theirs ? own.agree(*theirs) : std::nullopt;
    if (!common)
        return false;
    const Key secret = sha256({*common});
    const QByteArray both = first + second;
    const std::string_view info(both.constData(), size_t(both.size()));
    m_shared = hkdf(secret, asBytes("UKEY2 v1 auth"), info, 32);
    const Bytes next = hkdf(secret, asBytes("UKEY2 v1 next"), info, 32);
    m_pin = pinOf(m_shared);

    const Key deviceSalt = sha256({asBytes("D2D")});
    const Key messageSalt = sha256({asBytes("SecureMessage")});
    const Bytes client = hkdf(next, deviceSalt, "client", 32);
    const Bytes host = hkdf(next, deviceSalt, "server", 32);
    const Bytes &mine = server ? host : client;
    const Bytes &its = server ? client : host;
    m_sealKey = hkdf(mine, messageSalt, "ENC:2", 32);
    m_signKey = hkdf(mine, messageSalt, "SIG:1", 32);
    m_openKey = hkdf(its, messageSalt, "ENC:2", 32);
    m_checkKey = hkdf(its, messageSalt, "SIG:1", 32);
    return true;
}

bool QuickLine::greet(const QByteArray &endpoint, const QByteArray &about, const QString &name)
{
    // ConnectionRequestFrame { endpoint_id = 1, endpoint_name = 2, mediums = 5 (5 = the same network), endpoint_info = 6 }
    put(offline(ConnectionRequest, 2, ProtoWriter().bytes(1, endpoint).bytes(2, name.toUtf8()).number(5, 5).bytes(6, about)).data());

    const KeyPair key;
    const QByteArray last = ukey(ClientFinish, ProtoWriter().part(1, publicKey(key)));
    // Ukey2ClientInit { version = 1, random = 2, cipher_commitments = 3 { handshake_cipher = 1, commitment = 2 }, next_protocol = 4 }
    const QByteArray first = ukey(ClientInit, ProtoWriter().number(1, 1).bytes(2, randomText(32))
                                                  .part(3, ProtoWriter().number(1, kP256).bytes(2, bytes(sha512(view(last))))).bytes(4, kNextProtocol));
    put(first);

    const auto second = get(kHandshake);
    if (!second)
        return false;
    const ProtoReader message(*second);
    if (!message.good() || message.number(1) != ServerInit)
        return message.number(1) == Alert ? false : alert(2);
    // Ukey2ServerInit { version = 1, random = 2, handshake_cipher = 3, public_key = 4 }
    const ProtoReader init = message.part(2);
    if (init.number(1) != 1)
        return alert(100);
    if (init.bytes(2).size() != 32)
        return alert(101);
    if (init.number(3) != kP256)
        return alert(102);
    if (!agree(key, init.part(4), first, *second, false))
        return alert(104);
    put(last);
    put(accepted());

    // from here on, only this one comes without encryption
    const auto answer = get(kHandshake);
    const ProtoReader reply = ProtoReader(answer ? QByteArrayView(*answer) : QByteArrayView()).part(2);
    return reply.number(1) == ConnectionResponse && reply.part(3).number(3) == 1;
}

bool QuickLine::welcome(QByteArray &about)
{
    const auto request = get(kHandshake);
    if (!request)
        return false;
    const ProtoReader wish = ProtoReader(*request).part(2);
    if (wish.number(1) != ConnectionRequest)
        return false;
    about = wish.part(2).bytes(6).toByteArray();

    const auto first = get(kHandshake);
    if (!first)
        return false;
    const ProtoReader message(*first);
    if (!message.good())
        return alert(1);
    if (message.number(1) != ClientInit)
        return alert(2);
    const ProtoReader init = message.part(2);
    if (!init.good())
        return alert(4);
    if (init.number(1) != 1)
        return alert(100);
    if (init.bytes(2).size() != 32)
        return alert(101);
    QByteArray promised;
    for (const QByteArrayView one : init.all(3)) {
        if (const ProtoReader commitment(one); commitment.number(1) == kP256)
            promised = commitment.bytes(2).toByteArray();
    }
    if (promised.isEmpty())
        return alert(102);
    if (init.bytes(4) != kNextProtocol)
        return alert(103);

    const KeyPair key;
    const QByteArray second = ukey(ServerInit, ProtoWriter().number(1, 1).bytes(2, randomText(32)).number(3, kP256).part(4, publicKey(key)));
    put(second);
    const auto last = get(kHandshake);
    if (!last)
        return false;
    // it has promised this key before it saw ours
    if (!equalConstantTime(sha512(view(*last)), view(promised)))
        return false;
    const ProtoReader finish(*last);
    if (finish.number(1) != ClientFinish || !agree(key, finish.part(2).part(1), *first, second, true))
        return false;
    const auto answer = get(kHandshake);
    const ProtoReader reply = ProtoReader(answer ? QByteArrayView(*answer) : QByteArrayView()).part(2);
    if (reply.number(1) != ConnectionResponse || reply.part(3).number(3) == 2)
        return false;
    return put(accepted());
}

// --- what is encrypted --------------------------------------------------------------------------------------

bool QuickLine::send(const ProtoWriter &frame)
{
    if (m_over || m_sealKey.empty())  // without keys there is nobody to talk to
        return false;
    // DeviceToDeviceMessage { message = 1, sequence_number = 2 }
    const QByteArray plain = ProtoWriter().bytes(1, frame.data()).number(2, quint64(++m_sent)).data();
    const auto start = randomArray<16>();
    // HeaderAndBody { header = 1 { signature_scheme = 1 (HMAC_SHA256), encryption_scheme = 2 (AES_256_CBC), iv = 5,
    // public_metadata = 6 { type = 1 (DEVICE_TO_DEVICE_MESSAGE), version = 2 } }, body = 2 }
    const QByteArray inside = ProtoWriter()
                                  .part(1, ProtoWriter().number(1, 1).number(2, 2).bytes(5, bytes(start)).part(6, ProtoWriter().number(1, 13).number(2, 1)))
                                  .bytes(2, bytes(cbcSeal(m_sealKey, start, view(plain))))
                                  .data();
    return put(ProtoWriter().bytes(1, inside).bytes(2, bytes(hmac(m_signKey, {view(inside)}))).data());
}

std::optional<QByteArray> QuickLine::unseal(const QByteArray &frame)
{
    const ProtoReader message(frame);
    if (!equalConstantTime(hmac(m_checkKey, {view(message.bytes(1))}), view(message.bytes(2))))
        return {};
    const ProtoReader inside = message.part(1);
    const auto plain = cbcOpen(m_openKey, view(inside.part(1).bytes(5)), view(inside.bytes(2)));
    if (!plain)
        return {};
    const ProtoReader numbered(QByteArrayView(plain->data(), qsizetype(plain->size())));
    if (qint32(numbered.number(2)) != ++m_received)
        return {};
    return numbered.bytes(1).toByteArray();
}

QuickLine::Event QuickLine::next(int ms)
{
    QElapsedTimer waited;
    waited.start();
    while (true) {
        if (m_lastSent.hasExpired(kAlive))
            send(offline(KeepAlive, 6, ProtoWriter().number(1, 0)));
        const auto frame = get(int(std::clamp<qint64>(ms - waited.elapsed(), 0, 1000)));
        if (!frame) {
            if (m_over || m_lastHeard.hasExpired(kSilence))
                return {.what = Event::Gone};
            if (waited.elapsed() >= ms || m_stop())
                return {};
            continue;
        }
        const auto plain = unseal(*frame);
        const ProtoReader offlineFrame = plain ? ProtoReader(*plain).part(2) : ProtoReader();
        if (!plain) {
            m_over = true;
            return {.what = Event::Gone};
        }
        switch (offlineFrame.number(1)) {
        case KeepAlive:
            if (!offlineFrame.part(6).number(1))
                send(offline(KeepAlive, 6, ProtoWriter().number(1, 1)));
            continue;
        case Disconnection: return {.what = Event::Bye};
        case PayloadTransfer: break;
        default: continue;  // such as the offer to go on over another way
        }
        // PayloadTransferFrame { packet_type = 1, payload_header = 2 { id = 1, type = 2, total_size = 3 },
        // payload_chunk = 3 { flags = 1, offset = 2, body = 3 }, control_message = 4 { event = 1 } }
        const ProtoReader transfer = offlineFrame.part(4);
        const ProtoReader header = transfer.part(2);
        const ProtoReader chunk = transfer.part(3);
        if (transfer.number(1) == 2) {
            if (const auto event = transfer.part(4).number(1); event == 1 || event == 2)
                return {.what = Event::Cancelled};
            continue;
        }
        Event event{.id = qint64(header.number(1)), .at = qint64(chunk.number(2)), .last = (chunk.number(1) & 1) != 0, .data = chunk.bytes(3).toByteArray()};
        if (header.number(2) == FilePayload) {
            event.what = Event::Piece;
            return event;
        }
        if (header.number(2) != BytesPayload)
            continue;
        QByteArray &whole = m_parts[event.id];
        if (event.at != whole.size() || whole.size() + event.data.size() > kMostFrame || m_parts.size() > 64) {
            m_over = true;
            return {.what = Event::Gone};
        }
        whole += event.data;
        if (!event.last)
            continue;
        event.data = m_parts.take(event.id);
        // Frame { version = 1, v1 = 2 { type = 1, … } }
        event.what = Event::Bytes;
        event.type = int(ProtoReader(event.data).part(2).number(1));
        return event;
    }
}

bool QuickLine::payload(int kind, qint64 id, qint64 total, qint64 at, QByteArrayView data, bool last)
{
    return send(offline(PayloadTransfer, 4, ProtoWriter().number(1, 1)
                                                .part(2, ProtoWriter().number(1, quint64(id)).number(2, quint64(kind)).number(3, quint64(total)).number(4, 0))
                                                .part(3, ProtoWriter().number(1, last ? 1 : 0).number(2, quint64(at)).bytes(3, data))));
}

bool QuickLine::sendPiece(qint64 id, qint64 total, qint64 at, QByteArrayView data, bool last) { return payload(FilePayload, id, total, at, data, last); }

// Android sends everything first, and then says that this was all. It is safe to do the same.
bool QuickLine::sendBytes(qint64 id, const QByteArray &data)
{
    return payload(BytesPayload, id, data.size(), 0, data, false) && payload(BytesPayload, id, data.size(), data.size(), {}, true);
}

bool QuickLine::sendResult() { return sendSetup(PairedKeyResult, 5, ProtoWriter().number(1, 3)); }  // PairedKeyResultFrame { status = 1 (UNABLE) }

bool QuickLine::sendSetup(SetupType type, int field, const ProtoWriter &body)
{
    ProtoWriter inside;
    inside.number(1, quint64(type));
    if (field > 0)
        inside.part(field, body);
    const auto id = randomArray<8>();
    return sendBytes(qint64(qFromBigEndian<quint64>(id.data()) >> 1), ProtoWriter().number(1, 1).part(2, inside).data());
}

bool QuickLine::sendAnswer(Answer answer) { return sendSetup(Response, 3, ProtoWriter().number(1, answer)); }

bool QuickLine::sendPairing(const QByteArray &signature)
{
    // PairedKeyEncryptionFrame { signed_data = 1, secret_id_hash = 2, qr_code_handshake_data = 4 }
    ProtoWriter body;
    body.bytes(1, randomText(72)).bytes(2, randomText(6));
    if (!signature.isEmpty())
        body.bytes(4, signature);
    return sendSetup(PairedKeyEncryption, 4, body);
}

bool QuickLine::finish()
{
    if (m_over || !send(offline(Disconnection, 7, ProtoWriter())))
        return false;
    ::shutdown(m_line, SHUT_WR);
    QElapsedTimer waited;
    waited.start();
    int unsent = 0;
    while (!waited.hasExpired(60'000)) {
#ifdef Q_OS_LINUX
        ::ioctl(m_line, SIOCOUTQ, &unsent);
#endif
        if (unsent == 0 && waited.hasExpired(3000))
            return true;
        pollfd ask{m_line, POLLIN, 0};
        if (::poll(&ask, 1, 100) <= 0)
            continue;
        char rest[16 * 1024];
        const ssize_t n = ::recv(m_line, rest, sizeof rest, MSG_DONTWAIT);
        if (n == 0)
            return true;
        if (n < 0 && errno != EAGAIN && errno != EINTR)
            return unsent == 0;
    }
    return false;
}

}  // namespace symbolon
