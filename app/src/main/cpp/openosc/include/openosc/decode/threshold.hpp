#pragma once
// Reduced for zoyi_android_gui from OpenOSC's data/status.hpp and decode/threshold.hpp: only what the
// protocol state machines use. The app finds the transitions itself (dec::digitize).
#include <cstdint>

namespace openosc {
struct Rational {
    uint32_t numerator = 0, denominator = 1;
    bool valid() const { return numerator && denominator; }
    double value() const { return denominator ? double(numerator) / denominator : 0; }
};
namespace decoding {
struct Transition {
    uint32_t index = 0;
    uint8_t level = 0, channel = 0;
};
} // namespace decoding
} // namespace openosc
