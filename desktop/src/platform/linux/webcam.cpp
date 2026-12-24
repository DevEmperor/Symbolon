#include "webcam.h"

#include <QDir>
#include <QFileInfo>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/imgutils.h>
#include <libswscale/swscale.h>
}

#include <fcntl.h>
#include <linux/videodev2.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <cstring>

namespace symbolon {

namespace {
constexpr int kBuffers = 4;
constexpr double kSmooth = 24;  // pictures per second

struct Kind {
    uint32_t format;
    AVPixelFormat pixels;  // none: a JPEG each
};
constexpr Kind kKinds[] = {
    {V4L2_PIX_FMT_YUYV, AV_PIX_FMT_YUYV422}, {V4L2_PIX_FMT_UYVY, AV_PIX_FMT_UYVY422}, {V4L2_PIX_FMT_NV12, AV_PIX_FMT_NV12},
    {V4L2_PIX_FMT_YUV420, AV_PIX_FMT_YUV420P}, {V4L2_PIX_FMT_MJPEG, AV_PIX_FMT_NONE}, {V4L2_PIX_FMT_JPEG, AV_PIX_FMT_NONE},
};

const Kind *kindOf(uint32_t format)
{
    const auto found = std::ranges::find(kKinds, format, &Kind::format);
    return found == std::end(kKinds) ? nullptr : found;
}

int ask(int file, unsigned long request, void *what)
{
    int result;
    do
        result = ioctl(file, request, what);
    while (result < 0 && errno == EINTR);
    return result;
}

struct Choice {
    uint32_t format = 0;
    int width = 0, height = 0;
    double worth = 0;
};

// How many pictures it can give in a second. Nothing is known: it will be enough
double speed(int file, uint32_t format, int width, int height)
{
    double most = 0;
    v4l2_frmivalenum interval{};
    interval.pixel_format = format;
    interval.width = width;
    interval.height = height;
    for (; ask(file, VIDIOC_ENUM_FRAMEINTERVALS, &interval) == 0 && interval.index < 100; ++interval.index) {
        const v4l2_fract &time = interval.type == V4L2_FRMIVAL_TYPE_DISCRETE ? interval.discrete : interval.stepwise.min;
        if (time.numerator > 0)
            most = std::max(most, static_cast<double>(time.denominator) / time.numerator);
        if (interval.type != V4L2_FRMIVAL_TYPE_DISCRETE)
            break;
    }
    return most > 0 ? most : 30;
}

// The largest picture up to Full HD that still moves smoothly
Choice best(int file)
{
    Choice choice;
    for (const Kind &kind : kKinds) {
        const auto weigh = [&](int width, int height) {
            if (width < 160 || height < 120 || width > 1920 || height > 1080)
                return;
            const double part = std::min(1.0, speed(file, kind.format, width, height) / kSmooth);
            const double worth = width * height * part * part;
            if (worth > choice.worth)
                choice = {kind.format, width, height, worth};
        };
        v4l2_frmsizeenum size{};
        size.pixel_format = kind.format;
        for (; ask(file, VIDIOC_ENUM_FRAMESIZES, &size) == 0 && size.index < 200; ++size.index) {
            if (size.type == V4L2_FRMSIZE_TYPE_DISCRETE) {
                weigh(size.discrete.width, size.discrete.height);
                continue;
            }
            weigh(std::clamp<int>(1280, size.stepwise.min_width, size.stepwise.max_width), std::clamp<int>(720, size.stepwise.min_height, size.stepwise.max_height));
            break;
        }
    }
    if (choice.worth > 0)
        return choice;
    // it does not say what sizes it has
    v4l2_fmtdesc description{};
    description.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    for (; ask(file, VIDIOC_ENUM_FMT, &description) == 0 && description.index < 100; ++description.index) {
        if (kindOf(description.pixelformat))
            return {description.pixelformat, 1280, 720, 1};
    }
    return {};
}

QString shortName(const v4l2_capability &about)
{
    // "Integrated Camera: Integrated C"
    const QString name = QString::fromUtf8(reinterpret_cast<const char *>(about.card), static_cast<qsizetype>(strnlen(reinterpret_cast<const char *>(about.card), sizeof about.card)));
    const QString first = name.section(QLatin1Char(':'), 0, 0).trimmed();
    return first.isEmpty() ? name.trimmed() : first;
}
}  // namespace

QList<Webcam::Device> Webcam::all()
{
    QList<Device> list;
    QStringList files = QDir(QStringLiteral("/dev")).entryList({QStringLiteral("video*")}, QDir::System);
    std::ranges::sort(files, {}, [](const QString &name) { return name.mid(5).toInt(); });
    const bool virtualToo = qEnvironmentVariableIsSet("SYMBOLON_TEST_WEBCAM");
    for (const QString &name : files) {
        const QString path = QStringLiteral("/dev/") + name;
        // a virtual one belongs to another program and is not even opened
        if (!virtualToo && QFileInfo(QStringLiteral("/sys/class/video4linux/") + name).canonicalFilePath().contains(QLatin1String("/devices/virtual/")))
            continue;
        const int file = ::open(path.toUtf8().constData(), O_RDWR | O_NONBLOCK | O_CLOEXEC);
        if (file < 0)
            continue;
        v4l2_capability about{};
        if (ask(file, VIDIOC_QUERYCAP, &about) == 0) {
            const uint32_t can = about.capabilities & V4L2_CAP_DEVICE_CAPS ? about.device_caps : about.capabilities;
            if ((can & V4L2_CAP_VIDEO_CAPTURE) && (can & V4L2_CAP_STREAMING) && best(file).worth > 0)
                list.append({path, shortName(about)});
        }
        ::close(file);
    }
    for (int i = 0; i < list.size(); ++i) {
        int same = 1;
        for (int j = 0; j < i; ++j)
            same += list[j].name == list[i].name || list[j].name.startsWith(list[i].name + QLatin1String(" ("));
        if (same > 1)
            list[i].name += QStringLiteral(" (%1)").arg(same);
    }
    return list;
}

bool ScreenSource::hasCamera(bool dryRun)
{
    return (dryRun && !qEnvironmentVariableIsSet("SYMBOLON_TEST_WEBCAM")) || !Webcam::all().isEmpty();
}

Webcam::Webcam() : m_wake(eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK))
{
    av_log_set_level(AV_LOG_FATAL);
}

Webcam::~Webcam()
{
    close();
    sws_freeContext(m_scale);
    av_frame_free(&m_frame);
    av_packet_free(&m_packet);
    avcodec_free_context(&m_codec);
    ::close(m_wake);
}

void Webcam::begin(int)
{
    const QList<Device> found = all();
    {
        const std::scoped_lock lock(m_mutex);
        m_devices = found;
        m_sizes = QList<QSize>(found.size(), QSize(1280, 720));
    }
    // whoever has asked expects the answer later
    QMetaObject::invokeMethod(this, [this, none = found.isEmpty()] {
        if (none)
            emit failed(tr("This PC has no camera"));
        else
            emit ready();
    }, Qt::QueuedConnection);
}

QList<ScreenSource::Monitor> Webcam::monitors() const
{
    const std::scoped_lock lock(m_mutex);
    QList<Monitor> list;
    for (int i = 0; i < m_devices.size(); ++i)
        list.append({m_devices[i].name, m_sizes[i]});
    return list;
}

void Webcam::choose(int monitor)
{
    if (monitor == m_chosen && m_file >= 0)
        return;
    close();
    m_chosen = monitor;
    QString path;
    {
        const std::scoped_lock lock(m_mutex);
        path = m_devices.value(monitor).path;
    }
    const QString problem = open(path);
    if (!problem.isEmpty()) {
        close();
        emit failed(problem);
        return;
    }
    const std::scoped_lock lock(m_mutex);
    m_sizes[monitor] = m_size;
}

QString Webcam::open(const QString &path)
{
    m_file = ::open(path.toUtf8().constData(), O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (m_file < 0)
        return tr("The camera is not there any more");
    const Choice choice = best(m_file);
    v4l2_format format{};
    format.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    format.fmt.pix.width = choice.width;
    format.fmt.pix.height = choice.height;
    format.fmt.pix.pixelformat = choice.format;
    format.fmt.pix.field = V4L2_FIELD_ANY;
    const QString busy = tr("Another program uses the camera of this PC");
    const QString broken = tr("The camera of this PC does not work");
    if (ask(m_file, VIDIOC_S_FMT, &format) < 0)
        return errno == EBUSY ? busy : broken;
    m_format = format.fmt.pix.pixelformat;
    m_size = {static_cast<int>(format.fmt.pix.width), static_cast<int>(format.fmt.pix.height)};
    m_stride = static_cast<int>(format.fmt.pix.bytesperline);
    if (!kindOf(m_format) || m_size.width() < 2 || m_size.height() < 2)
        return broken;
    v4l2_streamparm speed{};
    speed.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    speed.parm.capture.timeperframe = {1, 30};
    ask(m_file, VIDIOC_S_PARM, &speed);  // if it cannot, it stays as it is

    v4l2_requestbuffers wanted{};
    wanted.count = kBuffers;
    wanted.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    wanted.memory = V4L2_MEMORY_MMAP;
    if (ask(m_file, VIDIOC_REQBUFS, &wanted) < 0)
        return errno == EBUSY ? busy : broken;
    for (uint32_t i = 0; i < wanted.count; ++i) {
        v4l2_buffer buffer{};
        buffer.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
        buffer.memory = V4L2_MEMORY_MMAP;
        buffer.index = i;
        if (ask(m_file, VIDIOC_QUERYBUF, &buffer) < 0)
            return broken;
        void *data = mmap(nullptr, buffer.length, PROT_READ | PROT_WRITE, MAP_SHARED, m_file, buffer.m.offset);
        if (data == MAP_FAILED)
            return broken;
        m_parts.push_back({data, buffer.length});
        if (ask(m_file, VIDIOC_QBUF, &buffer) < 0)
            return broken;
    }
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    if (m_parts.empty() || ask(m_file, VIDIOC_STREAMON, &type) < 0)
        return errno == EBUSY ? busy : broken;
    return {};
}

void Webcam::close()
{
    if (m_file < 0)
        return;
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    ask(m_file, VIDIOC_STREAMOFF, &type);
    for (const Part &part : m_parts)
        munmap(part.data, part.size);
    m_parts.clear();
    ::close(m_file);
    m_file = -1;
}

bool Webcam::take(Frame &frame, std::chrono::milliseconds patience)
{
    const auto end = std::chrono::steady_clock::now() + patience;
    while (true) {
        const auto left = std::chrono::duration_cast<std::chrono::milliseconds>(end - std::chrono::steady_clock::now()).count();
        pollfd files[2] = {{m_wake, POLLIN, 0}, {m_file, POLLIN, 0}};
        const int count = poll(files, m_file >= 0 ? 2 : 1, static_cast<int>(std::max<long long>(0, left)));
        if (files[0].revents) {
            uint64_t number;
            [[maybe_unused]] const auto size = read(m_wake, &number, sizeof number);
            return false;
        }
        if (count <= 0)
            return false;
        // only the newest one counts, the others would only be late
        v4l2_buffer newest{};
        bool any = false;
        int error = 0;
        while (true) {
            v4l2_buffer buffer{};
            buffer.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
            buffer.memory = V4L2_MEMORY_MMAP;
            if (ask(m_file, VIDIOC_DQBUF, &buffer) < 0) {
                error = errno;
                break;
            }
            if (any)
                ask(m_file, VIDIOC_QBUF, &newest);
            newest = buffer;
            any = true;
        }
        if (!any) {
            if (error == EAGAIN && !(files[1].revents & (POLLERR | POLLHUP)))
                continue;
            // it has been pulled out
            close();
            emit failed(tr("The camera is not there any more"));
            return false;
        }
        const bool good = !(newest.flags & V4L2_BUF_FLAG_ERROR) && newest.index < m_parts.size()
            && convert(static_cast<const uint8_t *>(m_parts[newest.index].data), std::min<size_t>(newest.bytesused, m_parts[newest.index].size));
        ask(m_file, VIDIOC_QBUF, &newest);
        if (good) {
            frame = {m_pixels.data(), m_size.width() * 4, m_size};
            return true;
        }
    }
}

bool Webcam::convert(const uint8_t *data, size_t size)
{
    const int width = m_size.width(), height = m_size.height();
    const uint8_t *from[4] = {};
    int strides[4] = {};
    AVPixelFormat pixels = kindOf(m_format)->pixels;
    if (pixels == AV_PIX_FMT_NONE) {
        if (!m_codec) {
            const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_MJPEG);
            m_codec = codec ? avcodec_alloc_context3(codec) : nullptr;
            m_packet = av_packet_alloc();
            m_frame = av_frame_alloc();
            if (m_codec)
                m_codec->thread_count = 1;
            if (!m_codec || avcodec_open2(m_codec, codec, nullptr) < 0)
                return false;
        }
        // the decoder reads a little beyond the end
        m_padded.assign(data, data + size);
        m_padded.resize(size + AV_INPUT_BUFFER_PADDING_SIZE);
        m_packet->data = m_padded.data();
        m_packet->size = static_cast<int>(size);
        if (avcodec_send_packet(m_codec, m_packet) < 0 || avcodec_receive_frame(m_codec, m_frame) < 0)
            return false;
        if (m_frame->width != width || m_frame->height != height)
            return false;
        pixels = static_cast<AVPixelFormat>(m_frame->format);
        std::copy_n(m_frame->data, 4, from);
        std::copy_n(m_frame->linesize, 4, strides);
    } else {
        // the first plane says how wide the lines are, the others follow from it
        if (av_image_fill_linesizes(strides, pixels, width) < 0)
            return false;
        if (m_stride > strides[0]) {
            const int first = strides[0];
            for (int &stride : strides)
                stride = static_cast<int>(static_cast<int64_t>(stride) * m_stride / first);
        }
        uint8_t *planes[4] = {};
        const int needed = av_image_fill_pointers(planes, pixels, height, const_cast<uint8_t *>(data), strides);
        if (needed < 0 || static_cast<size_t>(needed) > size)
            return false;
        std::copy_n(planes, 4, from);
    }
    m_scale = sws_getCachedContext(m_scale, width, height, pixels, width, height, AV_PIX_FMT_BGR0, SWS_POINT, nullptr, nullptr, nullptr);
    if (!m_scale)
        return false;
    m_pixels.resize(static_cast<size_t>(width) * height * 4);
    uint8_t *to[4] = {m_pixels.data()};
    const int wide[4] = {width * 4};
    return sws_scale(m_scale, from, strides, 0, height, to, wide) == height;
}

void Webcam::wake()
{
    const uint64_t one = 1;
    [[maybe_unused]] const auto size = write(m_wake, &one, sizeof one);
}

}  // namespace symbolon
