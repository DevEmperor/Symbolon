// QR codes: what a phone reads with its camera to get to know this PC, or to fetch a file from it.
#pragma once

#include <QByteArray>

#include <vector>

namespace symbolon {

// The dark fields of a code, without the quiet margin around it. Empty if the text is too long (about 400 bytes).
class QrCode {
public:
    explicit QrCode(const QByteArray &text);

    int size() const { return m_size; }
    bool dark(int x, int y) const { return m_dark[static_cast<size_t>(y * m_size + x)]; }

private:
    void set(int x, int y, bool dark);      // a field that belongs to the frame of the code
    void drawFrame(int version);
    void drawFormat(int mask);
    void fill(const std::vector<uint8_t> &data);
    void applyMask(int mask);
    int penalty() const;

    int m_size = 0;
    std::vector<bool> m_dark;
    std::vector<bool> m_frame;
};

}  // namespace symbolon
