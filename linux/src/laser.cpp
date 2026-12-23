#include "laser.h"

#include <QGuiApplication>
#include <QPainter>
#include <QRadialGradient>
#include <QRasterWindow>
#include <QScreen>

#include <cstring>

#include <sys/mman.h>
#include <unistd.h>
#include <wayland-client.h>

#include "wlr-layer-shell-unstable-v1-client-protocol.h"

// Part of a request that is never used here; the generated code only needs the name.
extern "C" const wl_interface xdg_popup_interface = {"xdg_popup", 1, 0, nullptr, 0, nullptr};

namespace symbolon {

namespace {
constexpr int kSize = 56;

QImage spot(double scale)
{
    const int size = qRound(kSize * scale);
    QImage image(size, size, QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::transparent);
    image.setDevicePixelRatio(scale);
    QPainter painter(&image);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    const QPointF middle(kSize / 2.0, kSize / 2.0);
    QRadialGradient glow(middle, kSize / 2.0);
    glow.setColorAt(0, QColor(255, 40, 40, 190));
    glow.setColorAt(0.35, QColor(255, 30, 30, 110));
    glow.setColorAt(1, QColor(255, 20, 20, 0));
    painter.setBrush(glow);
    painter.drawEllipse(middle, kSize / 2.0, kSize / 2.0);
    painter.setBrush(QColor(255, 60, 60));
    painter.drawEllipse(middle, 7, 7);
    painter.setBrush(QColor(255, 235, 235));
    painter.drawEllipse(middle, 3.6, 3.6);
    return image;
}

// --- Wayland: a surface in the layer above the windows ----------------------------------------------------

class LayerOverlay : public Overlay {
public:
    ~LayerOverlay() override
    {
        hide();
        if (m_shell)
            zwlr_layer_shell_v1_destroy(m_shell);
        if (m_shm)
            wl_shm_destroy(m_shm);
        if (m_compositor)
            wl_compositor_destroy(m_compositor);
    }

    // Nothing if the desktop has no such layer (GNOME) or does not use Wayland.
    static std::unique_ptr<LayerOverlay> create()
    {
        const auto *wayland = qGuiApp->nativeInterface<QNativeInterface::QWaylandApplication>();
        if (!wayland || !wayland->display())
            return nullptr;
        auto overlay = std::make_unique<LayerOverlay>();
        overlay->m_display = wayland->display();
        // a queue of its own for the questions, so that nothing of Qt is handled in between
        wl_event_queue *queue = wl_display_create_queue(overlay->m_display);
        auto *wrapped = static_cast<wl_display *>(wl_proxy_create_wrapper(overlay->m_display));
        wl_proxy_set_queue(reinterpret_cast<wl_proxy *>(wrapped), queue);
        wl_registry *registry = wl_display_get_registry(wrapped);
        wl_proxy_wrapper_destroy(wrapped);
        static const wl_registry_listener listener = {
            .global =
                [](void *data, wl_registry *registry, uint32_t name, const char *interface, uint32_t version) {
                    auto *self = static_cast<LayerOverlay *>(data);
                    if (std::strcmp(interface, wl_compositor_interface.name) == 0)
                        self->m_compositor = static_cast<wl_compositor *>(wl_registry_bind(registry, name, &wl_compositor_interface, std::min(version, 4u)));
                    else if (std::strcmp(interface, wl_shm_interface.name) == 0)
                        self->m_shm = static_cast<wl_shm *>(wl_registry_bind(registry, name, &wl_shm_interface, 1));
                    else if (std::strcmp(interface, zwlr_layer_shell_v1_interface.name) == 0)
                        self->m_shell = static_cast<zwlr_layer_shell_v1 *>(wl_registry_bind(registry, name, &zwlr_layer_shell_v1_interface, 1));
                },
            .global_remove = [](void *, wl_registry *, uint32_t) {},
        };
        wl_registry_add_listener(registry, &listener, overlay.get());
        wl_display_roundtrip_queue(overlay->m_display, queue);
        for (void *proxy : {static_cast<void *>(overlay->m_compositor), static_cast<void *>(overlay->m_shm), static_cast<void *>(overlay->m_shell)}) {
            if (proxy)
                wl_proxy_set_queue(static_cast<wl_proxy *>(proxy), nullptr);
        }
        wl_registry_destroy(registry);
        wl_event_queue_destroy(queue);
        if (!overlay->m_compositor || !overlay->m_shm || !overlay->m_shell)
            return nullptr;
        return overlay;
    }

    void show(QScreen *screen, const QPoint &corner) override
    {
        if (screen != m_screen)
            hide();
        m_corner = corner;
        if (!m_surface && !open(screen))
            return;
        zwlr_layer_surface_v1_set_margin(m_layer, corner.y(), 0, 0, corner.x());
        wl_surface_commit(m_surface);
        wl_display_flush(m_display);
    }

    void hide() override
    {
        if (m_layer)
            zwlr_layer_surface_v1_destroy(m_layer);
        if (m_surface)
            wl_surface_destroy(m_surface);
        if (m_buffer)
            wl_buffer_destroy(m_buffer);
        m_layer = nullptr;
        m_surface = nullptr;
        m_buffer = nullptr;
        m_screen = nullptr;
        if (m_display)
            wl_display_flush(m_display);
    }

private:
    bool open(QScreen *screen)
    {
        const auto *output = screen->nativeInterface<QNativeInterface::QWaylandScreen>();
        // whole numbers only, the desktop makes it smaller where that is needed
        m_scale = qCeil(screen->devicePixelRatio());
        if (!output || !(m_buffer = picture(spot(m_scale))))
            return false;
        m_screen = screen;
        m_surface = wl_compositor_create_surface(m_compositor);
        // no place that takes clicks
        wl_region *nothing = wl_compositor_create_region(m_compositor);
        wl_surface_set_input_region(m_surface, nothing);
        wl_region_destroy(nothing);
        m_layer = zwlr_layer_shell_v1_get_layer_surface(m_shell, m_surface, output->output(), ZWLR_LAYER_SHELL_V1_LAYER_OVERLAY, "symbolon-laser");
        zwlr_layer_surface_v1_set_size(m_layer, kSize, kSize);
        zwlr_layer_surface_v1_set_anchor(m_layer, ZWLR_LAYER_SURFACE_V1_ANCHOR_TOP | ZWLR_LAYER_SURFACE_V1_ANCHOR_LEFT);
        zwlr_layer_surface_v1_set_exclusive_zone(m_layer, -1);
        static const zwlr_layer_surface_v1_listener listener = {
            .configure =
                [](void *data, zwlr_layer_surface_v1 *layer, uint32_t serial, uint32_t, uint32_t) {
                    auto *self = static_cast<LayerOverlay *>(data);
                    zwlr_layer_surface_v1_ack_configure(layer, serial);
                    wl_surface_set_buffer_scale(self->m_surface, self->m_scale);
                    wl_surface_attach(self->m_surface, self->m_buffer, 0, 0);
                    wl_surface_damage(self->m_surface, 0, 0, kSize, kSize);
                    wl_surface_commit(self->m_surface);
                },
            .closed = [](void *data, zwlr_layer_surface_v1 *) { static_cast<LayerOverlay *>(data)->hide(); },
        };
        zwlr_layer_surface_v1_add_listener(m_layer, &listener, this);
        return true;
    }

    wl_buffer *picture(const QImage &image)
    {
        const int fd = memfd_create("symbolon-laser", MFD_CLOEXEC);
        const auto size = static_cast<size_t>(image.sizeInBytes());
        if (fd < 0)
            return nullptr;
        wl_buffer *buffer = nullptr;
        if (write(fd, image.constBits(), size) == static_cast<ssize_t>(size)) {
            wl_shm_pool *pool = wl_shm_create_pool(m_shm, fd, static_cast<int32_t>(size));
            buffer = wl_shm_pool_create_buffer(pool, 0, image.width(), image.height(), static_cast<int32_t>(image.bytesPerLine()), WL_SHM_FORMAT_ARGB8888);
            wl_shm_pool_destroy(pool);
        }
        close(fd);
        return buffer;
    }

    wl_display *m_display = nullptr;
    wl_compositor *m_compositor = nullptr;
    wl_shm *m_shm = nullptr;
    zwlr_layer_shell_v1 *m_shell = nullptr;
    QScreen *m_screen = nullptr;
    wl_surface *m_surface = nullptr;
    zwlr_layer_surface_v1 *m_layer = nullptr;
    wl_buffer *m_buffer = nullptr;
    int m_scale = 1;
    QPoint m_corner;
};

// --- X11: a window that the window manager leaves alone ---------------------------------------------------

class WindowOverlay : public Overlay {
public:
    WindowOverlay()
    {
        QSurfaceFormat format;
        format.setAlphaBufferSize(8);
        m_window.setFormat(format);
        m_window.setFlags(Qt::ToolTip | Qt::FramelessWindowHint | Qt::WindowStaysOnTopHint | Qt::BypassWindowManagerHint | Qt::WindowTransparentForInput | Qt::WindowDoesNotAcceptFocus);
        m_window.resize(kSize, kSize);
    }
    void show(QScreen *screen, const QPoint &corner) override
    {
        m_window.setPosition(screen->geometry().topLeft() + corner);
        m_window.show();
    }
    void hide() override { m_window.hide(); }

private:
    class Window : public QRasterWindow {
        void paintEvent(QPaintEvent *) override
        {
            QPainter painter(this);
            painter.setCompositionMode(QPainter::CompositionMode_Source);
            painter.drawImage(QPoint(0, 0), spot(devicePixelRatio()));
        }
    };
    Window m_window;
};
}  // namespace

Laser::Laser(const Services &services, Phones *phones, std::function<void(double, double)> movePointer, std::function<void(bool)> turnSlide, QObject *parent)
    : QObject(parent), m_services(services), m_movePointer(std::move(movePointer)), m_turnSlide(std::move(turnSlide))
{
    m_silence.setSingleShot(true);
    m_silence.setInterval(4000);
    connect(&m_silence, &QTimer::timeout, this, &Laser::off);
    connect(phones, &Phones::disconnected, this, [this](Phone *phone) {
        if (phone == m_phone)
            off();
    });
    connect(phones, &Phones::received, this, [this](Phone *phone, const Message &message) {
        if (message.type() == QLatin1String("slide"))
            return m_turnSlide(message.body[QStringLiteral("next")].toBool());
        if (message.type() != QLatin1String("laser"))
            return;
        if (!message.body[QStringLiteral("on")].toBool())
            return off();
        if (!m_on)
            on();
        m_phone = phone;
        m_silence.start();
        const double dx = message.body[QStringLiteral("dx")].toDouble();
        const double dy = message.body[QStringLiteral("dy")].toDouble();
        // the phone counts in steps of a screen that is 1920 wide
        const QScreen *screen = QGuiApplication::screenAt(m_position.toPoint());
        const double scale = (screen ? screen : QGuiApplication::primaryScreen())->size().width() / 1920.0;
        if (!m_overlay && !m_services.dryRun) {
            m_movePointer(dx * scale, dy * scale);
            return;
        }
        const QPointF next = m_position + QPointF(dx, dy) * scale;
        if (QGuiApplication::screenAt(next.toPoint())) {
            m_position = next;
        } else if (screen) {
            const QRectF area = screen->geometry();
            m_position = {std::clamp(next.x(), area.left(), area.right() - 1), std::clamp(next.y(), area.top(), area.bottom() - 1)};
        }
        place();
    });
}

Laser::~Laser() = default;

void Laser::on()
{
    m_on = true;
    m_position = QGuiApplication::primaryScreen()->geometry().center();
    if (m_services.dryRun)
        return m_services.note(QStringLiteral("laser on"));
    if (!m_overlay)
        m_overlay = LayerOverlay::create();
    if (!m_overlay && QGuiApplication::platformName() == QLatin1String("xcb"))
        m_overlay = std::make_unique<WindowOverlay>();
}

void Laser::off()
{
    m_silence.stop();
    if (!std::exchange(m_on, false))
        return;
    if (m_services.dryRun)
        m_services.note(QStringLiteral("laser off"));
    m_overlay.reset();
}

void Laser::place()
{
    if (m_services.dryRun)
        return m_services.note(QStringLiteral("laser %1 %2").arg(qRound(m_position.x())).arg(qRound(m_position.y())));
    QScreen *screen = QGuiApplication::screenAt(m_position.toPoint());
    if (screen)
        m_overlay->show(screen, (m_position - screen->geometry().topLeft()).toPoint() - QPoint(kSize / 2, kSize / 2));
}

}  // namespace symbolon
