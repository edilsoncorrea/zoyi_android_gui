#include "decoder.hpp"
#include "remote_control.hpp"
#include <algorithm>

namespace app {

bool decode(int protocol, std::vector<Input> &inputs, double dt, double t0, const Options &o, dec::Result &out) {
    const size_t wanted = protocol == I2c || protocol == Spi || protocol == Mdio ? 2 : 1;
    if (protocol < 0 || protocol >= ProtocolCount || inputs.size() < wanted || !(dt > 0)) return false;
    dec::Line lines[2];
    for (size_t i = 0; i < wanted; ++i) {
        Input &in = inputs[i];
        if (in.volts.empty()) return false;
        float low = 0, high = 0;
        dec::levels(in.volts.data(), in.volts.size(), low, high);
        if (std::isnan(in.threshold)) in.threshold = (low + high) / 2;
        const float hysteresis = std::max(0.02f, 0.1f * std::fabs(high - low));
        lines[i] = dec::digitize(in.volts.data(), in.volts.size(), in.threshold, hysteresis, in.invert);
    }
    switch (protocol) {
    case Uart: case Rs232: case Rs485: {
        dec::UartOptions u;
        u.baud = o.at(0, u.baud);
        u.dataBits = int(o.at(1, 8));
        u.parity = dec::Parity(int(o.at(2, 0)));
        u.stopBits = o.at(3, 1);
        u.msbFirst = o.at(4, 0) != 0;
        dec::decodeUart(lines[0], dt, u, out);
        break;
    }
    case I2c: dec::decodeI2c(lines[0], lines[1], dt, out); break;
    case Spi: {
        dec::SpiOptions s;
        s.mode = int(o.at(0, 0));
        s.bits = int(o.at(1, 8));
        s.msbFirst = o.at(2, 1) != 0;
        s.gap = o.at(3, 0) * 1e-6;
        dec::decodeSpi(lines[0], lines[1], dt, s, out);
        break;
    }
    case Can: {
        dec::CanOptions c;
        c.bitrate = o.at(0, c.bitrate);
        c.samplePoint = int(std::lround(o.at(1, 87.5) * 10));
        c.dataBitrate = o.at(2, c.dataBitrate);
        c.dataSamplePoint = int(std::lround(o.at(3, 75) * 10));
        dec::decodeCan(lines[0], dt, c, out);
        break;
    }
    case Lin: {
        dec::LinOptions l;
        l.baud = o.at(0, l.baud);
        const int sum = int(o.at(1, 0));
        l.checksum = sum == 1 ? dec::LinChecksum::Classic : sum == 2 ? dec::LinChecksum::Enhanced : dec::LinChecksum::Auto;
        dec::decodeLin(lines[0], dt, l, out);
        break;
    }
    case Dmx: {
        dec::DmxOptions d;
        d.checkTiming = o.at(0, 1) != 0;
        dec::decodeDmx(lines[0], dt, d, out);
        break;
    }
    case Modbus: {
        dec::ModbusOptions m;
        m.baud = o.at(0, m.baud);
        m.parity = dec::Parity(int(o.at(1, 1)));
        m.stopBits = o.at(2, 1);
        m.clockTolerance = o.at(3, 0) / 100;
        dec::decodeModbus(lines[0], dt, m, out);
        break;
    }
    case OneWire: dec::decodeOneWire(lines[0], dt, out); break;
    case Mdio: {
        dec::MdioOptions m;
        m.window = int(o.at(0, 0));
        dec::decodeMdio(lines[0], lines[1], dt, m, out);
        break;
    }
    case Ws2812: {
        dec::Ws2812Options w;
        if (o.at(0, 0) != 0) w.timing = dec::ws2812::Timing::Ws2812bV5;
        dec::decodeWs2812(lines[0], dt, w, out);
        break;
    }
    case Ir: dec::decodeIr(lines[0], dt, out); break;
    case Crsf: decodeCrsf(lines[0], dt, o.at(0, 420000), out); break;
    case Sbus: decodeSbus(lines[0], dt, out); break;
    case Dshot: decodeDshot(lines[0], dt, o.at(0, 0) != 0, out); break;
    case Mavlink: decodeMavlink(lines[0], dt, o.at(0, 57600), out); break;
    case Pwm: decodePwm(lines[0], dt, out); break;
    }
    out.t0 = t0;
    out.dt = dt;
    return true;
}

} // namespace app
