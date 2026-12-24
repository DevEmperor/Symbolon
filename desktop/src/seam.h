// The line along which the token of a pair has been broken. PC and phone calculate the same one from the key they share, so
// every pair has its own. It says nothing about the key. The same rule and the same test cases (design/seam-cases.json) hold
// for the phone.
#pragma once

#include "crypto.h"

#include <QVariantList>

#include <array>

namespace symbolon {

struct SeamPoint {
    double along;   // 0 … 1
    double across;  // −1 … 1
};

std::array<SeamPoint, 9> seamOf(View key);
// For QML: along, across, along, across …
QVariantList seamList(View key);

}  // namespace symbolon
