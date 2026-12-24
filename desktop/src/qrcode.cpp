// After ISO/IEC 18004: bytes only, error correction level M (15 % of a code may be hidden or dirty), versions 1 to 20.
#include "qrcode.h"

#include <algorithm>
#include <array>
#include <climits>
#include <cstdlib>

namespace symbolon {

namespace {
constexpr int kLargest = 20;
// for level M, by version
constexpr std::array<int, kLargest + 1> kCheckBytes = {0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26};
constexpr std::array<int, kLargest + 1> kBlocks = {0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16};

// Every byte of a code, those for the error correction included
int bytesIn(int version)
{
    int fields = (16 * version + 128) * version + 64;
    if (version >= 2) {
        const int marks = version / 7 + 2;
        fields -= (25 * marks - 10) * marks - 55;
        if (version >= 7)
            fields -= 36;
    }
    return fields / 8;
}

int roomIn(int version) { return bytesIn(version) - kCheckBytes[version] * kBlocks[version]; }

// Multiplication in the field with 256 elements that the error correction works in
uint8_t times(uint8_t a, uint8_t b)
{
    int product = 0;
    for (int bit = 7; bit >= 0; --bit) {
        product = (product << 1) ^ ((product >> 7) * 0x11d);
        product ^= ((b >> bit) & 1) * a;
    }
    return static_cast<uint8_t>(product);
}

std::vector<uint8_t> checkBytes(const std::vector<uint8_t> &data, int count)
{
    std::vector<uint8_t> divisor(static_cast<size_t>(count));
    divisor.back() = 1;
    uint8_t root = 1;
    for (int i = 0; i < count; ++i) {
        for (size_t j = 0; j < divisor.size(); ++j) {
            divisor[j] = times(divisor[j], root);
            if (j + 1 < divisor.size())
                divisor[j] ^= divisor[j + 1];
        }
        root = times(root, 2);
    }
    std::vector<uint8_t> rest(divisor.size());
    for (const uint8_t byte : data) {
        const uint8_t factor = byte ^ rest.front();
        rest.erase(rest.begin());
        rest.push_back(0);
        for (size_t i = 0; i < rest.size(); ++i)
            rest[i] ^= times(divisor[i], factor);
    }
    return rest;
}

// The text with its head, filled up to the size of the version
std::vector<uint8_t> dataFor(const QByteArray &text, int version)
{
    std::vector<bool> bits;
    const auto append = [&bits](unsigned value, int length) {
        for (int i = length - 1; i >= 0; --i)
            bits.push_back((value >> i) & 1);
    };
    append(4, 4);  // bytes
    append(static_cast<unsigned>(text.size()), version < 10 ? 8 : 16);
    for (const char c : text)
        append(static_cast<uint8_t>(c), 8);
    const size_t room = static_cast<size_t>(roomIn(version)) * 8;
    bits.resize(std::min(room, bits.size() + 4));
    bits.resize((bits.size() + 7) / 8 * 8);
    for (uint8_t pad = 0xec; bits.size() < room; pad ^= 0xec ^ 0x11)
        append(pad, 8);
    std::vector<uint8_t> bytes(bits.size() / 8);
    for (size_t i = 0; i < bits.size(); ++i)
        bytes[i / 8] |= static_cast<uint8_t>(bits[i] << (7 - i % 8));
    return bytes;
}

// Cut into blocks, each with its own check bytes, and mixed so that a spot of dirt hits all of them a little
std::vector<uint8_t> interleaved(const std::vector<uint8_t> &data, int version)
{
    const int blocks = kBlocks[version];
    const int check = kCheckBytes[version];
    const int shortLength = static_cast<int>(data.size()) / blocks;
    const int longOnes = static_cast<int>(data.size()) % blocks;
    std::vector<std::vector<uint8_t>> parts;
    std::vector<std::vector<uint8_t>> checks;
    auto at = data.begin();
    for (int i = 0; i < blocks; ++i) {
        const int length = shortLength + (i >= blocks - longOnes);
        parts.emplace_back(at, at + length);
        checks.push_back(checkBytes(parts.back(), check));
        at += length;
    }
    std::vector<uint8_t> all;
    for (int i = 0; i <= shortLength; ++i) {
        for (const auto &part : parts) {
            if (i < static_cast<int>(part.size()))
                all.push_back(part[static_cast<size_t>(i)]);
        }
    }
    for (int i = 0; i < check; ++i) {
        for (const auto &part : checks)
            all.push_back(part[static_cast<size_t>(i)]);
    }
    return all;
}
}  // namespace

QrCode::QrCode(const QByteArray &text)
{
    if (text.isEmpty())
        return;
    int version = 1;
    while (version <= kLargest && 4 + (version < 10 ? 8 : 16) + text.size() * 8 > roomIn(version) * 8)
        ++version;
    if (version > kLargest)
        return;
    m_size = 17 + 4 * version;
    m_dark.resize(static_cast<size_t>(m_size * m_size));
    m_frame.resize(m_dark.size());
    drawFrame(version);
    drawFormat(0);
    fill(interleaved(dataFor(text, version), version));

    int best = 0;
    int least = INT_MAX;
    for (int mask = 0; mask < 8; ++mask) {
        applyMask(mask);
        drawFormat(mask);
        if (const int now = penalty(); now < least) {
            least = now;
            best = mask;
        }
        applyMask(mask);  // the second time takes it back
    }
    applyMask(best);
    drawFormat(best);
}

void QrCode::set(int x, int y, bool dark)
{
    const auto at = static_cast<size_t>(y * m_size + x);
    m_dark[at] = dark;
    m_frame[at] = true;
}

void QrCode::drawFrame(int version)
{
    for (int i = 0; i < m_size; ++i) {
        set(6, i, i % 2 == 0);
        set(i, 6, i % 2 == 0);
    }
    const auto corner = [this](int cx, int cy) {
        for (int dy = -4; dy <= 4; ++dy) {
            for (int dx = -4; dx <= 4; ++dx) {
                const int x = cx + dx;
                const int y = cy + dy;
                const int ring = std::max(std::abs(dx), std::abs(dy));
                if (x >= 0 && x < m_size && y >= 0 && y < m_size)
                    set(x, y, ring != 2 && ring != 4);
            }
        }
    };
    corner(3, 3);
    corner(m_size - 4, 3);
    corner(3, m_size - 4);

    if (version >= 2) {
        const int marks = version / 7 + 2;
        const int step = (version * 8 + marks * 3 + 5) / (marks * 4 - 4) * 2;
        std::vector<int> places = {6};
        for (int i = marks - 2; i >= 0; --i)
            places.push_back(m_size - 7 - i * step);
        for (int i = 0; i < marks; ++i) {
            for (int j = 0; j < marks; ++j) {
                if ((i == 0 && j == 0) || (i == 0 && j == marks - 1) || (i == marks - 1 && j == 0))
                    continue;
                for (int dy = -2; dy <= 2; ++dy) {
                    for (int dx = -2; dx <= 2; ++dx)
                        set(places[static_cast<size_t>(i)] + dx, places[static_cast<size_t>(j)] + dy, std::max(std::abs(dx), std::abs(dy)) != 1);
                }
            }
        }
    }
    if (version >= 7) {
        int rest = version;
        for (int i = 0; i < 12; ++i)
            rest = (rest << 1) ^ ((rest >> 11) * 0x1f25);
        const int bits = version << 12 | rest;
        for (int i = 0; i < 18; ++i) {
            const bool dark = (bits >> i) & 1;
            set(m_size - 11 + i % 3, i / 3, dark);
            set(i / 3, m_size - 11 + i % 3, dark);
        }
    }
}

void QrCode::drawFormat(int mask)
{
    const int data = mask;  // level M is written as 00
    int rest = data;
    for (int i = 0; i < 10; ++i)
        rest = (rest << 1) ^ ((rest >> 9) * 0x537);
    const int bits = (data << 10 | rest) ^ 0x5412;
    const auto bit = [bits](int i) { return ((bits >> i) & 1) != 0; };

    for (int i = 0; i <= 5; ++i)
        set(8, i, bit(i));
    set(8, 7, bit(6));
    set(8, 8, bit(7));
    set(7, 8, bit(8));
    for (int i = 9; i < 15; ++i)
        set(14 - i, 8, bit(i));
    for (int i = 0; i < 8; ++i)
        set(m_size - 1 - i, 8, bit(i));
    for (int i = 8; i < 15; ++i)
        set(8, m_size - 15 + i, bit(i));
    set(8, m_size - 8, true);
}

void QrCode::fill(const std::vector<uint8_t> &data)
{
    size_t next = 0;
    // two columns at a time, up and down in turns, from the right
    for (int right = m_size - 1; right >= 1; right -= 2) {
        if (right == 6)
            right = 5;
        const bool up = ((right + 1) & 2) == 0;
        for (int i = 0; i < m_size; ++i) {
            for (int side = 0; side < 2; ++side) {
                const auto at = static_cast<size_t>((up ? m_size - 1 - i : i) * m_size + right - side);
                if (m_frame[at] || next >= data.size() * 8)
                    continue;
                m_dark[at] = (data[next / 8] >> (7 - next % 8)) & 1;
                ++next;
            }
        }
    }
}

void QrCode::applyMask(int mask)
{
    for (int y = 0; y < m_size; ++y) {
        for (int x = 0; x < m_size; ++x) {
            const auto at = static_cast<size_t>(y * m_size + x);
            if (m_frame[at])
                continue;
            bool turn = false;
            switch (mask) {
            case 0: turn = (x + y) % 2 == 0; break;
            case 1: turn = y % 2 == 0; break;
            case 2: turn = x % 3 == 0; break;
            case 3: turn = (x + y) % 3 == 0; break;
            case 4: turn = (x / 3 + y / 2) % 2 == 0; break;
            case 5: turn = x * y % 2 + x * y % 3 == 0; break;
            case 6: turn = (x * y % 2 + x * y % 3) % 2 == 0; break;
            default: turn = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
            }
            if (turn)
                m_dark[at] = !m_dark[at];
        }
    }
}

// The more a code looks like stripes, areas or a corner mark, the harder it is to read.
int QrCode::penalty() const
{
    int result = 0;
    int darkOnes = 0;
    for (const bool turned : {false, true}) {
        for (int a = 0; a < m_size; ++a) {
            int run = 0;
            bool last = false;
            unsigned recent = 0;
            for (int b = 0; b < m_size; ++b) {
                const bool now = turned ? dark(a, b) : dark(b, a);
                run = b > 0 && now == last ? run + 1 : 1;
                last = now;
                if (run == 5)
                    result += 3;
                else if (run > 5)
                    ++result;
                recent = (recent << 1 | (now ? 1u : 0u)) & 0x7ff;
                if (b >= 10 && (recent == 0x05d || recent == 0x5d0))
                    result += 40;
            }
        }
    }
    for (int y = 0; y < m_size; ++y) {
        for (int x = 0; x < m_size; ++x) {
            const bool now = dark(x, y);
            darkOnes += now;
            if (x + 1 < m_size && y + 1 < m_size && now == dark(x + 1, y) && now == dark(x, y + 1) && now == dark(x + 1, y + 1))
                result += 3;
        }
    }
    const int all = m_size * m_size;
    return result + std::abs(darkOnes * 20 - all * 10) / all * 10;
}

}  // namespace symbolon
