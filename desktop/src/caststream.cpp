#include "caststream.h"

#include "videodecoder.h"

#include <QJsonDocument>
#include <QTimer>

#include <chrono>

namespace symbolon {

namespace {
constexpr int kConsent = 130;  // seconds: somebody has to find the phone first
constexpr int kSilence = 10;  // the phone says something at least every 3 seconds
constexpr auto kSlowest = std::chrono::milliseconds(200);

QString text(View data) { return QString::fromUtf8(reinterpret_cast<const char *>(data.data()), static_cast<qsizetype>(data.size())); }
}  // namespace

std::shared_ptr<CastStream> CastStream::open(ChannelServer *channel, const Id &phone, const QJsonObject &request)
{
    // the last one to let go may be the thread of the connection
    const std::shared_ptr<CastStream> stream(new CastStream, [](CastStream *s) { s->deleteLater(); });
    channel->openStream(
        phone, [stream, request](SecureSocket &socket) { stream->run(request, socket); }, [stream] { emit stream->over(QStringLiteral("lost")); });
    // the phone gives up if it hears nothing for a while
    auto *alive = new QTimer(stream.get());
    connect(alive, &QTimer::timeout, stream.get(), [raw = stream.get()] { raw->write(Packet::Alive, {}); });
    alive->start(5000);
    return stream;
}

void CastStream::stop()
{
    write(Packet::End, {});
    drop();
}

void CastStream::drop()
{
    const std::scoped_lock lock(m_writing);
    m_stopped = true;
    if (m_socket)
        m_socket->shutdown();
}

void CastStream::change(const QJsonObject &what)
{
    const QByteArray json = QJsonDocument(what).toJson(QJsonDocument::Compact);
    write(Packet::Change, {reinterpret_cast<const uint8_t *>(json.constData()), static_cast<size_t>(json.size())});
}

void CastStream::wantKey() { write(Packet::WantKey, {}); }

QImage CastStream::newest()
{
    const std::scoped_lock lock(m_showing);
    m_told = false;
    return m_newest;
}

bool CastStream::silent() const { return std::chrono::steady_clock::now() - m_heard.load() > std::chrono::seconds(5); }

void CastStream::write(Packet what, View data)
{
    Writer w;
    w.u8(static_cast<uint8_t>(what)).raw(data);
    const std::scoped_lock lock(m_writing);
    if (m_socket && !m_stopped)
        m_socket->write(w.data);
}

void CastStream::run(const QJsonObject &request, SecureSocket &socket)
{
    bool asked = false;
    {
        const std::scoped_lock lock(m_writing);
        if (!m_stopped && socket.writeMessage({request, {}})) {
            m_socket = &socket;
            asked = true;
        }
    }
    if (asked)
        emit this->asked();
    QString reason = QStringLiteral("lost");
    socket.setTimeout(kConsent);
    bool agreed = false;
    if (const auto answer = asked ? socket.readMessage() : std::nullopt) {
        agreed = answer->body[QStringLiteral("ok")].toBool();
        if (!agreed)
            reason = answer->text("error");
    }
    if (agreed) {
        m_heard = std::chrono::steady_clock::now();
        emit begun();
        socket.setTimeout(kSilence);
    }

    VideoDecoder decoder;
    bool waiting = true;  // for a picture that stands on its own
    bool stereo = true;
    auto shown = std::chrono::steady_clock::now();
    while (const auto piece = agreed ? socket.read() : std::nullopt) {
        m_heard = std::chrono::steady_clock::now();
        Reader reader(*piece);
        const auto what = static_cast<Packet>(reader.u8());
        const uint32_t number = reader.u32();
        const uint32_t time = reader.u32();
        if (!reader.ok)
            break;
        const View data = reader.raw(reader.left());
        {
            const std::scoped_lock lock(hooks);
            if (copy)
                copy(what, time, data);
            if (what == Packet::Sound && sound)
                sound(data, stereo);
        }
        if (what == Packet::End) {
            reason = text(data);
            break;
        }
        if (what == Packet::Format) {
            const QJsonObject body = QJsonDocument::fromJson(text(data).toUtf8()).object();
            stereo = body[QStringLiteral("channels")].toInt(2) == 2;
            waiting = true;
            decoder.reset();
            emit format(body);
        } else if (what == Packet::State) {
            emit state(QJsonDocument::fromJson(text(data).toUtf8()).object());
        } else if (what == Packet::Key || (what == Packet::Picture && !waiting)) {
            const bool good = decoder.decode(data);
            waiting = decoder.broken();
            if (waiting)
                wantKey();
            // only the newest one is worth the work, but a few have to come through even if this PC cannot keep up
            const auto now = std::chrono::steady_clock::now();
            if (good && !waiting && (!socket.pending() || now - shown > kSlowest)) {
                shown = now;
                {
                    const std::scoped_lock lock(hooks);
                    if (picture)
                        picture(decoder.frame());
                }
                if (seen) {
                    QImage image = decoder.picture();
                    bool tell = false;
                    {
                        const std::scoped_lock lock(m_showing);
                        m_newest = std::move(image);
                        tell = !std::exchange(m_told, true);
                    }
                    if (tell)
                        emit fresh();
                }
            }
        } else if (what == Packet::Picture) {
            wantKey();
        }
        if (number) {
            Writer seen;
            seen.u32(number);
            write(Packet::Seen, seen.data);
        }
    }
    const std::scoped_lock lock(m_writing);
    m_socket = nullptr;
    emit over(m_stopped ? QString() : reason);
}

}  // namespace symbolon
