#include "loopbackcamera.h"

#include "pipewirecamera.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QProcess>
#include <QStandardPaths>

#include <cerrno>
#include <cstring>
#include <fcntl.h>
#include <linux/videodev2.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <unistd.h>

namespace symbolon {

namespace {
// As in camera/symbolon-camera.c
const QString kLabel = QStringLiteral("Phone (Symbolon)");
const QString kHelper = QStringLiteral("/usr/lib/symbolon/symbolon-camera");

// Of v4l2loopback: how many programs are looking. Not in its public header
constexpr uint32_t kUsage = V4L2_EVENT_PRIVATE_START + 0x08E00000 + 1;

int control(int file, unsigned long what, void *data)
{
    int result = 0;
    do
        result = ioctl(file, what, data);
    while (result < 0 && errno == EINTR);
    return result;
}
}  // namespace

QString LoopbackCamera::device()
{
    const QDir all(QStringLiteral("/sys/class/video4linux"));
    for (const QString &name : all.entryList({QStringLiteral("video*")}, QDir::Dirs)) {
        QFile label(all.filePath(name) + QStringLiteral("/name"));
        if (label.open(QIODevice::ReadOnly) && QString::fromUtf8(label.readAll()).trimmed() == kLabel)
            return QStringLiteral("/dev/") + name;
    }
    return {};
}

LoopbackCamera::LoopbackCamera(const QString &path, QSize size, int fps, std::function<void()> changed) : m_size(size), m_changed(std::move(changed))
{
    const int file = ::open(path.toLocal8Bit().constData(), O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (file < 0)
        return;
    v4l2_capability can{};
    // the name alone could belong to a real camera, and nothing may be written to one
    if (control(file, VIDIOC_QUERYCAP, &can) < 0 || std::strcmp(reinterpret_cast<const char *>(can.driver), "v4l2 loopback") != 0) {
        ::close(file);
        return;
    }
    v4l2_format format{};
    format.type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
    format.fmt.pix.width = static_cast<uint32_t>(size.width());
    format.fmt.pix.height = static_cast<uint32_t>(size.height());
    format.fmt.pix.pixelformat = V4L2_PIX_FMT_YUYV;
    format.fmt.pix.field = V4L2_FIELD_NONE;
    format.fmt.pix.bytesperline = static_cast<uint32_t>(VideoScaler::stride(VideoScaler::Layout::YUY2, size.width()));
    format.fmt.pix.sizeimage = static_cast<uint32_t>(VideoScaler::bytes(VideoScaler::Layout::YUY2, size));
    format.fmt.pix.colorspace = V4L2_COLORSPACE_SMPTE170M;
    bool good = control(file, VIDIOC_S_FMT, &format) >= 0;
    if (!good) {
        // while a program is looking, the size stays as it was, and the pictures have to fit into that
        format = {};
        format.type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
        good = control(file, VIDIOC_G_FMT, &format) >= 0;
    }
    const v4l2_pix_format &now = format.fmt.pix;
    if (!good || now.pixelformat != V4L2_PIX_FMT_YUYV || now.width < 2 || now.height < 2 || now.bytesperline != now.width * 2) {
        ::close(file);
        return;
    }
    m_size = QSize(static_cast<int>(now.width), static_cast<int>(now.height));
    v4l2_streamparm speed{};
    speed.type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
    speed.parm.output.timeperframe = {1, static_cast<uint32_t>(fps)};
    control(file, VIDIOC_S_PARM, &speed);

    // black, until there is something else. Only from the first picture on does the device count as a camera
    m_picture.resize(static_cast<size_t>(VideoScaler::bytes(VideoScaler::Layout::YUY2, m_size)));
    for (size_t i = 0; i < m_picture.size(); ++i)
        m_picture[i] = i % 2 ? 128 : 16;
    m_file = file;
    write();

    v4l2_event_subscription wish{};
    wish.type = kUsage;
    wish.flags = V4L2_EVENT_SUB_FL_SEND_INITIAL;
    // an older module does not tell it
    if (control(file, VIDIOC_SUBSCRIBE_EVENT, &wish) < 0) {
        m_used = true;
        return;
    }
    m_end = eventfd(0, EFD_CLOEXEC);
    m_thread = std::thread([this] { watch(); });
}

LoopbackCamera::~LoopbackCamera()
{
    if (m_thread.joinable()) {
        const uint64_t one = 1;
        [[maybe_unused]] const auto written = ::write(m_end, &one, sizeof one);
        m_thread.join();
        ::close(m_end);
    }
    if (m_file >= 0)
        ::close(m_file);
}

void LoopbackCamera::watch()
{
    pollfd both[] = {{m_file, POLLPRI, 0}, {m_end, POLLIN, 0}};
    while (true) {
        if (poll(both, 2, -1) < 0 && errno != EINTR)
            return;
        if (both[1].revents)
            return;
        if (both[0].revents & POLLPRI) {
            v4l2_event event{};
            while (control(m_file, VIDIOC_DQEVENT, &event) >= 0) {
                if (event.type != kUsage)
                    continue;
                uint32_t count = 0;
                std::memcpy(&count, &event.u, sizeof count);
                if (m_used.exchange(count > 0) != (count > 0))
                    m_changed();
                if (event.pending == 0)
                    break;
            }
        } else if (both[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            // the device has been taken away, or there is nothing more to hear
            pollfd end = both[1];
            poll(&end, 1, 1000);
            if (end.revents)
                return;
        }
    }
}

void LoopbackCamera::write()
{
    [[maybe_unused]] const auto written = ::write(m_file, m_picture.data(), m_picture.size());
}

void LoopbackCamera::show(const AVFrame *frame)
{
    if (m_file < 0 || !m_used)
        return;
    const std::scoped_lock lock(m_mutex);
    if (m_scaler.scale(frame, m_picture.data(), VideoScaler::Layout::YUY2, m_size, true))
        write();
}

// --- all that there are on this system -----------------------------------------------------------------------

std::vector<std::unique_ptr<VirtualCamera>> VirtualCamera::make(const QString &name, QSize size, int fps, const std::function<void()> &changed)
{
    std::vector<std::unique_ptr<VirtualCamera>> all;
    all.push_back(std::make_unique<PipeWireCamera>(name, size, fps, changed));
    if (const QString path = LoopbackCamera::device(); !path.isEmpty())
        all.push_back(std::make_unique<LoopbackCamera>(path, size, fps, changed));
    std::erase_if(all, [](const auto &camera) { return !camera->ok(); });
    return all;
}

QString VirtualCamera::everywhere()
{
    if (!LoopbackCamera::device().isEmpty())
        return QStringLiteral("ready");
    if (!QFile::exists(kHelper) || QStandardPaths::findExecutable(QStringLiteral("pkexec")).isEmpty())
        return {};
    if (QFile::exists(QStringLiteral("/sys/module/v4l2loopback")))
        return QStringLiteral("setup");
    // it lies in one of several folders, depending on who has built it
    QProcess look;
    QString program = QStandardPaths::findExecutable(QStringLiteral("modinfo"));
    if (program.isEmpty())
        program = QStandardPaths::findExecutable(QStringLiteral("modinfo"), {QStringLiteral("/usr/sbin"), QStringLiteral("/sbin")});
    look.start(program, {QStringLiteral("-n"), QStringLiteral("v4l2loopback")});
    return look.waitForFinished(3000) && look.exitStatus() == QProcess::NormalExit && look.exitCode() == 0 ? QStringLiteral("setup") : QStringLiteral("module");
}

void VirtualCamera::setUp(bool on, const std::function<void(const QString &)> &done)
{
    auto *process = new QProcess(qApp);
    QObject::connect(process, &QProcess::finished, process, [process, done](int code, QProcess::ExitStatus status) {
        // 126: the window for the password was closed
        const QString said = QString::fromUtf8(process->readAllStandardError()).trimmed();
        done(status == QProcess::NormalExit && (code == 0 || code == 126) ? QString() : said.isEmpty() ? QCoreApplication::translate("VirtualCamera", "The system did not allow it") : said.section(u'\n', -1));
        process->deleteLater();
    });
    QObject::connect(process, &QProcess::errorOccurred, process, [process, done](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart)
            return;
        done(process->errorString());
        process->deleteLater();
    });
    process->start(QStringLiteral("pkexec"), {kHelper, on ? QStringLiteral("on") : QStringLiteral("off")});
}

}  // namespace symbolon
