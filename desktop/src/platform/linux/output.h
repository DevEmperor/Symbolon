// Where movements, clicks and keys go: virtual devices of the kernel (uinput), or a log for tests.
#pragma once

#include <cstdint>
#include <cstdio>
#include <map>
#include <optional>
#include <string>

namespace symbolon {

// A game controller with the buttons and sticks of an Xbox one. The sticks go from -32768 (left, up) to 32767.
struct Pad {
    uint16_t buttons = 0;  // A, B, X, Y, left and right shoulder, back, start, guide, left and right stick, up, down, left, right
    int16_t leftX = 0, leftY = 0, rightX = 0, rightY = 0;
    uint8_t leftTrigger = 0, rightTrigger = 0;

    bool operator==(const Pad &) const = default;
};

// What a game wants to be felt: the slow heavy motor and the fast light one.
struct Rumble {
    uint16_t strong = 0;
    uint16_t weak = 0;
    uint16_t milliseconds = 0;
};

class Output {
public:
    virtual ~Output() = default;
    virtual bool open(std::string &error) = 0;
    virtual void move(int dx, int dy) = 0;               // device units, see Engine::setUnitsPerPixel
    virtual void wheel(int vertical, int horizontal) = 0;  // 1/120 notches, up and right are positive
    virtual void button(int index, bool down) = 0;       // left, right, middle, back, forward
    virtual void key(uint16_t code, bool down) = 0;
    // The place on the drawing tablet and the pressure from 0 to 65535; `flags` are PenFlags, 0 takes the pen away.
    virtual void pen(uint16_t x, uint16_t y, uint16_t pressure, uint8_t flags) = 0;
    virtual void pad(const Pad &state) = 0;              // plugs a controller in if there is none yet
    virtual void unplugPad() = 0;
    virtual int padEvents() const { return -1; }         // can be read from as soon as a game wants something
    virtual std::optional<Rumble> readPad() { return {}; }
    virtual bool capsLock() { return false; }
    // Tests only: what the desktop would have been asked to do.
    virtual void note(const std::string &) {}
    // Name of the mouse below /dev/input ("event21"), for the settings of the desktop.
    virtual std::string mouseNode() const { return {}; }
};

class UinputOutput : public Output {
public:
    ~UinputOutput() override;
    bool open(std::string &error) override;
    void move(int dx, int dy) override;
    void wheel(int vertical, int horizontal) override;
    void button(int index, bool down) override;
    void key(uint16_t code, bool down) override;
    void pen(uint16_t x, uint16_t y, uint16_t pressure, uint8_t flags) override;
    void pad(const Pad &state) override;
    void unplugPad() override;
    int padEvents() const override { return m_pad; }
    std::optional<Rumble> readPad() override;
    bool capsLock() override;
    std::string mouseNode() const override { return m_mouseNode; }

private:
    void send(int fd, uint16_t type, uint16_t code, int32_t value);
    void sync(int fd) { send(fd, 0, 0, 0); }
    bool openTablet();
    bool openPad();

    int m_mouse = -1;
    int m_keyboard = -1;
    int m_tablet = -1;  // only once somebody draws
    uint8_t m_pen = 0;
    int m_pad = -1;     // only while somebody plays
    bool m_padFailed = false;
    std::map<int, Rumble> m_effects;  // that games have prepared
    int m_gain = 0xffff;
    int m_restV = 0;
    int m_restH = 0;
    bool m_capsLock = false;
    std::string m_mouseNode;
};

// Writes one line per event instead of touching the real desktop.
class LogOutput : public Output {
public:
    explicit LogOutput(const std::string &path);
    ~LogOutput() override;
    bool open(std::string &error) override;
    void move(int dx, int dy) override;
    void wheel(int vertical, int horizontal) override;
    void button(int index, bool down) override;
    void key(uint16_t code, bool down) override;
    void pen(uint16_t x, uint16_t y, uint16_t pressure, uint8_t flags) override;
    void pad(const Pad &state) override;
    void unplugPad() override;
    void note(const std::string &text) override;

private:
    std::string m_path;
    std::FILE *m_file = nullptr;
};

}  // namespace symbolon
