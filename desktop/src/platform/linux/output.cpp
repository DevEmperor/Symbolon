#include "output.h"

#include "wire.h"

#include <algorithm>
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
// in the order of Pad::buttons; the cross comes after them and is an axis
constexpr uint16_t kPadButtons[] = {BTN_A, BTN_B, BTN_X, BTN_Y, BTN_TL, BTN_TR, BTN_SELECT, BTN_START, BTN_MODE, BTN_THUMBL, BTN_THUMBR};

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
    unplugPad();
    for (const int fd : {m_mouse, m_keyboard, m_tablet}) {
        if (fd >= 0) {
            ioctl(fd, UI_DEV_DESTROY);
            close(fd);
        }
    }
}

bool UinputOutput::openTablet()
{
    if (m_tablet >= 0)
        return true;
    m_tablet = ::open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (m_tablet < 0)
        return false;
    ioctl(m_tablet, UI_SET_EVBIT, EV_KEY);
    for (const int key : {BTN_TOOL_PEN, BTN_TOOL_RUBBER, BTN_TOUCH, BTN_STYLUS, BTN_STYLUS2})
        ioctl(m_tablet, UI_SET_KEYBIT, key);
    ioctl(m_tablet, UI_SET_EVBIT, EV_ABS);
    const auto axis = [this](uint16_t code, int resolution) {
        uinput_abs_setup setup{};
        setup.code = code;
        setup.absinfo.maximum = 65535;
        setup.absinfo.resolution = resolution;
        ioctl(m_tablet, UI_SET_ABSBIT, code);
        ioctl(m_tablet, UI_ABS_SETUP, &setup);
    };
    // points per millimetre, as if it were 32 by 18 centimetres large
    axis(ABS_X, 65535 / 320);
    axis(ABS_Y, 65535 / 180);
    axis(ABS_PRESSURE, 0);
    ioctl(m_tablet, UI_SET_PROPBIT, INPUT_PROP_POINTER);
    if (!create(m_tablet, "Symbolon Tablet", 3)) {
        close(m_tablet);
        m_tablet = -1;
        return false;
    }
    return true;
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

void UinputOutput::pen(uint16_t x, uint16_t y, uint16_t pressure, uint8_t flags)
{
    if ((!flags && !m_pen) || !openTablet())
        return;
    // the pen has to go away before it can come back as the eraser
    if (flags && m_pen && (m_pen & PenEraser) != (flags & PenEraser))
        pen(x, y, 0, 0);
    const uint16_t tool = (flags ? flags : m_pen) & PenEraser ? BTN_TOOL_RUBBER : BTN_TOOL_PEN;
    if (flags) {
        send(m_tablet, EV_ABS, ABS_X, x);
        send(m_tablet, EV_ABS, ABS_Y, y);
    }
    send(m_tablet, EV_ABS, ABS_PRESSURE, flags & PenDown ? std::max<int>(pressure, 1) : 0);
    send(m_tablet, EV_KEY, tool, flags & PenNear ? 1 : 0);
    send(m_tablet, EV_KEY, BTN_TOUCH, flags & PenDown ? 1 : 0);
    send(m_tablet, EV_KEY, BTN_STYLUS, flags & PenButton ? 1 : 0);
    sync(m_tablet);
    m_pen = flags;
}

// Games know controllers by their numbers. With those of the most common one, every game finds its buttons.
bool UinputOutput::openPad()
{
    if (m_pad >= 0 || m_padFailed)
        return m_pad >= 0;
    m_pad = ::open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    ioctl(m_pad, UI_SET_EVBIT, EV_KEY);
    for (const uint16_t button : kPadButtons)
        ioctl(m_pad, UI_SET_KEYBIT, button);
    ioctl(m_pad, UI_SET_EVBIT, EV_ABS);
    const auto axis = [this](uint16_t code, int from, int to, int fuzz, int flat) {
        uinput_abs_setup setup{};
        setup.code = code;
        setup.absinfo.minimum = from;
        setup.absinfo.maximum = to;
        setup.absinfo.fuzz = fuzz;
        setup.absinfo.flat = flat;
        ioctl(m_pad, UI_SET_ABSBIT, code);
        ioctl(m_pad, UI_ABS_SETUP, &setup);
    };
    for (const uint16_t stick : {ABS_X, ABS_Y, ABS_RX, ABS_RY})
        axis(stick, -32768, 32767, 16, 128);
    axis(ABS_Z, 0, 255, 0, 0);
    axis(ABS_RZ, 0, 255, 0, 0);
    axis(ABS_HAT0X, -1, 1, 0, 0);
    axis(ABS_HAT0Y, -1, 1, 0, 0);
    ioctl(m_pad, UI_SET_EVBIT, EV_FF);
    ioctl(m_pad, UI_SET_FFBIT, FF_RUMBLE);
    ioctl(m_pad, UI_SET_FFBIT, FF_GAIN);
    uinput_setup setup{};
    setup.id = {BUS_USB, 0x045e, 0x028e, 0x0110};
    setup.ff_effects_max = 16;
    std::strncpy(setup.name, "Symbolon Controller", UINPUT_MAX_NAME_SIZE - 1);
    if (ioctl(m_pad, UI_DEV_SETUP, &setup) != 0 || ioctl(m_pad, UI_DEV_CREATE) != 0) {
        if (m_pad >= 0)
            close(m_pad);
        m_pad = -1;
        m_padFailed = true;
    }
    return m_pad >= 0;
}

void UinputOutput::pad(const Pad &state)
{
    if (!openPad())
        return;
    const auto pressed = [&state](int number) { return state.buttons >> number & 1; };
    for (size_t i = 0; i < std::size(kPadButtons); ++i)
        send(m_pad, EV_KEY, kPadButtons[i], pressed(static_cast<int>(i)));
    send(m_pad, EV_ABS, ABS_X, state.leftX);
    send(m_pad, EV_ABS, ABS_Y, state.leftY);
    send(m_pad, EV_ABS, ABS_RX, state.rightX);
    send(m_pad, EV_ABS, ABS_RY, state.rightY);
    send(m_pad, EV_ABS, ABS_Z, state.leftTrigger);
    send(m_pad, EV_ABS, ABS_RZ, state.rightTrigger);
    send(m_pad, EV_ABS, ABS_HAT0Y, pressed(12) - pressed(11));
    send(m_pad, EV_ABS, ABS_HAT0X, pressed(14) - pressed(13));
    // the kernel leaves out what has not changed
    sync(m_pad);
}

void UinputOutput::unplugPad()
{
    m_effects.clear();
    m_padFailed = false;
    if (m_pad < 0)
        return;
    ioctl(m_pad, UI_DEV_DESTROY);
    close(m_pad);
    m_pad = -1;
}

std::optional<Rumble> UinputOutput::readPad()
{
    std::optional<Rumble> now;
    input_event event{};
    while (m_pad >= 0 && read(m_pad, &event, sizeof event) == sizeof event) {
        if (event.type == EV_UINPUT && event.code == UI_FF_UPLOAD) {
            // the game waits until this is answered
            uinput_ff_upload upload{};
            upload.request_id = event.value;
            if (ioctl(m_pad, UI_BEGIN_FF_UPLOAD, &upload) < 0)
                continue;
            if (upload.effect.type == FF_RUMBLE) {
                const uint16_t length = upload.effect.replay.length;
                m_effects[upload.effect.id] = {upload.effect.u.rumble.strong_magnitude, upload.effect.u.rumble.weak_magnitude, length ? length : uint16_t(5000)};
            }
            upload.retval = upload.effect.type == FF_RUMBLE ? 0 : -EINVAL;
            ioctl(m_pad, UI_END_FF_UPLOAD, &upload);
        } else if (event.type == EV_UINPUT && event.code == UI_FF_ERASE) {
            uinput_ff_erase erase{};
            erase.request_id = event.value;
            if (ioctl(m_pad, UI_BEGIN_FF_ERASE, &erase) < 0)
                continue;
            m_effects.erase(static_cast<int>(erase.effect_id));
            erase.retval = 0;
            ioctl(m_pad, UI_END_FF_ERASE, &erase);
        } else if (event.type == EV_FF && event.code == FF_GAIN) {
            m_gain = std::clamp(event.value, 0, 0xffff);
        } else if (event.type == EV_FF) {
            const auto effect = m_effects.find(event.code);
            if (event.value == 0 || effect == m_effects.end()) {
                now = Rumble{};
            } else {
                const auto part = [this](uint16_t value) { return static_cast<uint16_t>(int64_t(value) * m_gain / 0xffff); };
                now = Rumble{part(effect->second.strong), part(effect->second.weak), effect->second.milliseconds};
            }
        }
    }
    return now;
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
void LogOutput::pen(uint16_t x, uint16_t y, uint16_t pressure, uint8_t flags) { std::fprintf(m_file, "%.6f pen %d %d %d %d\n", seconds(), x, y, pressure, flags); }
void LogOutput::pad(const Pad &p) { std::fprintf(m_file, "%.6f pad %d %d %d %d %d %d %d\n", seconds(), p.buttons, p.leftX, p.leftY, p.rightX, p.rightY, p.leftTrigger, p.rightTrigger); }
void LogOutput::unplugPad() { std::fprintf(m_file, "%.6f unplug pad\n", seconds()); }
void LogOutput::note(const std::string &text)
{
    std::string error;
    if (open(error))
        std::fprintf(m_file, "%.6f %s\n", seconds(), text.c_str());
}

}  // namespace symbolon
