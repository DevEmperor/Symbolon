#include "patternscreen.h"

namespace symbolon {

PatternScreen::PatternScreen(std::function<void(const QString &)> note, bool pointer)
    : m_note(std::move(note)), m_pointer(pointer), m_picture(QImage(qEnvironmentVariable("SYMBOLON_TEST_SCREEN")).convertToFormat(QImage::Format_RGB32))
{
}

QList<ScreenSource::Monitor> PatternScreen::monitors() const
{
    if (!m_picture.isNull())
        return {{QStringLiteral("Screen"), m_picture.size()}};
    return {{QStringLiteral("Left"), {1280, 720}}, {QStringLiteral("Right"), {600, 900}}};
}

void PatternScreen::begin(int fps)
{
    m_interval = std::chrono::milliseconds(1000 / fps);
    QMetaObject::invokeMethod(this, &ScreenSource::ready, Qt::QueuedConnection);
}

void PatternScreen::choose(int monitor)
{
    m_monitor = monitor;
    m_drawn = false;
}

bool PatternScreen::take(Frame &frame, std::chrono::milliseconds patience)
{
    const bool moves = m_monitor == 0;
    if (!moves && m_drawn) {
        std::unique_lock lock(m_mutex);
        m_wake.wait_for(lock, patience, [this] { return m_woken; });
        m_woken = false;
        return false;
    }
    if (moves) {
        std::unique_lock lock(m_mutex);
        m_wake.wait_until(lock, m_next, [this] { return m_woken; });
        m_woken = false;
        m_next = std::max(m_next + m_interval, std::chrono::steady_clock::now());
    }
    if (!m_picture.isNull()) {
        frame = {m_picture.constBits(), static_cast<int>(m_picture.bytesPerLine()), m_picture.size()};
        return true;
    }
    const QSize size = monitors()[m_monitor].size;
    m_pixels.assign(static_cast<size_t>(size.width()) * size.height(), moves ? 0xff2060a0 : 0xffc04020);
    const int side = 80, at = (m_count++ * 8) % (size.width() - side);
    if (moves) {
        for (int y = 100; y < 100 + side; ++y)
            std::fill_n(m_pixels.begin() + static_cast<ptrdiff_t>(y) * size.width() + at, side, 0xffffffff);
    }
    m_drawn = true;
    frame = {reinterpret_cast<const uint8_t *>(m_pixels.data()), size.width() * 4, size};
    return true;
}

void PatternScreen::wake()
{
    {
        const std::scoped_lock lock(m_mutex);
        m_woken = true;
    }
    m_wake.notify_all();
}

void PatternScreen::move(double x, double y) { m_note(QStringLiteral("screen move %1 %2").arg(x, 0, 'f', 3).arg(y, 0, 'f', 3)); }
void PatternScreen::button(int index, bool down) { m_note(QStringLiteral("screen button %1 %2").arg(index).arg(down)); }
void PatternScreen::wheel(int vertical, int horizontal) { m_note(QStringLiteral("screen wheel %1 %2").arg(vertical).arg(horizontal)); }

}  // namespace symbolon
