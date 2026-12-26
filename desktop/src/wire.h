// Reading and writing the packets described in docs/PROTOCOL.md (big-endian).
#pragma once

#include <array>
#include <cstdint>
#include <cstring>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace symbolon {

using Bytes = std::vector<uint8_t>;
using View = std::span<const uint8_t>;
using Id = std::array<uint8_t, 16>;

constexpr uint16_t kPort = 47820;
constexpr uint8_t kVersion = 1;
constexpr size_t kMaxPacket = 1300;
constexpr size_t kHeader = 4;
constexpr size_t kDataHeader = 16;  // header, session, counter
constexpr char kOutside[] = "127.0.0.2";  // where a phone seems to be that comes over the internet, see far.h

enum PacketType : uint8_t {
    Discover = 0x01,
    Announce = 0x02,
    PairStart = 0x10,
    PairAnswer = 0x11,
    PairReveal = 0x12,
    PairState = 0x13,
    Hello = 0x20,
    Welcome = 0x21,
    Unknown = 0x22,
    ChannelHello = 0x28,
    ChannelWelcome = 0x29,
    Knock = 0x2a,
    Data = 0x30,
};

enum PhoneEvent : uint8_t {
    EvButton = 1,
    EvKey = 2,
    EvText = 3,
    EvErase = 4,
    EvAction = 5,
    EvPen = 6,
    EvPad = 7,
};

enum PenFlag : uint8_t {
    PenNear = 1,
    PenDown = 2,
    PenButton = 4,
    PenEraser = 8,
};

enum PcEvent : uint8_t {
    PcInfo = 1,
    PcRumble = 2,
};

enum DataFlag : uint8_t {
    FlagHeld = 1,     // phone → PC
    FlagPaused = 1,   // PC → phone
    FlagGoodbye = 2,  // both
};

class Writer {
public:
    Bytes data;

    Writer() { data.reserve(256); }
    static Writer packet(PacketType type)
    {
        Writer w;
        w.u8('S').u8('Y').u8(kVersion).u8(type);
        return w;
    }

    Writer &u8(uint8_t v) { data.push_back(v); return *this; }
    Writer &u16(uint16_t v) { return u8(v >> 8).u8(v & 0xff); }
    Writer &u32(uint32_t v) { return u16(v >> 16).u16(v & 0xffff); }
    Writer &u64(uint64_t v) { return u32(v >> 32).u32(v & 0xffffffff); }
    Writer &raw(View v) { data.insert(data.end(), v.begin(), v.end()); return *this; }
    Writer &string(std::string_view s)
    {
        const size_t n = std::min<size_t>(s.size(), 255);
        u8(static_cast<uint8_t>(n));
        return raw({reinterpret_cast<const uint8_t *>(s.data()), n});
    }
};

// Reading past the end sets `ok` to false and yields zeros; check `ok` once after reading.
class Reader {
public:
    bool ok = true;

    explicit Reader(View v) : m_view(v) {}

    size_t left() const { return m_view.size() - m_pos; }
    size_t position() const { return m_pos; }

    uint8_t u8()
    {
        if (left() < 1) { ok = false; return 0; }
        return m_view[m_pos++];
    }
    uint16_t u16() { const uint16_t hi = u8(); return static_cast<uint16_t>(hi << 8 | u8()); }
    uint32_t u32() { const uint32_t hi = u16(); return hi << 16 | u16(); }
    uint64_t u64() { const uint64_t hi = u32(); return hi << 32 | u32(); }
    int32_t i32() { return static_cast<int32_t>(u32()); }

    View raw(size_t n)
    {
        if (left() < n) { ok = false; m_pos = m_view.size(); return {}; }
        const View v = m_view.subspan(m_pos, n);
        m_pos += n;
        return v;
    }
    template <size_t N> std::array<uint8_t, N> array()
    {
        std::array<uint8_t, N> a{};
        const View v = raw(N);
        if (v.size() == N)
            std::memcpy(a.data(), v.data(), N);
        return a;
    }
    std::string string()
    {
        const View v = raw(u8());
        return {reinterpret_cast<const char *>(v.data()), v.size()};
    }

private:
    View m_view;
    size_t m_pos = 0;
};

inline std::string_view asText(View v) { return {reinterpret_cast<const char *>(v.data()), v.size()}; }
inline View asBytes(std::string_view s) { return {reinterpret_cast<const uint8_t *>(s.data()), s.size()}; }

}  // namespace symbolon
