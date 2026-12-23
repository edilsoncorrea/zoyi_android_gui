#pragma once
// Reduced for zoyi_android_gui from OpenOSC's decode/settings.hpp.
#include <cstdint>

namespace openosc::decoding {
enum class Protocol : uint8_t { Off, Uart, I2c, Spi, Lin, Can, Rs232, Rs485, Dmx512, OneWire, Modbus, Ws2812, Ir, Mdio, Mavlink, Sbus, Crsf, Dshot, Dcf77, Sdi12, Smbus, Swd, Cjtag, I3c, Count };
} // namespace openosc::decoding
