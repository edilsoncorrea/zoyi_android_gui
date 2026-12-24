package app.zoyi.scope.core

import app.zoyi.scope.R

/** Order and default inputs of third_party/decode_*. The order is that of decoder.hpp. */
enum class Protocol(val title: Say, val lines: List<Say>, val options: List<Option>, val difference: Boolean = false,
                    val threshold: Double? = null, val inverted: Boolean = false) {
    Uart(plain("UART"), listOf(plain("RX")), uart(115200.0, 0.0)),
    Rs232(plain("RS-232"), listOf(plain("RX")), uart(9600.0, 0.0), threshold = 0.0, inverted = true),
    Rs485(plain("RS-485"), listOf(plain("A−B")), uart(9600.0, 0.0), difference = true, threshold = 0.0),
    I2c(plain("I²C"), listOf(plain("SCL"), plain("SDA")), emptyList()),
    Spi(plain("SPI"), listOf(plain("CLK"), plain("DATA")), listOf(Option(say(R.string.opt_mode), 0.0, listOf(plain("0"), plain("1"), plain("2"), plain("3"))), Option(say(R.string.opt_word_bits), 8.0),
        Option(say(R.string.opt_order), 1.0, listOf(say(R.string.lsb_first), say(R.string.msb_first))), Option(say(R.string.opt_word_gap), 0.0))),
    Can(plain("CAN / CAN FD"), listOf(plain("RXD")), listOf(Option(say(R.string.opt_rate), 500000.0), Option(say(R.string.opt_sample_point), 87.5),
        Option(say(R.string.opt_fd_rate), 2000000.0), Option(say(R.string.opt_fd_sample_point), 75.0))),
    Lin(plain("LIN"), listOf(plain("LIN")), listOf(Option(say(R.string.opt_rate), 19200.0), Option(say(R.string.opt_checksum), 0.0, listOf(say(R.string.automatic), say(R.string.lin_classic), say(R.string.lin_enhanced))))),
    Dmx(plain("DMX512"), listOf(plain("A−B")), listOf(Option(say(R.string.opt_check_timing), 1.0, listOf(say(R.string.no), say(R.string.yes)))), difference = true, threshold = 0.0),
    Modbus(plain("Modbus RTU"), listOf(plain("A−B")), listOf(Option(say(R.string.opt_rate), 19200.0), Option(say(R.string.opt_parity), 1.0, parity), Option(say(R.string.opt_stop_bits), 1.0),
        Option(say(R.string.opt_clock_tolerance), 0.0)), difference = true, threshold = 0.0),
    OneWire(plain("1-Wire"), listOf(plain("DQ")), emptyList()),
    Mdio(plain("MDIO"), listOf(plain("MDC"), plain("MDIO")), listOf(Option(say(R.string.opt_edge_margin), 0.0))),
    Ws2812(plain("WS2812"), listOf(plain("DIN")), listOf(Option(say(R.string.opt_type), 0.0, listOf(plain("WS2812 / WS2812B"), plain("WS2812B-V5"))))),
    Ir(say(R.string.infrared), listOf(plain("OUT")), emptyList()),
    Crsf(plain("CRSF / ELRS"), listOf(say(R.string.line_signal)), listOf(Option(say(R.string.opt_rate), 420000.0))),
    Sbus(plain("SBUS"), listOf(say(R.string.line_signal)), emptyList(), inverted = true),
    Dshot(plain("DShot"), listOf(say(R.string.line_signal)), listOf(Option(say(R.string.opt_mode), 0.0, listOf(plain("Normal"), say(R.string.bidirectional))))),
    Mavlink(plain("MAVLink"), listOf(plain("RX")), listOf(Option(say(R.string.opt_rate), 57600.0))),
    Pwm(plain("PWM / servo"), listOf(say(R.string.line_signal)), emptyList());

    class Option(val label: Say, val value: Double, val choices: List<Say> = emptyList())
}

private val parity = listOf(say(R.string.parity_none), say(R.string.parity_even), say(R.string.parity_odd), say(R.string.parity_mark), say(R.string.parity_space))
private fun uart(baud: Double, parityIndex: Double) = listOf(
    Protocol.Option(say(R.string.opt_rate), baud), Protocol.Option(say(R.string.opt_data_bits), 8.0), Protocol.Option(say(R.string.opt_parity), parityIndex, parity),
    Protocol.Option(say(R.string.opt_stop_bits), 1.0), Protocol.Option(say(R.string.opt_order), 0.0, listOf(say(R.string.lsb_first), say(R.string.msb_first))))

class Event(val start: Double, val end: Double, val error: Boolean, val type: String, val data: String, val label: String)
class Decoded(val protocol: Protocol, val channel: Int, val events: List<Event>, val notes: List<String>, val thresholds: FloatArray, val points: Int, val rate: Double)

object Decoder {
    /** Source of a line: 1, 2 or 0 for channel 1 minus channel 2. */
    fun run(protocol: Protocol, record: Frame, sources: List<Int>, thresholds: List<Double?>, inverts: List<Boolean>, options: List<Double>): Decoded? {
        fun volts(source: Int): FloatArray? = if (source == 0) {
            val a = record.trace(1) ?: return null
            val b = record.trace(2) ?: return null
            FloatArray(minOf(a.size, b.size)) { a.low[it] - b.low[it] }
        } else record.trace(source)?.low
        val inputs = sources.map { volts(it) ?: return null }
        val any = record.traces.first()
        val out = decode(protocol.ordinal, inputs[0], inputs.getOrNull(1), any.dt, any.t0,
            FloatArray(2) { thresholds.getOrNull(it)?.toFloat() ?: Float.NaN }, BooleanArray(2) { inverts.getOrNull(it) ?: false },
            options.toDoubleArray()) ?: return null
        val spans = out[0] as LongArray
        val flags = out[1] as IntArray
        @Suppress("UNCHECKED_CAST") val texts = out[2] as Array<String>
        @Suppress("UNCHECKED_CAST") val notes = out[3] as Array<String>
        return Decoded(protocol, if (sources[0] == 2) 2 else 1, flags.indices.map { i ->
            Event(any.t0 + spans[2 * i] * any.dt, any.t0 + spans[2 * i + 1] * any.dt, flags[i] != 0, texts[3 * i], texts[3 * i + 1], texts[3 * i + 2])
        }, notes.toList(), out[4] as FloatArray, inputs[0].size, 1 / any.dt)
    }

    private external fun decode(protocol: Int, first: FloatArray, second: FloatArray?, dt: Double, t0: Double, thresholds: FloatArray,
                                inverts: BooleanArray, options: DoubleArray): Array<Any>?

    init { System.loadLibrary("zoyi") }
}
