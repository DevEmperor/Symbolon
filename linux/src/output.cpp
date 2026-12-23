#include "output.h"

#include <cerrno>
#include <cstring>
#include <ctime>
#include <filesystem>

#include <fcntl.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <unistd.h>

namespace symbolon {

namespace {
constexpr uint16_t kButtons[] = {BTN_LEFT, BTN_RIGHT, BTN_MIDDLE, BTN_SIDE, BTN_EXTRA};

bool create(int fd, const char *name, uint16_t product)
{
    uinput_setup setup{};
    setup.id.bustype = BUS_VIRTUAL;
    setup.id.vendor = 0x5359;  // "SY"
    setup.id.product = product;
    setup.id.version = 1;
    std::strncpy(setup.name, name, UINPUT_MAX_NAME_SIZE - 1);
    return ioctl(fd, UI_DEV_SETUP, &setup) == 0 && ioctl(fd, UI_DEV_CREATE) == 0;
}

std::string eventNode(int fd)
{
    char name[64] = {};
    if (ioctl(fd, UI_GET_SYSNAME(sizeof name), name) < 0)
        return {};
    std::error_code error;
    for (const auto &entry : std::filesystem::directory_iterator(std::string("/sys/devices/virtual/input/") + name, error)) {
        const std::string file = entry.path().filename();
        if (file.starts_with("event"))
            return file;
    }
    return {};
}
}  // namespace

UinputOutput::~UinputOutput()
{
    for (const int fd : {m_mouse, m_keyboard}) {
        if (fd >= 0) {
            ioctl(fd, UI_DEV_DESTROY);
            close(fd);
        }
    }
}

bool UinputOutput::open(std::string &error)
{
    if (m_mouse >= 0)
        return true;
    m_mouse = ::open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    m_keyboard = ::open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    bool ok = m_mouse >= 0 && m_keyboard >= 0;

    if (ok) {
        ioctl(m_mouse, UI_SET_EVBIT, EV_KEY);
        for (const uint16_t button : kButtons)
            ioctl(m_mouse, UI_SET_KEYBIT, button);
        ioctl(m_mouse, UI_SET_EVBIT, EV_REL);
        for (const int axis : {REL_X, REL_Y, REL_WHEEL, REL_HWHEEL, REL_WHEEL_HI_RES, REL_HWHEEL_HI_RES})
            ioctl(m_mouse, UI_SET_RELBIT, axis);
        ioctl(m_mouse, UI_SET_PROPBIT, INPUT_PROP_POINTER);
        ok = create(m_mouse, "Symbolon Mouse", 1);
    }
    if (ok) {
        ioctl(m_keyboard, UI_SET_EVBIT, EV_KEY);
        for (int code = KEY_ESC; code <= KEY_MICMUTE; ++code) {
            if (code != KEY_POWER && code != KEY_SLEEP && code != KEY_SUSPEND)
                ioctl(m_keyboard, UI_SET_KEYBIT, code);
        }
        ioctl(m_keyboard, UI_SET_EVBIT, EV_LED);
        for (const int led : {LED_CAPSL, LED_NUML, LED_SCROLLL})
            ioctl(m_keyboard, UI_SET_LEDBIT, led);
        ok = create(m_keyboard, "Symbolon Keyboard", 2);
    }
    if (!ok) {
        error = std::string("/dev/uinput: ") + std::strerror(errno);
        for (int *fd : {&m_mouse, &m_keyboard}) {
            if (*fd >= 0)
                close(*fd);
            *fd = -1;
        }
        return false;
    }
    m_mouseNode = eventNode(m_mouse);
    return true;
}

void UinputOutput::send(int fd, uint16_t type, uint16_t code, int32_t value)
{
    if (fd < 0)
        return;
    input_event event{};
    event.type = type;
    event.code = code;
    event.value = value;
    [[maybe_unused]] const ssize_t written = write(fd, &event, sizeof event);
}

void UinputOutput::move(int dx, int dy)
{
    if (dx)
        send(m_mouse, EV_REL, REL_X, dx);
    if (dy)
        send(m_mouse, EV_REL, REL_Y, dy);
    if (dx || dy)
        sync(m_mouse);
}

void UinputOutput::wheel(int vertical, int horizontal)
{
    if (!vertical && !horizontal)
        return;
    // The kernel's rule: fine events, plus a whole notch each time they add up to one.
    if (vertical) {
        send(m_mouse, EV_REL, REL_WHEEL_HI_RES, vertical);
        m_restV += vertical;
        if (const int notches = m_restV / 120) {
            send(m_mouse, EV_REL, REL_WHEEL, notches);
            m_restV -= notches * 120;
        }
    }
    if (horizontal) {
        send(m_mouse, EV_REL, REL_HWHEEL_HI_RES, horizontal);
        m_restH += horizontal;
        if (const int notches = m_restH / 120) {
            send(m_mouse, EV_REL, REL_HWHEEL, notches);
            m_restH -= notches * 120;
        }
    }
    sync(m_mouse);
}

void UinputOutput::button(int index, bool down)
{
    if (index < 0 || index >= static_cast<int>(std::size(kButtons)))
        return;
    send(m_mouse, EV_KEY, kButtons[index], down);
    sync(m_mouse);
}

void UinputOutput::key(uint16_t code, bool down)
{
    if (code == 0 || code > KEY_MICMUTE)
        return;
    send(m_keyboard, EV_KEY, code, down);
    sync(m_keyboard);
}

bool UinputOutput::capsLock()
{
    // The desktop reports the lights of the keyboard back to the device.
    input_event event{};
    while (m_keyboard >= 0 && read(m_keyboard, &event, sizeof event) == sizeof event) {
        if (event.type == EV_LED && event.code == LED_CAPSL)
            m_capsLock = event.value != 0;
    }
    return m_capsLock;
}

LogOutput::LogOutput(const std::string &path) : m_path(path) {}

LogOutput::~LogOutput()
{
    if (m_file)
        std::fclose(m_file);
}

bool LogOutput::open(std::string &error)
{
    if (m_file)
        return true;
    m_file = std::fopen(m_path.c_str(), "w");
    if (!m_file) {
        error = m_path + ": " + std::strerror(errno);
        return false;
    }
    setvbuf(m_file, nullptr, _IOLBF, 0);
    return true;
}

namespace {
double seconds()
{
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<double>(ts.tv_sec) + static_cast<double>(ts.tv_nsec) / 1e9;
}
}  // namespace

void LogOutput::move(int dx, int dy)
{
    if (dx || dy)
        std::fprintf(m_file, "%.6f move %d %d\n", seconds(), dx, dy);
}
void LogOutput::wheel(int vertical, int horizontal)
{
    if (vertical || horizontal)
        std::fprintf(m_file, "%.6f wheel %d %d\n", seconds(), vertical, horizontal);
}
void LogOutput::button(int index, bool down) { std::fprintf(m_file, "%.6f button %d %d\n", seconds(), index, down); }
void LogOutput::key(uint16_t code, bool down) { std::fprintf(m_file, "%.6f key %d %d\n", seconds(), code, down); }
void LogOutput::note(const std::string &text)
{
    std::string error;
    if (open(error))
        std::fprintf(m_file, "%.6f %s\n", seconds(), text.c_str());
}

}  // namespace symbolon
