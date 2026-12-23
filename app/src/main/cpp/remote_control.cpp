#include "remote_control.hpp"
#include "openosc/decode/protocols/crsf.hpp"
#include "openosc/decode/protocols/dshot.hpp"
#include "openosc/decode/protocols/mavlink.hpp"
#include "openosc/decode/protocols/sbus.hpp"
#include <algorithm>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <memory>

namespace app {
namespace {
namespace oo = openosc::decoding;
namespace op = openosc::decoding::protocols;

std::string format(const char *f, ...) {
    char text[160];
    va_list args;
    va_start(args, f);
    std::vsnprintf(text, sizeof text, f, args);
    va_end(args);
    return text;
}

openosc::Rational rateOf(double dt) {
    const double fs = 1 / dt; // a slow Roll record has a rate below 1 S/s: then as a fraction
    if (fs >= 1000) return {uint32_t(std::lround(std::min(fs, 4e9))), 1};
    return {uint32_t(std::lround(fs * 1000)), 1000};
}

uint16_t flagsOf(uint16_t f) {
    uint16_t to = 0;
    if (f & op::ParityError) to |= dec::ParityError;
    if (f & op::Framing) to |= dec::FramingError;
    if (f & op::CheckFailed) to |= dec::CheckError;
    if (f & op::NotChecked) to |= dec::NotChecked;
    if (f & op::Note) to |= dec::Note;
    if (f & (oo::DecodeEvent::Open | oo::DecodeEvent::Cut)) to |= dec::Partial;
    return to;
}

// Runs one of OpenOSC's machines over the line and takes its events, a long frame in one piece.
template <class Decoder, class Options>
void run(const dec::Line &line, double dt, const Options &options, oo::Protocol protocol, double bitSeconds, dec::Result &out) {
    if (bitSeconds > 0 && !dec::checkRate(bitSeconds / dt, op::MinPointsPerBit, 2, out)) return;
    const auto decoder = std::make_unique<Decoder>();
    if (!decoder->configure(options, rateOf(dt))) { out.notes.push_back("A base de tempo não serve para esta taxa."); return; }
    const auto set = std::make_unique<oo::ResultSet>();
    set->reset({}, 0, protocol);
    set->samplesPerSecond = rateOf(dt);
    decoder->start(*set, line.initial);
    std::vector<oo::Transition> edges;
    edges.reserve(line.edges.size());
    for (const dec::Edge &e : line.edges) edges.push_back({uint32_t(e.at), uint8_t(e.high), 0});
    if (!edges.empty()) decoder->feed(edges.data(), unsigned(edges.size()), *set);
    decoder->finish(uint32_t(line.samples), *set);
    for (unsigned i = 0; i < set->count(); ++i) {
        const oo::DecodeEvent &e = set->event(i);
        const size_t bytes = size_t(e.count) * op::elementBytes(e.format);
        const uint8_t *data = bytes ? set->pool(e.payload) : nullptr;
        if (i && op::continuesGroup(set->event(i - 1), e) && !out.events.empty()) {
            dec::Event &whole = out.events.back(); // its bytes are the last of the pool
            if (data) { out.bytes.insert(out.bytes.end(), data, data + bytes); whole.count += uint32_t(bytes); }
            whole.end = e.last;
            whole.flags |= flagsOf(e.flags);
            continue;
        }
        dec::Event to;
        to.start = e.first;
        to.end = std::max(e.last, e.first + 1);
        to.kind = e.kind;
        to.flags = flagsOf(e.flags);
        to.value = e.field;
        to.aux = e.aux;
        if (data) out.setPayload(to, data, bytes);
        out.events.push_back(to);
    }
    if (set->lost() || decoder->dropped()) out.notes.push_back("Eventos demais: só os primeiros aparecem. Use menos amostras.");
}

std::string withFlags(std::string data, const dec::Event &e) {
    const std::string flags = dec::flagText(e.flags);
    return flags.empty() ? data : data + "  " + flags;
}
unsigned word(const uint8_t *p) { return p[0] | p[1] << 8; }       // SBUS channels, as OpenOSC stores them
unsigned big(const uint8_t *p, int n) { unsigned v = 0; while (n--) v = v << 8 | *p++; return v; } // CRSF numbers
int micros(unsigned channel) { return int(std::lround((int(channel) - 992) * 5 / 8.0)) + 1500; }

oo::DecodeEvent original(const dec::Event &e) {
    oo::DecodeEvent o;
    o.field = e.value;
    o.aux = e.aux;
    return o;
}

dec::Text crsfText(const dec::Result &r, const dec::Event &e) {
    const uint8_t *p = r.payload(e);
    if (e.kind != op::CrsfFrame) return {"Trecho", withFlags(dec::hexBytes(p, e.count), e), "?"};
    const unsigned type = e.value & 0xFF, address = e.value >> 8 & 0xFF;
    const char *name = op::CrsfDecoder::typeName(type);
    std::string data;
    if (type == 0x16 && e.count == 22) {
        uint16_t channels[16];
        op::SbusDecoder::unpack(p, channels); // the same packing: 16 channels of 11 bits
        for (unsigned c : channels) data += format("%d ", micros(c));
        data += "µs";
    } else if (type == 0x08 && e.count == 8) {
        data = format("%.1f V  %.1f A  %u mAh  %u %%", big(p, 2) / 10.0, big(p + 2, 2) / 10.0, big(p + 4, 3), p[7]);
    } else if (type == 0x14 && e.count == 10) {
        data = format("subida: -%u dBm, LQ %u %%, SNR %d dB  descida: -%u dBm, LQ %u %%, SNR %d dB", std::min(p[0], p[1]), p[2], int8_t(p[3]), p[7], p[8], int8_t(p[9]));
    } else data = dec::hexBytes(p, e.count);
    const char *to = op::CrsfDecoder::addressName(address);
    return {name ? name : dec::hex(type, 8), withFlags(data + "  [" + (to ? to : dec::hex(address, 8)) + "]", e), name ? name : dec::hex(type, 8)};
}

dec::Text sbusText(const dec::Result &r, const dec::Event &e) {
    const uint8_t *p = r.payload(e);
    if (e.kind != op::SbusFrame) return {"Trecho", withFlags(dec::hexBytes(p, e.count), e), "?"};
    std::string data;
    for (unsigned i = 0; i + 1 < e.count; i += 2) data += format("%u ", word(p + i));
    if (e.value & op::SbusDecoder::Ch17) data += " CH17";
    if (e.value & op::SbusDecoder::Ch18) data += " CH18";
    if (e.value & op::SbusDecoder::FrameLost) data += " quadro perdido";
    if (e.value & op::SbusDecoder::Failsafe) data += " FAILSAFE";
    return {"Quadro", withFlags(data, e), e.value & op::SbusDecoder::Failsafe ? "FAILSAFE" : "SBUS"};
}

dec::Text dshotText(const dec::Result &, const dec::Event &e) {
    using D = op::DshotDecoder;
    const oo::DecodeEvent o = original(e);
    if (e.kind == op::DshotFrame) {
        const unsigned v = D::throttle(o);
        std::string data = v == 0 ? "desarmado" : v < 48 ? format("comando %u", v) : format("%u  (%.1f %%)", v, (v - 48) * 100.0 / 1999);
        if (D::telemetry(o)) data += "  pede telemetria";
        return {v && v < 48 ? "Comando" : "Acelerador", withFlags(data, e), format("%u", v)};
    }
    if (e.kind != op::DshotTelemetry) return {"Trecho", withFlags("", e), "?"};
    if (e.flags & dec::CheckError) return {"Resposta", withFlags("", e), "?"};
    if (D::extended(o)) {
        const unsigned v = D::edtValue(o);
        switch (D::edtType(o)) {
        case D::EdtTemperature: return {"Telemetria", withFlags(format("%u °C", v), e), format("%u°C", v)};
        case D::EdtVoltage: return {"Telemetria", withFlags(format("%.2f V", v / 4.0), e), format("%.1fV", v / 4.0)};
        case D::EdtCurrent: return {"Telemetria", withFlags(format("%u A", v), e), format("%uA", v)};
        default: return {"Telemetria", withFlags(format("tipo %u: %u", D::edtType(o), v), e), format("%u", v)};
        }
    }
    const unsigned period = D::periodMicros(o);
    if ((e.flags & dec::Note) || !period) return {"Resposta", "motor parado", "0"};
    return {"Resposta", withFlags(format("%.0f eRPM", 60e6 / period), e), format("%.0f", 60e6 / period)};
}

dec::Text mavlinkText(const dec::Result &r, const dec::Event &e) {
    using M = op::MavlinkDecoder;
    const uint8_t *p = r.payload(e);
    if (e.kind != op::MavlinkFrame) return {"Trecho", withFlags(dec::hexBytes(p, e.count), e), "?"};
    const oo::DecodeEvent o = original(e);
    const char *name = M::messageName(M::messageId(o));
    const std::string title = name ? name : format("ID %u", M::messageId(o));
    return {title, withFlags(format("v%d sis %u comp %u seq %u: ", M::v2(o) ? 2 : 1, M::sysId(o), M::compId(o), M::sequence(o)) + dec::hexBytes(p, e.count), e), title};
}

// value: high time, aux: period, both in samples; the text needs the time of one.
dec::Text pwmText(const dec::Result &r, const dec::Event &e) {
    const double high = e.value * r.dt, period = e.aux * r.dt;
    const auto time = [](double s) { return s < 1e-6 ? format("%.0f ns", s * 1e9) : s < 1e-3 ? format("%.2f µs", s * 1e6) : s < 1 ? format("%.3f ms", s * 1e3) : format("%.3f s", s); };
    std::string data = time(high) + " de " + time(period) + format("  duty %.2f %%", 100 * high / period);
    if (high > 0.4e-3 && high < 2.6e-3 && period > 2e-3 && period < 30e-3) data += format("  servo %.0f %%", (high * 1e3 - 1) * 100);
    return {"Pulso", data, time(high)};
}

} // namespace

void decodeCrsf(const dec::Line &line, double dt, double baud, dec::Result &out) {
    out.protocol = "CRSF";
    out.text = crsfText;
    op::CrsfOptions o;
    o.baud = uint32_t(std::lround(std::max(1.0, baud)));
    run<op::CrsfDecoder>(line, dt, o, oo::Protocol::Crsf, 1.0 / o.baud, out);
}

void decodeSbus(const dec::Line &line, double dt, dec::Result &out) {
    out.protocol = "SBUS";
    out.text = sbusText;
    op::SbusOptions o;
    o.inverted = false; // the line comes already inverted, as the app's switch says
    run<op::SbusDecoder>(line, dt, o, oo::Protocol::Sbus, 1.0 / o.baud, out);
}

void decodeDshot(const dec::Line &line, double dt, bool bidirectional, dec::Result &out) {
    out.protocol = "DShot";
    out.text = dshotText;
    op::DshotOptions o;
    o.bidirectional = bidirectional;
    run<op::DshotDecoder>(line, dt, o, oo::Protocol::Dshot, 0, out);
    if (!out.events.empty() && std::all_of(out.events.begin(), out.events.end(), [](const dec::Event &e) { return e.kind == op::DshotFragment; }))
        out.notes.push_back("Nenhum quadro inteiro: confira o modo, a base de tempo e o limiar.");
}

void decodeMavlink(const dec::Line &line, double dt, double baud, dec::Result &out) {
    out.protocol = "MAVLink";
    out.text = mavlinkText;
    op::MavlinkOptions o;
    o.baud = uint32_t(std::lround(std::max(1.0, baud)));
    run<op::MavlinkDecoder>(line, dt, o, oo::Protocol::Mavlink, 1.0 / o.baud, out);
}

void decodePwm(const dec::Line &line, double dt, dec::Result &out) {
    constexpr size_t kMost = 20000;
    out.protocol = "PWM";
    out.text = pwmText;
    double sum = 0, least = 1e300, most = 0, periods = 0;
    size_t n = 0;
    for (size_t i = 0; i + 2 < line.edges.size(); ++i) {
        if (!line.edges[i].high) continue;
        const int64_t rise = line.edges[i].at, fall = line.edges[i + 1].at, next = line.edges[i + 2].at;
        const double high = double(fall - rise) * dt;
        ++n;
        sum += high;
        periods += double(next - rise) * dt;
        least = std::min(least, high);
        most = std::max(most, high);
        if (out.events.size() >= kMost) continue;
        dec::Event e;
        e.start = rise;
        e.end = next;
        e.value = uint32_t(fall - rise);
        e.aux = uint32_t(next - rise);
        out.events.push_back(e);
    }
    if (!n) { out.notes.push_back("Nenhum período inteiro na captura: aumente a base de tempo."); return; }
    out.notes.push_back(format("%zu períodos, %.6g Hz, duty médio %.2f %%, largura de %.6g a %.6g µs", n, n / periods, 100 * sum / periods, least * 1e6, most * 1e6));
    if (sum / double(n) < 10 * dt) out.notes.push_back("Poucas amostras por pulso: diminua a base de tempo para medir melhor.");
    if (n > kMost) out.notes.push_back("Só os primeiros 20000 pulsos aparecem na lista.");
}

} // namespace app
