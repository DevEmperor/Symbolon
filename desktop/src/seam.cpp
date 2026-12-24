#include "seam.h"

#include <cstdlib>

namespace symbolon {

std::array<SeamPoint, 9> seamOf(View key)
{
    static constexpr std::string_view kPurpose = "symbolon seam";
    const Key seed = hmac(key, {View(reinterpret_cast<const uint8_t *>(kPurpose.data()), kPurpose.size())});
    std::array<SeamPoint, 9> points{};
    int before = -9;
    for (int i = 0; i < 9; ++i) {
        if (i == 0 || i == 8) {
            points[i] = {i / 8.0, 0};
            continue;
        }
        // eight steps to choose from, and never nearly the same one twice in a row
        int step = seed[i] & 7;
        while (std::abs(step - before) < 2)
            step = (step + 3) & 7;
        before = step;
        points[i] = {(i + (seed[8 + i] / 255.0 - 0.5) * 0.4) / 8.0, step * 2 / 7.0 - 1};
    }
    return points;
}

QVariantList seamList(View key)
{
    QVariantList list;
    for (const SeamPoint &point : seamOf(key)) {
        list += point.along;
        list += point.across;
    }
    return list;
}

}  // namespace symbolon
