#pragma once
// CRSF, SBUS, DShot and MAVLink through OpenOSC's decoders, and the measurement of pulses (PWM, servo).
#include "third_party/decode.h"

namespace app {
void decodeCrsf(const dec::Line &line, double dt, double baud, dec::Result &out);
void decodeSbus(const dec::Line &line, double dt, dec::Result &out);
void decodeDshot(const dec::Line &line, double dt, bool bidirectional, dec::Result &out);
void decodeMavlink(const dec::Line &line, double dt, double baud, dec::Result &out);
// One event a period, from a rising edge to the next.
void decodePwm(const dec::Line &line, double dt, dec::Result &out);
} // namespace app
