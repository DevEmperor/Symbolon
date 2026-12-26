#include "screenshow.h"

#include "caststream.h"
#include "soundtap.h"

#include <QJsonArray>
#include <QJsonDocument>

#include <algorithm>
#include <thread>

namespace symbolon {

namespace {
using namespace std::chrono_literals;
constexpr int kSilence = 20;  // seconds, the phone says something every five
constexpr int kLeast = 1'000'000;  // bits per second
// From outside, nobody knows what the way carries, and it can be hardly anything. So it begins with little there, and gets better quickly.
constexpr int kCareful = 800'000;
constexpr int kLeastOutside = 250'000;
constexpr int kSound = 1'536'000;
// a picture that stands still is sent a few more times, and gets sharper with each of them
constexpr std::array kAgain{60ms, 120ms, 250ms, 500ms, 800ms};

View view(const QByteArray &bytes) { return {reinterpret_cast<const uint8_t *>(bytes.constData()), static_cast<size_t>(bytes.size())}; }

// The largest size of this shape whose longer side is not longer than wished.
QSize fit(QSize from, int longest)
{
    const double part = std::min(1.0, static_cast<double>(longest) / std::max(from.width(), from.height()));
    return {std::max(2, static_cast<int>(from.width() * part) / 2 * 2), std::max(2, static_cast<int>(from.height() * part) / 2 * 2)};
}
}  // namespace

ScreenShow::ScreenShow(const QJsonObject &request)
    : m_withPicture(request[QStringLiteral("kind")].toString() != QLatin1String("pc-sound")), m_secondScreen(request[QStringLiteral("second")].toBool()),
      m_ofCamera(request[QStringLiteral("kind")].toString() == QLatin1String("pc-camera")), m_longest(std::clamp(request[QStringLiteral("size")].toInt(1600), 320, 3840)), m_fps(std::clamp(request[QStringLiteral("fps")].toInt(30), 5, 120)),
      m_most(std::clamp(request[QStringLiteral("rate")].toInt(8'000'000), 500'000, 60'000'000)), m_monitor(std::max(0, request[QStringLiteral("monitor")].toInt())),
      m_soundWanted(!m_withPicture || request[QStringLiteral("sound")].toBool()), m_rate(m_most)
{
}

ScreenShow::~ScreenShow() = default;

void ScreenShow::begin(ScreenSource *source)
{
    const std::scoped_lock lock(m_mutex);
    if (m_state != State::Waiting)
        return;
    m_source = source;
    m_state = State::Running;
    m_wake.notify_all();
}

void ScreenShow::refuse(const QString &why)
{
    const std::scoped_lock lock(m_mutex);
    if (m_state != State::Waiting)
        return;
    m_reason = why;
    m_state = State::Refused;
    m_wake.notify_all();
}

void ScreenShow::stop(const QString &why)
{
    const std::scoped_lock lock(m_mutex);
    if (m_state == State::Waiting) {
        m_state = State::Refused;
    } else if (m_state == State::Running) {
        m_state = State::Stopped;
    } else {
        return;
    }
    m_reason = why;
    if (m_source)
        m_source->wake();
    m_wake.notify_all();
}

void ScreenShow::wait()
{
    std::unique_lock lock(m_mutex);
    m_wake.wait(lock, [this] { return m_finished; });
}

void ScreenShow::run(SecureSocket &socket, bool dryRun)
{
    {
        const std::scoped_lock lock(m_mutex);
        m_socket = &socket;
        m_dryRun = dryRun;
        m_outside = socket.outside;
        if (m_outside)
            m_rate = std::min(m_rate, kCareful);
    }
    std::thread sender([this] { send(); });
    socket.setTimeout(kSilence);
    while (const auto packet = socket.read())
        heard(*packet);
    stop({});
    {
        const std::scoped_lock lock(m_mutex);
        m_heardAll = true;
    }
    m_wake.notify_all();
    sender.join();
    // a button that is still held would stay so
    for (int i = 0; i < 3; ++i) {
        if (m_buttons[i])
            m_source->button(i, false);
    }
    const std::scoped_lock lock(m_mutex);
    m_finished = true;
    m_wake.notify_all();
}

// --- what the phone says ----------------------------------------------------------------------------------

void ScreenShow::heard(const Bytes &packet)
{
    Reader reader(packet);
    const auto what = static_cast<Packet>(reader.u8());
    if (what == Packet::Input)
        return point(reader);
    const std::scoped_lock lock(m_mutex);
    if (what == Packet::Seen) {
        const uint32_t number = reader.u32();
        const auto found = std::ranges::find(m_flying, number, &Flying::number);
        if (found == m_flying.end())
            return;
        // slowly back up, so that one lucky picture does not count for ever
        m_trip = std::min(m_trip + 1ms, Clock::now() - found->at);
        m_flying.erase(m_flying.begin(), found + 1);
    } else if (what == Packet::WantKey) {
        m_key = true;
    } else if (what == Packet::Change) {
        const View data = reader.raw(reader.left());
        const QJsonObject body = QJsonDocument::fromJson(QByteArray(reinterpret_cast<const char *>(data.data()), static_cast<qsizetype>(data.size()))).object();
        m_longest = std::clamp(body[QStringLiteral("size")].toInt(m_longest), 320, 3840);
        m_fps = std::clamp(body[QStringLiteral("fps")].toInt(m_fps), 5, 120);
        m_most = std::clamp(body[QStringLiteral("rate")].toInt(m_most), 500'000, 60'000'000);
        m_monitor = std::max(0, body[QStringLiteral("monitor")].toInt(m_monitor));
        m_paused = body[QStringLiteral("pause")].toBool(m_paused);
        m_soundWanted = body[QStringLiteral("sound")].toBool(m_soundWanted);
        m_changed = true;
        if (m_source)
            m_source->wake();
    } else if (what == Packet::End) {
        m_socket->shutdown();
    }
    m_wake.notify_all();
}

void ScreenShow::point(Reader &reader)
{
    ScreenSource *source = nullptr;
    {
        const std::scoped_lock lock(m_mutex);
        if (m_state != State::Running || !m_source || !m_source->canPoint())
            return;
        source = m_source;
    }
    while (reader.ok && reader.left() > 0) {
        switch (reader.u8()) {
        case 0: {
            const double x = reader.u16() / 65535.0, y = reader.u16() / 65535.0;
            if (reader.ok)
                source->move(x, y);
            break;
        }
        case 1: {
            const uint8_t index = reader.u8();
            const bool down = reader.u8();
            if (!reader.ok || index >= m_buttons.size() || m_buttons[index] == down)
                break;
            m_buttons[index] = down;
            source->button(index, down);
            break;
        }
        case 2: {
            const auto vertical = static_cast<int16_t>(reader.u16());
            const auto horizontal = static_cast<int16_t>(reader.u16());
            if (reader.ok)
                source->wheel(vertical, horizontal);
            break;
        }
        default: return;
        }
    }
}

// --- what the phone gets ----------------------------------------------------------------------------------

bool ScreenShow::write(uint8_t kind, uint32_t number, View data)
{
    const auto now = std::chrono::duration_cast<std::chrono::microseconds>(Clock::now().time_since_epoch()).count();
    Writer packet;
    packet.data.reserve(data.size() + 9);
    packet.u8(kind).u32(number).u32(static_cast<uint32_t>(now)).raw(data);
    return m_socket->write(packet.data);
}

uint32_t ScreenShow::picture(uint8_t kind, View data)
{
    const std::scoped_lock writing(m_writing);
    const uint32_t number = ++m_number;
    {
        const std::scoped_lock lock(m_mutex);
        m_flying.push_back({number, Clock::now()});
    }
    write(kind, number, data);
    return number;
}

void ScreenShow::tellFormat(QSize picture)
{
    QJsonObject body{{QStringLiteral("sound"), m_tap != nullptr}};
    if (m_source) {
        QJsonArray monitors;
        for (const ScreenSource::Monitor &monitor : m_source->monitors())
            monitors.append(QJsonObject{{QStringLiteral("name"), monitor.name}, {QStringLiteral("width"), monitor.size.width()}, {QStringLiteral("height"), monitor.size.height()}});
        body[QStringLiteral("width")] = picture.width();
        body[QStringLiteral("height")] = picture.height();
        body[QStringLiteral("monitors")] = monitors;
        const std::scoped_lock lock(m_mutex);
        body[QStringLiteral("monitor")] = std::min<int>(m_monitor, static_cast<int>(monitors.size()) - 1);
        body[QStringLiteral("point")] = m_source->canPoint();
    }
    const std::scoped_lock writing(m_writing);
    write(static_cast<uint8_t>(Packet::Format), ++m_number, view(QJsonDocument(body).toJson(QJsonDocument::Compact)));
}

void ScreenShow::sound(bool on)
{
    if (!on) {
        m_tap.reset();
    } else if (!m_tap) {
        m_tap = SoundTap::open(m_dryRun, [this](View samples) {
            if (Clock::now() < m_quietUntil.load())
                return;
            const std::scoped_lock writing(m_writing);
            write(static_cast<uint8_t>(Packet::Sound), ++m_number, samples);
        });
    }
}

void ScreenShow::send()
{
    {
        std::unique_lock lock(m_mutex);
        // the phone hears something while somebody decides
        while (!m_wake.wait_for(lock, 5s, [this] { return m_state != State::Waiting; })) {
        }
        const bool agreed = m_state == State::Running;
        QJsonObject answer{{QStringLiteral("ok"), agreed}};
        if (!agreed)
            answer[QStringLiteral("error")] = m_reason;
        lock.unlock();
        if (!m_socket->writeMessage({answer, {}}) || !agreed)
            return hangUp();
    }
    bool wanted = false;
    {
        const std::scoped_lock lock(m_mutex);
        wanted = m_soundWanted;
    }
    sound(wanted);
    if (m_source) {
        show();
    } else {
        tellFormat({});
        std::unique_lock lock(m_mutex);
        // While nothing plays, the phone hears only this. Its own packets wake this thread up all the time, so it needs a moment, not a while.
        auto next = Clock::now() + 5s;
        while (m_state == State::Running) {
            if (m_wake.wait_until(lock, next) != std::cv_status::timeout && Clock::now() < next)
                continue;
            lock.unlock();
            {
                const std::scoped_lock writing(m_writing);
                write(static_cast<uint8_t>(Packet::Alive), 0, {});
            }
            next = Clock::now() + 5s;
            lock.lock();
        }
    }
    m_tap.reset();
    QByteArray reason;
    {
        const std::scoped_lock lock(m_mutex);
        reason = m_reason.toUtf8();
    }
    {
        const std::scoped_lock writing(m_writing);
        write(static_cast<uint8_t>(Packet::End), 0, view(reason));
    }
    hangUp();
}

// The phone closes the connection once it knows why. If this side did, what is still on the way there would be lost.
void ScreenShow::hangUp()
{
    m_socket->finish();
    {
        std::unique_lock lock(m_mutex);
        m_wake.wait_for(lock, 1s, [this] { return m_heardAll; });
    }
    m_socket->shutdown();
}

// Whether the phone has not yet seen so many pictures that a new one would only wait.
bool ScreenShow::full() const
{
    const auto travelling = static_cast<size_t>(m_trip * m_fps / 1s);
    return m_flying.size() >= std::clamp<size_t>(2 + travelling, 3, 12);
}

// Fewer bits if pictures have to wait again and again, and slowly back to what was wished.
void ScreenShow::adapt(bool held)
{
    m_held += held;
    ++m_shown;
    const auto now = Clock::now();
    if (now - m_judged < 2s)
        return;
    int most = 0;
    {
        const std::scoped_lock lock(m_mutex);
        most = m_most;
    }
    int rate = std::min(m_rate, most);
    const double calm = std::chrono::duration<double>(now - m_calmSince).count();
    if (m_shown > (m_outside ? 2 : 10) && m_held * 3 > m_shown) {
        // Sound is not packed, and on a slow way nothing would be left for the pictures. After a while it is tried again
        if (m_outside && m_tap && rate < 2 * kSound && now > m_quietUntil.load()) {
            m_quietUntil = now + m_quiet;
            m_quiet = std::min<Clock::duration>(m_quiet * 2, 5min);
        }
        rate = std::max(rate * 6 / 10, std::min(m_outside ? kLeastOutside : kLeast, most));
        m_calmSince = now;
        m_sent = 0;
    } else if (m_held > 0 && !m_outside) {
        m_calmSince = now;
    } else if (rate < most && calm > (m_outside ? 3 : 10)) {
        // a picture that stands still says nothing about what the way carries
        if (!m_outside || static_cast<double>(m_sent) * 8 / calm > rate / 3.0)
            rate = std::min(m_outside ? rate * 3 / 2 : rate * 5 / 4, most);
        m_calmSince = now;
        m_sent = 0;
    }
    m_judged = now;
    m_held = m_shown = 0;
    if (rate != std::exchange(m_rate, rate))
        m_encoder.setRate(rate);
}

void ScreenShow::show()
{
    const auto out = [this](View data, bool key) {
        m_sent += data.size();
        picture(static_cast<uint8_t>(key ? Packet::Key : Packet::Picture), data);
    };
    int monitor = -1, longest = 0, fps = 0;
    bool wantedSound = m_tap != nullptr, paused = false;
    QSize size, from;
    size_t again = kAgain.size();  // how often the last picture has been sent again
    auto started = Clock::now() - 1s;
    auto spoken = Clock::now();
    m_judged = m_calmSince = Clock::now();
    for (;;) {
        bool key = false, held = false, soundNow = false;
        {
            std::unique_lock lock(m_mutex);
            // the next one only when the phone keeps up. After a while without an answer, it may have thrown everything away
            held = full();
            if (!m_wake.wait_for(lock, 2s, [this] { return m_state != State::Running || m_changed || !full(); }))
                m_flying.clear();
            if (m_state != State::Running)
                return;
            m_changed = false;
            key = std::exchange(m_key, false);
            soundNow = m_soundWanted;
            fps = m_fps;
            const int wanted = std::min(m_monitor, static_cast<int>(m_source->monitors().size()) - 1);
            // a screen on which nothing moves gives no pictures. Chosen anew, it shows itself at once
            const bool anew = wanted != monitor || longest != m_longest || (paused && !m_paused);
            paused = m_paused;
            longest = m_longest;
            if (anew) {
                monitor = wanted;
                lock.unlock();
                m_source->choose(monitor);
                again = kAgain.size();
                from = {};
            }
        }
        if (soundNow != wantedSound) {
            wantedSound = soundNow;
            sound(soundNow);
            if (!size.isEmpty()) {
                tellFormat(size);
                key = true;
            }
        }
        const auto since = Clock::now() - started;
        const auto slot = std::chrono::microseconds(1'000'000 / fps);
        if (since < slot - 2ms)
            std::this_thread::sleep_for(slot - since - 1ms);

        auto patience = std::chrono::milliseconds(3000);
        if (again < kAgain.size())
            patience = kAgain[again];
        if (key && !from.isEmpty())
            patience = 0ms;
        ScreenSource::Frame frame;
        const bool fresh = m_source->take(frame, patience);
        started = Clock::now();
        bool sent = false;
        if (fresh && !paused) {
            const QSize fitting = fit(frame.size, longest);
            if (fitting != size || from.isEmpty()) {
                if (fitting != size || m_encoder.name().isEmpty()) {
                    if (!m_encoder.open(fitting, fps, m_rate)) {
                        m_source->give();
                        return stop(QStringLiteral("encoder"));
                    }
                    size = fitting;
                }
                tellFormat(size);
                key = true;
            }
            from = frame.size;
            const bool good = m_encoder.encode(frame.data, frame.stride, frame.size, key, out);
            m_source->give();
            if (!good)
                return stop(QStringLiteral("encoder"));
            again = 0;
            sent = true;
            adapt(held);
        } else if (fresh) {
            m_source->give();
        } else if (!paused && !from.isEmpty() && (key || again < kAgain.size())) {
            if (!m_encoder.repeat(key, out))
                return stop(QStringLiteral("encoder"));
            again = std::min(again + 1, kAgain.size());
            sent = true;
        }
        if (sent) {
            spoken = started;
        } else if (started - spoken > 3s) {
            const std::scoped_lock writing(m_writing);
            write(static_cast<uint8_t>(Packet::Alive), 0, {});
            spoken = started;
        }
    }
}

}  // namespace symbolon
