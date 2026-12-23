#pragma once
// One entry point for every protocol, without JNI so it can be tested on a PC.
#include "third_party/decoders.h"
#include <cmath>

namespace app {

// Same order as Protocol in Decoder.kt.
enum Protocol { Uart, Rs232, Rs485, I2c, Spi, Can, Lin, Dmx, Modbus, OneWire, Mdio, Ws2812, Ir, Crsf, Sbus, Dshot, Mavlink, Pwm, ProtocolCount };

struct Input {
    std::vector<float> volts;
    float threshold = NAN; // NaN: halfway between the two levels of the signal
    bool invert = false;
};

// Options by position; a missing one keeps the decoder's default. See Decoder.kt.
struct Options {
    const double *values = nullptr;
    size_t count = 0;
    double at(size_t i, double fallback) const { return i < count ? values[i] : fallback; }
};

// Fills in the thresholds used. False for an unknown protocol or a missing input.
bool decode(int protocol, std::vector<Input> &inputs, double dt, double t0, const Options &options, dec::Result &out);

} // namespace app
