#include "portalscreen.h"

#include "patternscreen.h"
#include "pipewire.h"
#include "webcam.h"

#include <QDBusArgument>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusUnixFileDescriptor>
#include <QDBusVariant>
#include <QGuiApplication>
#include <QScreen>

#include <linux/input-event-codes.h>
#include <spa/param/video/format-utils.h>
#include <unistd.h>

#include <condition_variable>
#include <utility>

namespace symbolon {

namespace {
const QString kPortal = QStringLiteral("org.freedesktop.portal.Desktop");
const QString kObject = QStringLiteral("/org/freedesktop/portal/desktop");
const QString kCast = QStringLiteral("org.freedesktop.portal.ScreenCast");
const QString kRemote = QStringLiteral("org.freedesktop.portal.RemoteDesktop");
constexpr int kPatience = 110'000;  // somebody may have to come to the PC first. On a locked one, the question never shows up
}  // namespace

// --- the pictures -----------------------------------------------------------------------------------------

// One monitor at a time, over the connection that the portal has opened.
class PortalFeed {
public:
    PortalFeed(int fd, int fps, std::function<void()> lost) : m_fps(fps), m_lost(std::move(lost))
    {
        PipeWire *pipewire = PipeWire::get();
        if (!pipewire) {
            ::close(fd);
            return;
        }
        const PipeWire::Lock lock(pipewire);
        m_core = pw_context_connect_fd(pipewire->context(), fd, nullptr, 0);
    }

    ~PortalFeed()
    {
        if (!m_core)
            return;
        const PipeWire::Lock lock(PipeWire::get());
        if (m_stream)
            pw_stream_destroy(m_stream);
        pw_core_disconnect(m_core);
    }

    bool ok() const { return m_core != nullptr; }

    void show(uint32_t node)
    {
        const PipeWire::Lock lock(PipeWire::get());
        if (m_stream) {
            spa_hook_remove(&m_listener);
            pw_stream_destroy(std::exchange(m_stream, nullptr));
        }
        {
            const std::scoped_lock held(m_mutex);
            m_newest = nullptr;
            m_size = {};
        }
        m_listener = {};
        m_stream = pw_stream_new(m_core, "Symbolon", pw_properties_new(PW_KEY_MEDIA_TYPE, "Video", PW_KEY_MEDIA_CATEGORY, "Capture", PW_KEY_MEDIA_ROLE, "Screen", nullptr));
        static const pw_stream_events events = [] {
            pw_stream_events e{};
            e.version = PW_VERSION_STREAM_EVENTS;
            e.state_changed = [](void *self, pw_stream_state, pw_stream_state now, const char *) {
                if (now == PW_STREAM_STATE_ERROR || now == PW_STREAM_STATE_UNCONNECTED)
                    static_cast<PortalFeed *>(self)->m_lost();
            };
            e.param_changed = [](void *self, uint32_t id, const spa_pod *param) { static_cast<PortalFeed *>(self)->formatChanged(id, param); };
            e.remove_buffer = [](void *self, pw_buffer *buffer) { static_cast<PortalFeed *>(self)->forget(buffer); };
            e.process = [](void *self) { static_cast<PortalFeed *>(self)->process(); };
            return e;
        }();
        pw_stream_add_listener(m_stream, &m_listener, &events, this);

        std::array<uint8_t, 1024> space{};
        spa_pod_builder builder = SPA_POD_BUILDER_INIT(space.data(), static_cast<uint32_t>(space.size()));
        const spa_rectangle usual = SPA_RECTANGLE(1920, 1080), least = SPA_RECTANGLE(1, 1), most = SPA_RECTANGLE(16384, 16384);
        const spa_fraction any = SPA_FRACTION(0, 1), fastest = SPA_FRACTION(static_cast<uint32_t>(m_fps), 1), slowest = SPA_FRACTION(1, 1), thousand = SPA_FRACTION(1000, 1);
        const auto *format = static_cast<const spa_pod *>(spa_pod_builder_add_object(
            &builder, SPA_TYPE_OBJECT_Format, SPA_PARAM_EnumFormat, SPA_FORMAT_mediaType, SPA_POD_Id(SPA_MEDIA_TYPE_video), SPA_FORMAT_mediaSubtype, SPA_POD_Id(SPA_MEDIA_SUBTYPE_raw),
            SPA_FORMAT_VIDEO_format, SPA_POD_CHOICE_ENUM_Id(3, SPA_VIDEO_FORMAT_BGRx, SPA_VIDEO_FORMAT_BGRx, SPA_VIDEO_FORMAT_BGRA), SPA_FORMAT_VIDEO_size,
            SPA_POD_CHOICE_RANGE_Rectangle(&usual, &least, &most), SPA_FORMAT_VIDEO_framerate, SPA_POD_CHOICE_RANGE_Fraction(&any, &any, &thousand), SPA_FORMAT_VIDEO_maxFramerate,
            SPA_POD_CHOICE_RANGE_Fraction(&fastest, &slowest, &fastest)));
        if (pw_stream_connect(m_stream, PW_DIRECTION_INPUT, node, static_cast<pw_stream_flags>(PW_STREAM_FLAG_AUTOCONNECT | PW_STREAM_FLAG_MAP_BUFFERS), &format, 1) < 0)
            m_lost();
    }

    bool take(ScreenSource::Frame &frame, std::chrono::milliseconds patience)
    {
        std::unique_lock lock(m_mutex);
        m_wake.wait_for(lock, patience, [this] { return m_newest || m_woken; });
        m_woken = false;
        if (!m_newest)
            return false;
        m_used = std::exchange(m_newest, nullptr);
        const spa_data &data = m_used->buffer->datas[0];
        frame = {static_cast<const uint8_t *>(data.data) + data.chunk->offset, data.chunk->stride ? data.chunk->stride : m_size.width() * 4, m_size};
        return true;
    }

    void give()
    {
        {
            const std::scoped_lock lock(m_mutex);
            m_returning = std::exchange(m_used, nullptr);
        }
        m_wake.notify_all();
        const PipeWire::Lock pipewire(PipeWire::get());
        pw_buffer *buffer = nullptr;
        {
            const std::scoped_lock lock(m_mutex);
            buffer = std::exchange(m_returning, nullptr);
        }
        if (buffer)
            pw_stream_queue_buffer(m_stream, buffer);
    }

    void wake()
    {
        {
            const std::scoped_lock lock(m_mutex);
            m_woken = true;
        }
        m_wake.notify_all();
    }

private:
    void formatChanged(uint32_t id, const spa_pod *param)
    {
        spa_video_info_raw info{};
        if (id != SPA_PARAM_Format || !param || spa_format_video_raw_parse(param, &info) < 0)
            return;
        {
            const std::scoped_lock lock(m_mutex);
            m_next = QSize(static_cast<int>(info.size.width), static_cast<int>(info.size.height));
        }
        std::array<uint8_t, 512> space{};
        spa_pod_builder builder = SPA_POD_BUILDER_INIT(space.data(), static_cast<uint32_t>(space.size()));
        // only memory that can simply be read
        const auto *buffers = static_cast<const spa_pod *>(spa_pod_builder_add_object(&builder, SPA_TYPE_OBJECT_ParamBuffers, SPA_PARAM_Buffers, SPA_PARAM_BUFFERS_buffers,
                                                                                      SPA_POD_CHOICE_RANGE_Int(4, 2, 8), SPA_PARAM_BUFFERS_dataType,
                                                                                      SPA_POD_CHOICE_FLAGS_Int((1 << SPA_DATA_MemFd) | (1 << SPA_DATA_MemPtr))));
        pw_stream_update_params(m_stream, &buffers, 1);
    }

    // The memory goes away, for example because the monitor has another size now.
    void forget(pw_buffer *buffer)
    {
        std::unique_lock lock(m_mutex);
        m_wake.wait(lock, [&] { return m_used != buffer; });
        if (m_newest == buffer)
            m_newest = nullptr;
        if (m_returning == buffer)
            m_returning = nullptr;
    }

    void process()
    {
        pw_buffer *newest = nullptr;
        while (pw_buffer *buffer = pw_stream_dequeue_buffer(m_stream)) {
            const spa_data &data = buffer->buffer->datas[0];
            const bool good = data.data && data.chunk->size > 0 && !(data.chunk->flags & SPA_CHUNK_FLAG_CORRUPTED);
            if (pw_buffer *old = good ? std::exchange(newest, buffer) : buffer)
                pw_stream_queue_buffer(m_stream, old);
        }
        if (!newest)
            return;
        pw_buffer *old = nullptr;
        {
            const std::scoped_lock lock(m_mutex);
            old = std::exchange(m_newest, newest);
            m_size = m_next;
        }
        if (old)
            pw_stream_queue_buffer(m_stream, old);
        m_wake.notify_all();
    }

    const int m_fps;
    const std::function<void()> m_lost;
    pw_core *m_core = nullptr;
    pw_stream *m_stream = nullptr;
    spa_hook m_listener{};
    std::mutex m_mutex;  // for everything below. Whoever wants the lock of PipeWire as well takes that one first
    std::condition_variable m_wake;
    bool m_woken = false;
    pw_buffer *m_newest = nullptr;
    pw_buffer *m_used = nullptr;       // is being encoded
    pw_buffer *m_returning = nullptr;  // is on its way back
    QSize m_size;
    QSize m_next;
};

// --- the portal -------------------------------------------------------------------------------------------

std::unique_ptr<ScreenSource> ScreenSource::make(const Services &services, Wish wish)
{
    const bool camera = wish == Wish::Camera;
    if (services.dryRun && !(camera && qEnvironmentVariableIsSet("SYMBOLON_TEST_WEBCAM")))
        return std::make_unique<PatternScreen>(services.note, !camera);
    if (camera)
        return std::make_unique<Webcam>();
    return std::make_unique<PortalScreen>(services, wish);
}

// The connection to D-Bus is one of its own: the portal wants to know the name of the program before anything else, and with
// the connection, everything ends that belongs to it.
PortalScreen::PortalScreen(const Services &services, Wish wish)
    : m_services(services), m_wish(wish), m_busName([] {
          static int count = 0;
          return QStringLiteral("symbolon-portal-%1").arg(++count);
      }()),
      m_bus(QDBusConnection::connectToBus(QDBusConnection::SessionBus, m_busName))
{
    m_patience.setSingleShot(true);
    m_patience.setInterval(kPatience);
    connect(&m_patience, &QTimer::timeout, this, [this] { giveUp(tr("Nobody has answered the question of this PC")); });
}

PortalScreen::~PortalScreen()
{
    m_feed.reset();
    if (!m_session.isEmpty())
        m_bus.call(QDBusMessage::createMethodCall(kPortal, m_session, QStringLiteral("org.freedesktop.portal.Session"), QStringLiteral("Close")), QDBus::NoBlock);
    m_bus = QDBusConnection(QString());
    QDBusConnection::disconnectFromBus(m_busName);
}

QDBusMessage PortalScreen::message(const QString &interface, const QString &method) const { return QDBusMessage::createMethodCall(kPortal, kObject, interface, method); }

void PortalScreen::giveUp(const QString &why)
{
    m_patience.stop();
    m_next = nullptr;
    emit failed(why);
}

void PortalScreen::begin(int fps)
{
    m_fps = fps;
    m_patience.start();
    QDBusMessage name = message(QStringLiteral("org.freedesktop.host.portal.Registry"), QStringLiteral("Register"));
    name << QGuiApplication::desktopFileName() << QVariantMap();
    // without it, the question only says "an application". Older portals do not know this
    auto *named = new QDBusPendingCallWatcher(m_bus.asyncCall(name), this);
    connect(named, &QDBusPendingCallWatcher::finished, this, [this, named] {
        named->deleteLater();
        QDBusMessage question = message(QStringLiteral("org.freedesktop.DBus.Properties"), QStringLiteral("Get"));
        question << kRemote << QStringLiteral("AvailableDeviceTypes");
        auto *devices = new QDBusPendingCallWatcher(m_bus.asyncCall(question), this);
        connect(devices, &QDBusPendingCallWatcher::finished, this, [this, devices] {
            devices->deleteLater();
            const QDBusPendingReply<QDBusVariant> reply = *devices;
            m_remote = !reply.isError() && (reply.value().variant().toUInt() & 2);
            createSession();
        });
    });
}

void PortalScreen::ask(const QString &interface, const QString &method, const QVariantList &arguments, QVariantMap options, Next next)
{
    const QString token = QStringLiteral("symbolon%1").arg(++m_token);
    options[QStringLiteral("handle_token")] = token;
    m_next = std::move(next);
    // listening has to begin before the question, the answer may be there at once
    const QString path = QStringLiteral("/org/freedesktop/portal/desktop/request/%1/%2").arg(m_bus.baseService().mid(1).replace(u'.', u'_'), token);
    m_bus.connect(kPortal, path, QStringLiteral("org.freedesktop.portal.Request"), QStringLiteral("Response"), this, SLOT(response(uint, QVariantMap)));
    QDBusMessage call = message(interface, method);
    call.setArguments(arguments + QVariantList{options});
    auto *watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(call), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher] {
        watcher->deleteLater();
        if (watcher->isError()) {
            qWarning("Screen: %s", qPrintable(watcher->error().message()));
            giveUp(tr("This desktop cannot share its screen"));
        }
    });
}

void PortalScreen::response(uint code, const QVariantMap &results)
{
    if (!m_next)
        return;
    if (code != 0)
        return giveUp(code == 1 ? QString() : tr("The desktop has not shared its screen"));
    std::exchange(m_next, nullptr)(results);
}

void PortalScreen::createSession()
{
    const QString &interface = m_remote ? kRemote : kCast;
    ask(interface, QStringLiteral("CreateSession"), {}, {{QStringLiteral("session_handle_token"), QStringLiteral("symbolon")}}, [this, interface](const QVariantMap &created) {
        const QVariant session = created.value(QStringLiteral("session_handle"));
        m_session = session.canConvert<QDBusObjectPath>() ? session.value<QDBusObjectPath>().path() : session.toString();
        m_bus.connect(kPortal, m_session, QStringLiteral("org.freedesktop.portal.Session"), QStringLiteral("Closed"), this, SLOT(sessionClosed()));

        // the answer is to count for ever, and each token is good for one time
        QVariantMap memory{{QStringLiteral("persist_mode"), 2U}};
        const QString kind = m_wish == Wish::Monitors ? QStringLiteral("screen") : QStringLiteral("second-screen");
        if (const QString token = m_services.secret(kind); !token.isEmpty())
            memory[QStringLiteral("restore_token")] = token;
        const auto path = QVariant::fromValue(QDBusObjectPath(m_session));
        QVariantMap sources{{QStringLiteral("types"), m_wish == Wish::Monitors ? 1U : 4U}, {QStringLiteral("multiple"), m_wish == Wish::Monitors}, {QStringLiteral("cursor_mode"), 2U}};
        if (!m_remote)
            sources.insert(memory);
        const auto start = [this, path, interface](const QVariantMap &) {
            ask(interface, QStringLiteral("Start"), {path, QString()}, {}, [this](const QVariantMap &results) { started(results); });
        };
        const auto select = [this, path, sources, start](const QVariantMap &) { ask(kCast, QStringLiteral("SelectSources"), {path}, sources, start); };
        if (!m_remote)
            return select({});
        memory[QStringLiteral("types")] = 3U;  // keyboard and pointer
        ask(kRemote, QStringLiteral("SelectDevices"), {path}, memory, select);
    });
}

void PortalScreen::started(const QVariantMap &results)
{
    m_patience.stop();
    m_services.keepSecret(m_wish == Wish::Monitors ? QStringLiteral("screen") : QStringLiteral("second-screen"), results.value(QStringLiteral("restore_token")).toString());
    if (m_remote)
        m_remote = results.value(QStringLiteral("devices")).toUInt() & 2;
    const auto streams = results.value(QStringLiteral("streams")).value<QDBusArgument>();
    if (streams.currentType() == QDBusArgument::ArrayType) {
        const auto pair = [](const QVariant &value) {
            int first = 0, second = 0;
            if (const auto argument = value.value<QDBusArgument>(); argument.currentType() == QDBusArgument::StructureType) {
                argument.beginStructure();
                argument >> first >> second;
                argument.endStructure();
            }
            return std::pair(first, second);
        };
        streams.beginArray();
        while (!streams.atEnd()) {
            Stream stream;
            QVariantMap about;
            streams.beginStructure();
            streams >> stream.node >> about;
            streams.endStructure();
            const auto [width, height] = pair(about.value(QStringLiteral("size")));
            const auto [x, y] = pair(about.value(QStringLiteral("position")));
            stream.size = QSize(width, height);
            stream.name = m_wish == Wish::SecondScreen ? tr("Second screen") : tr("Screen %1").arg(m_streams.size() + 1);
            for (const QScreen *screen : QGuiApplication::screens()) {
                if (m_wish == Wish::Monitors && screen->geometry() == QRect(x, y, width, height))
                    stream.name = screen->model().isEmpty() ? screen->name() : screen->model();
            }
            m_streams.append(stream);
        }
        streams.endArray();
    }
    if (m_streams.isEmpty())
        return giveUp(tr("The desktop has not shared its screen"));
    openStreams();
}

void PortalScreen::openStreams()
{
    QDBusMessage call = message(kCast, QStringLiteral("OpenPipeWireRemote"));
    call << QVariant::fromValue(QDBusObjectPath(m_session)) << QVariantMap();
    auto *watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(call), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, watcher] {
        watcher->deleteLater();
        const QDBusPendingReply<QDBusUnixFileDescriptor> reply = *watcher;
        const int fd = reply.isError() ? -1 : ::dup(reply.value().fileDescriptor());
        if (fd >= 0)
            m_feed = std::make_unique<PortalFeed>(fd, m_fps, [this] { QMetaObject::invokeMethod(this, &ScreenSource::over, Qt::QueuedConnection); });
        if (!m_feed || !m_feed->ok())
            return giveUp(tr("The picture of the screen did not arrive"));
        emit ready();
    });
}

void PortalScreen::sessionClosed()
{
    m_session.clear();
    if (m_patience.isActive())
        giveUp({});
    else
        emit over();
}

QList<ScreenSource::Monitor> PortalScreen::monitors() const
{
    QList<Monitor> list;
    for (const Stream &stream : m_streams)
        list.append({stream.name, stream.size});
    return list;
}

void PortalScreen::choose(int monitor)
{
    m_chosen = monitor;
    m_feed->show(m_streams[monitor].node);
}

bool PortalScreen::take(Frame &frame, std::chrono::milliseconds patience) { return m_feed->take(frame, patience); }
void PortalScreen::give() { m_feed->give(); }
void PortalScreen::wake() { m_feed->wake(); }

// --- the pointer ------------------------------------------------------------------------------------------

void PortalScreen::notify(const QString &method, const QVariantList &arguments)
{
    QDBusMessage call = message(kRemote, method);
    call.setArguments(QVariantList{QVariant::fromValue(QDBusObjectPath(m_session)), QVariantMap()} + arguments);
    m_bus.call(call, QDBus::NoBlock);
}

void PortalScreen::move(double x, double y)
{
    const Stream &stream = m_streams[m_chosen];
    notify(QStringLiteral("NotifyPointerMotionAbsolute"), {stream.node, std::min(x * stream.size.width(), stream.size.width() - 1.0), std::min(y * stream.size.height(), stream.size.height() - 1.0)});
}

void PortalScreen::button(int index, bool down)
{
    constexpr std::array buttons{BTN_LEFT, BTN_RIGHT, BTN_MIDDLE};
    notify(QStringLiteral("NotifyPointerButton"), {buttons[index], down ? 1U : 0U});
}

void PortalScreen::wheel(int vertical, int horizontal)
{
    constexpr double step = 15.0 / 120;  // what one notch of a wheel means to a desktop
    notify(QStringLiteral("NotifyPointerAxis"), {horizontal * step, -vertical * step});
}

}  // namespace symbolon
