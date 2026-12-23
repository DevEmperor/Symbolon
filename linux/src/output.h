// Where movements, clicks and keys go: virtual devices of the kernel (uinput), or a log for tests.
#pragma once

#include <cstdint>
#include <cstdio>
#include <string>

namespace symbolon {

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
    bool capsLock() override;
    std::string mouseNode() const override { return m_mouseNode; }

private:
    void send(int fd, uint16_t type, uint16_t code, int32_t value);
    void sync(int fd) { send(fd, 0, 0, 0); }
    bool openTablet();

    int m_mouse = -1;
    int m_keyboard = -1;
    int m_tablet = -1;  // only once somebody draws
    uint8_t m_pen = 0;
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
    void note(const std::string &text) override;

private:
    std::string m_path;
    std::FILE *m_file = nullptr;
};

}  // namespace symbolon
