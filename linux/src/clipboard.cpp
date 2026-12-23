#include "clipboard.h"

#include <QClipboard>
#include <QGuiApplication>
#include <QMimeData>
#include <QPointer>
#include <QSocketNotifier>
#include <QTimer>

#include <cerrno>
#include <cstring>
#include <thread>

#include <fcntl.h>
#include <poll.h>
#include <unistd.h>

#include "ext-data-control-v1-client-protocol.h"

namespace symbolon {

namespace {
const auto kSecretHint = QStringLiteral("x-kde-passwordManagerHint");
const QStringList kTextFormats = {QStringLiteral("text/plain;charset=utf-8"), QStringLiteral("text/plain"), QStringLiteral("UTF8_STRING"), QStringLiteral("STRING"), QStringLiteral("TEXT")};

// Reads until the other program closes its end; gives up if it falls silent.
QByteArray readPipe(int fd, qsizetype limit)
{
    QByteArray data;
    char buffer[65536];
    while (true) {
        pollfd wait{fd, POLLIN, 0};
        if (poll(&wait, 1, 1500) <= 0)
            return {};
        const ssize_t n = ::read(fd, buffer, sizeof buffer);
        if (n < 0 && errno == EINTR)
            continue;
        if (n <= 0)
            break;
        data.append(buffer, n);
        if (data.size() > limit)
            return {};
    }
    return data;
}
}  // namespace

// Older compositors know the same protocol under the name that wlroots gave it. The messages are identical, so the
// generated code serves both; only the name for the request differs.
static const wl_interface *wlrootsManager()
{
    static const wl_interface interface = [] {
        wl_interface copy = ext_data_control_manager_v1_interface;
        copy.name = "zwlr_data_control_manager_v1";
        return copy;
    }();
    return &interface;
}

class Clipboard::Wayland {
public:
    explicit Wayland(Clipboard *owner) : m_owner(owner)
    {
        m_display = wl_display_connect(nullptr);
        if (!m_display)
            return;
        m_registry = wl_display_get_registry(m_display);
        static const wl_registry_listener listener = {
            .global = [](void *data, wl_registry *registry, uint32_t name, const char *interface, uint32_t) {
                auto *self = static_cast<Wayland *>(data);
                if (!self->m_seat && std::strcmp(interface, wl_seat_interface.name) == 0)
                    self->m_seat = static_cast<wl_seat *>(wl_registry_bind(registry, name, &wl_seat_interface, 1));
                else if (!self->m_manager && std::strcmp(interface, ext_data_control_manager_v1_interface.name) == 0)
                    self->m_manager = static_cast<ext_data_control_manager_v1 *>(wl_registry_bind(registry, name, &ext_data_control_manager_v1_interface, 1));
                else if (!self->m_manager && std::strcmp(interface, wlrootsManager()->name) == 0)
                    self->m_manager = static_cast<ext_data_control_manager_v1 *>(wl_registry_bind(registry, name, wlrootsManager(), 1));
            },
            .global_remove = [](void *, wl_registry *, uint32_t) {},
        };
        wl_registry_add_listener(m_registry, &listener, this);
        wl_display_roundtrip(m_display);
        if (!m_manager || !m_seat)
            return;
        m_device = ext_data_control_manager_v1_get_data_device(m_manager, m_seat);
        static const ext_data_control_device_v1_listener deviceListener = {
            .data_offer = [](void *data, ext_data_control_device_v1 *, ext_data_control_offer_v1 *offer) {
                static const ext_data_control_offer_v1_listener offerListener = {
                    .offer = [](void *owner, ext_data_control_offer_v1 *, const char *type) {
                        static_cast<Wayland *>(owner)->m_arriving.append(QString::fromUtf8(type));
                    },
                };
                static_cast<Wayland *>(data)->m_arriving.clear();
                ext_data_control_offer_v1_add_listener(offer, &offerListener, data);
            },
            .selection = [](void *data, ext_data_control_device_v1 *, ext_data_control_offer_v1 *offer) { static_cast<Wayland *>(data)->selected(offer); },
            .finished = [](void *data, ext_data_control_device_v1 *) { static_cast<Wayland *>(data)->m_device = nullptr; },
            .primary_selection = [](void *, ext_data_control_device_v1 *, ext_data_control_offer_v1 *offer) {
                if (offer)
                    ext_data_control_offer_v1_destroy(offer);
            },
        };
        ext_data_control_device_v1_add_listener(m_device, &deviceListener, this);
        wl_display_roundtrip(m_display);
        m_ready = true;
        m_notifier = std::make_unique<QSocketNotifier>(wl_display_get_fd(m_display), QSocketNotifier::Read);
        QObject::connect(m_notifier.get(), &QSocketNotifier::activated, owner, [this] { dispatch(); });
    }

    ~Wayland()
    {
        m_notifier.reset();
        if (m_display)
            wl_display_disconnect(m_display);
    }

    bool ready() const { return m_ready; }
    bool offered() const { return m_manager; }
    QStringList formats() const { return m_source ? QStringList(m_content.keys()) : m_formats; }
    const Content *own() const { return m_source ? &m_content : nullptr; }

    void set(const Content &content)
    {
        if (!m_device)
            return;
        auto *source = ext_data_control_manager_v1_create_data_source(m_manager);
        static const ext_data_control_source_v1_listener listener = {
            .send = [](void *data, ext_data_control_source_v1 *, const char *type, int32_t fd) {
                const QByteArray bytes = static_cast<Wayland *>(data)->m_content.value(QString::fromUtf8(type));
                std::thread([bytes, fd] {
                    for (qsizetype at = 0; at < bytes.size();) {
                        pollfd wait{fd, POLLOUT, 0};
                        if (poll(&wait, 1, 3000) <= 0)
                            break;
                        const ssize_t n = ::write(fd, bytes.constData() + at, static_cast<size_t>(std::min<qsizetype>(bytes.size() - at, 4096)));
                        if (n < 0 && errno != EINTR)
                            break;
                        at += std::max<ssize_t>(n, 0);
                    }
                    ::close(fd);
                }).detach();
            },
            .cancelled = [](void *data, ext_data_control_source_v1 *gone) {
                auto *self = static_cast<Wayland *>(data);
                if (self->m_source == gone)
                    self->m_source = nullptr;
                ext_data_control_source_v1_destroy(gone);
            },
        };
        m_content = content;
        for (auto it = content.begin(); it != content.end(); ++it)
            ext_data_control_source_v1_offer(source, it.key().toUtf8().constData());
        ext_data_control_source_v1_add_listener(source, &listener, this);
        m_source = source;
        ++m_ownExpected;
        ext_data_control_device_v1_set_selection(m_device, source);
        wl_display_flush(m_display);
    }

    std::vector<std::pair<QString, int>> receive(const QStringList &formats)
    {
        std::vector<std::pair<QString, int>> pipes;
        if (!m_offer)
            return pipes;
        for (const QString &format : formats) {
            int ends[2];
            if (!m_formats.contains(format) || pipe2(ends, O_CLOEXEC) != 0)
                continue;
            ext_data_control_offer_v1_receive(m_offer, format.toUtf8().constData(), ends[1]);
            wl_display_flush(m_display);
            ::close(ends[1]);
            pipes.emplace_back(format, ends[0]);
        }
        return pipes;
    }

private:
    void dispatch()
    {
        if (wl_display_dispatch(m_display) < 0) {
            m_notifier->setEnabled(false);  // the compositor has gone, perhaps only to start again
            m_device = nullptr;
            QTimer::singleShot(2000, m_owner, [owner = m_owner] { owner->connectAgain(); });
            return;
        }
        wl_display_flush(m_display);
    }

    void selected(ext_data_control_offer_v1 *offer)
    {
        if (m_offer)
            ext_data_control_offer_v1_destroy(m_offer);
        m_offer = offer;
        m_formats = offer ? m_arriving : QStringList();
        if (m_ownExpected > 0) {
            --m_ownExpected;  // the compositor also reports what this program has put there
            return;
        }
        m_source = nullptr;   // destroyed when its cancelled event arrives
        if (m_ready)
            emit m_owner->changed();
    }

    Clipboard *const m_owner;
    wl_display *m_display = nullptr;
    wl_registry *m_registry = nullptr;
    wl_seat *m_seat = nullptr;
    ext_data_control_manager_v1 *m_manager = nullptr;
    ext_data_control_device_v1 *m_device = nullptr;
    ext_data_control_offer_v1 *m_offer = nullptr;
    ext_data_control_source_v1 *m_source = nullptr;
    std::unique_ptr<QSocketNotifier> m_notifier;
    QStringList m_arriving;
    QStringList m_formats;
    Content m_content;
    int m_ownExpected = 0;
    bool m_ready = false;
};

Clipboard::Clipboard(QObject *parent) : QObject(parent)
{
    if (QGuiApplication::platformName().startsWith(QLatin1String("wayland"))) {
        m_wayland = std::make_unique<Wayland>(this);
        if (!m_wayland->ready())
            m_wayland.reset();
    }
    if (!m_wayland) {
        connect(QGuiApplication::clipboard(), &QClipboard::dataChanged, this, [this] {
            if (!m_own)
                emit changed();
            m_own = false;
        });
    }
}

Clipboard::~Clipboard() = default;

void Clipboard::connectAgain(int attempt)
{
    m_wayland = std::make_unique<Wayland>(this);
    if (!m_wayland->ready() && attempt < 20)
        QTimer::singleShot(2000, this, [this, attempt] { connectAgain(attempt + 1); });
}

bool Clipboard::waylandOffersIt()
{
    wl_display *display = wl_display_connect(nullptr);
    if (!display)
        return false;
    bool found = false;
    static const wl_registry_listener listener = {
        .global = [](void *data, wl_registry *, uint32_t, const char *interface, uint32_t) {
            if (std::strcmp(interface, ext_data_control_manager_v1_interface.name) == 0 || std::strcmp(interface, wlrootsManager()->name) == 0)
                *static_cast<bool *>(data) = true;
        },
        .global_remove = [](void *, wl_registry *, uint32_t) {},
    };
    wl_registry *registry = wl_display_get_registry(display);
    wl_registry_add_listener(registry, &listener, &found);
    wl_display_roundtrip(display);
    wl_registry_destroy(registry);
    wl_display_disconnect(display);
    return found;
}

QStringList Clipboard::formats() const
{
    if (m_wayland)
        return m_wayland->formats();
    const QMimeData *data = QGuiApplication::clipboard()->mimeData();
    return data ? data->formats() : QStringList();
}

void Clipboard::set(const Content &content)
{
    if (m_wayland) {
        m_wayland->set(content);
        return;
    }
    auto *data = new QMimeData;
    for (auto it = content.begin(); it != content.end(); ++it) {
        if (it.key() == kTextFormats.first())
            data->setText(QString::fromUtf8(it.value()));
        else
            data->setData(it.key(), it.value());
    }
    m_own = true;
    QGuiApplication::clipboard()->setMimeData(data);
}

void Clipboard::setText(const QString &text, bool secret)
{
    const QByteArray utf8 = text.toUtf8();
    Content content;
    for (const QString &format : m_wayland ? kTextFormats : kTextFormats.first(1))
        content[format] = utf8;
    if (secret)
        content[kSecretHint] = "secret";  // stays out of the clipboard history
    set(content);
}

void Clipboard::read(const QStringList &formats, std::function<void(Content)> done, qsizetype limit)
{
    if (!m_wayland || m_wayland->own()) {
        Content content;
        const QMimeData *data = m_wayland ? nullptr : QGuiApplication::clipboard()->mimeData();
        for (const QString &format : formats) {
            const QByteArray bytes = m_wayland ? m_wayland->own()->value(format) : data ? data->data(format) : QByteArray();
            if (!bytes.isEmpty() && bytes.size() <= limit)
                content[format] = bytes;
        }
        done(content);
        return;
    }
    // The other program may take its time, so the waiting happens elsewhere.
    std::thread([pipes = m_wayland->receive(formats), done = std::move(done), limit, self = QPointer(this)] {
        Content content;
        for (const auto &[format, fd] : pipes) {
            const QByteArray bytes = readPipe(fd, limit);
            ::close(fd);
            if (!bytes.isEmpty())
                content[format] = bytes;
        }
        QMetaObject::invokeMethod(qApp, [content, done, self] {
            if (self)
                done(content);
        });
    }).detach();
}

QString Clipboard::textFormat(const QStringList &formats)
{
    for (const QString &format : kTextFormats) {
        if (formats.contains(format))
            return format;
    }
    return {};
}

bool Clipboard::holdsSecret() const { return formats().contains(kSecretHint); }

}  // namespace symbolon
