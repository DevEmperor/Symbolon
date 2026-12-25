#include "phonecamera.h"

#include "notifier.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QFile>
#include <QPainter>
#include <QSvgRenderer>
#include <QThreadPool>

extern "C" {
#include <libavutil/frame.h>
}

namespace symbolon {

QSize PhoneCamera::sizeOf(const QString &quality)
{
    return quality == QLatin1String("uhd") ? QSize(3840, 2160) : quality == QLatin1String("hd") ? QSize(1280, 720) : QSize(1920, 1080);
}

PhoneCamera::PhoneCamera(Phone *phone) : PhoneCast(phone, Kind::Camera)
{
    m_rest.setSingleShot(true);
    m_rest.setInterval(4000);
    // a program may only have looked whether it works
    connect(&m_rest, &QTimer::timeout, this, [this] {
        if (!m_used && m_onDemand)
            stop();
    });
    m_idle.setInterval(200);
    connect(&m_idle, &QTimer::timeout, this, &PhoneCamera::placard);
    connect(this, &PhoneCast::changed, this, &PhoneCamera::arrange);
    connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key != QLatin1String("cameraOffer") && key != QLatin1String("cameraQuality") && key != QLatin1String("cameraSmooth"))
            return;
        arrange();
        demand();
    });
}

PhoneCamera::~PhoneCamera()
{
    const std::scoped_lock lock(m_stand->mutex);
    m_stand->cameras.clear();
}

QVariantMap PhoneCamera::usual() const
{
    const Settings &settings = *m_services.settings;
    const QSize size = sizeOf(settings.text("cameraQuality"));
    const bool fast = settings.on("cameraSmooth");
    const int rate = size.width() > 2000 ? 24'000'000 : size.width() > 1300 ? 9'000'000 : 5'000'000;
    return {{QStringLiteral("size"), size.width()}, {QStringLiteral("fps"), fast ? 60 : 30}, {QStringLiteral("rate"), fast ? rate * 3 / 2 : rate},
            {QStringLiteral("front"), settings.on("cameraFront")}, {QStringLiteral("fill"), settings.on("cameraFill")}, {QStringLiteral("turn"), settings.value(QStringLiteral("cameraTurn")).toInt()}};
}

void PhoneCamera::adjust(const QString &what, const QVariant &value)
{
    static const QHash<QString, QString> kept = {{QStringLiteral("front"), QStringLiteral("cameraFront")}, {QStringLiteral("fill"), QStringLiteral("cameraFill")}, {QStringLiteral("turn"), QStringLiteral("cameraTurn")},
                                                 {QStringLiteral("quality"), QStringLiteral("cameraQuality")}, {QStringLiteral("smooth"), QStringLiteral("cameraSmooth")}};
    if (const QString key = kept.value(what); !key.isEmpty())
        m_services.settings->set(key, value);
    if (what == QLatin1String("quality") || what == QLatin1String("smooth"))
        change(usual());
    else
        change({{what, value}});
}

std::function<void(const AVFrame *)> PhoneCamera::consumer()
{
    return [stand = m_stand](const AVFrame *frame) {
        const std::scoped_lock lock(stand->mutex);
        stand->last = QDateTime::currentMSecsSinceEpoch();
        for (const auto &camera : stand->cameras)
            camera->show(frame);
    };
}

// Puts the cameras up or takes them down, whatever is right now.
void PhoneCamera::arrange()
{
    // while a program is looking, it stays, even if there is nothing to see for a moment. Many programs do not get over it otherwise
    static const bool allowed = !m_services.dryRun || qEnvironmentVariableIsSet("SYMBOLON_TEST_CAMERA");
    const bool wanted = allowed && (m_used || state() == QLatin1String("running") || (m_services.settings->on("cameraOffer") && m_phone->connected()));
    const QSize size = sizeOf(m_services.settings->text("cameraQuality"));
    const int fps = m_services.settings->on("cameraSmooth") ? 60 : 30;
    if (wanted == m_offered && (!wanted || (size == m_size && fps == m_speed) || m_used))
        return;
    m_size = size;
    m_speed = fps;
    m_offered = wanted;
    std::vector<std::unique_ptr<VirtualCamera>> cameras;
    {
        // the old ones first: two of the same name would only confuse
        const std::scoped_lock lock(m_stand->mutex);
        cameras.swap(m_stand->cameras);
    }
    cameras.clear();
    if (wanted) {
        cameras = VirtualCamera::make(m_phone->name(), size, fps, [this] { QMetaObject::invokeMethod(this, &PhoneCamera::use); });
        const std::scoped_lock lock(m_stand->mutex);
        m_stand->cameras.swap(cameras);
    }
    use();
    emit offerChanged();
}

void PhoneCamera::use()
{
    bool used = false;
    {
        const std::scoped_lock lock(m_stand->mutex);
        for (const auto &camera : m_stand->cameras)
            used |= camera->used();
    }
    if (used == m_used)
        return;
    m_used = used;
    if (used) {
        m_rest.stop();
        m_idle.start();
        demand();
        placard();
    } else {
        m_idle.stop();
        m_answered = false;
        if (m_onDemand)
            m_rest.start();
        else
            arrange();
    }
    emit offerChanged();
}

// A program is waiting for pictures. The phone still asks before it sends any.
void PhoneCamera::demand()
{
    if (!m_used || m_answered || state() != QLatin1String("off") || !m_phone->connected() || !m_services.settings->on("cameraOffer"))
        return;
    m_onDemand = true;
    start();
}

// What a program sees for as long as the phone sends nothing.
void PhoneCamera::placard()
{
    if (!m_used || QDateTime::currentMSecsSinceEpoch() - m_stand->last < 700)
        return;
    const QString text = state() == QLatin1String("asking") ? tr("Allow the camera on %1").arg(m_phone->name()) : state() == QLatin1String("running") ? tr("The camera is starting") : tr("The camera of %1 is off").arg(m_phone->name());
    if (m_placard.isNull() || text != m_placardText) {
        m_placardText = text;
        m_placard = QImage(1280, 720, QImage::Format_RGB32);
        m_placard.fill(QColor(24, 22, 22));
        QPainter painter(&m_placard);
        painter.setRenderHint(QPainter::Antialiasing);
        QFile file(QStringLiteral(":/icons/webcam.svg"));
        if (file.open(QIODevice::ReadOnly)) {
            QSvgRenderer sign(file.readAll().replace("currentColor", "#a8a19c"));
            sign.render(&painter, QRectF(580, 230, 120, 120));
        }
        QFont font(QStringLiteral("Commissioner"));
        font.setPixelSize(38);
        painter.setFont(font);
        painter.setPen(QColor(236, 231, 228));
        painter.drawText(QRectF(80, 390, 1120, 120), Qt::AlignHCenter | Qt::AlignTop | Qt::TextWordWrap, text);
    }
    AVFrame *frame = av_frame_alloc();
    frame->format = AV_PIX_FMT_BGR0;
    frame->width = m_placard.width();
    frame->height = m_placard.height();
    frame->data[0] = m_placard.bits();
    frame->linesize[0] = static_cast<int>(m_placard.bytesPerLine());
    {
        const std::scoped_lock lock(m_stand->mutex);
        for (const auto &camera : m_stand->cameras)
            camera->show(frame);
    }
    av_frame_free(&frame);
}

void PhoneCamera::ended(const QString &reason)
{
    // whoever has said no is not asked again and again. A connection that breaks off is no answer
    if (m_used && reason != QLatin1String("lost"))
        m_answered = true;
    m_onDemand = false;
    PhoneCast::ended(reason);
}

void PhoneCamera::connected()
{
    PhoneCast::connected();
    arrange();
    demand();
}

void PhoneCamera::disconnected()
{
    PhoneCast::disconnected();
    arrange();
}

// The camera was switched on at the phone.
bool PhoneCamera::received(const Message &message)
{
    if (message.type() != QLatin1String("cast-offer") || message.text("kind") != QLatin1String("camera"))
        return false;
    // one that is still running there without us would only be in the way
    if (state() == QLatin1String("asking"))
        stop();
    start();
    return true;
}

void PhoneCamera::look()
{
    // it asks another program, and the window must not wait for that
    QThreadPool::globalInstance()->start([this, alive = QPointer(this)] {
        const QString now = VirtualCamera::everywhere();
        QMetaObject::invokeMethod(qApp, [this, alive, now] {
            if (!alive || now == m_everywhere)
                return;
            m_everywhere = now;
            emit everywhereChanged();
        });
    });
}

void PhoneCamera::setUp(bool on)
{
    if (m_settingUp || m_services.dryRun)
        return;
    m_settingUp = true;
    m_setupProblem.clear();
    emit everywhereChanged();
    // a device that is open cannot be removed
    if (!on) {
        const std::scoped_lock lock(m_stand->mutex);
        m_stand->cameras.clear();
    }
    VirtualCamera::setUp(on, [this, alive = QPointer(this)](const QString &problem) {
        if (!alive)
            return;
        m_settingUp = false;
        m_setupProblem = problem;
        m_offered = false;
        arrange();
        look();
        emit everywhereChanged();
    });
}

}  // namespace symbolon
