package app.zoyi.scope.core

/** Order and default inputs of third_party/decode_*. The order is that of decoder.hpp. */
enum class Protocol(val title: String, val lines: List<String>, val options: List<Option>, val difference: Boolean = false,
                    val threshold: Double? = null, val inverted: Boolean = false) {
    Uart("UART", listOf("RX"), uart(115200.0, 0.0)),
    Rs232("RS-232", listOf("RX"), uart(9600.0, 0.0), threshold = 0.0, inverted = true),
    Rs485("RS-485", listOf("A−B"), uart(9600.0, 0.0), difference = true, threshold = 0.0),
    I2c("I²C", listOf("SCL", "SDA"), emptyList()),
    Spi("SPI", listOf("CLK", "DATA"), listOf(Option("Modo", 0.0, listOf("0", "1", "2", "3")), Option("Bits por palavra", 8.0),
        Option("Ordem", 1.0, listOf("LSB primeiro", "MSB primeiro")), Option("Pausa entre palavras, µs (0: automática)", 0.0))),
    Can("CAN / CAN FD", listOf("RXD"), listOf(Option("Taxa, bit/s", 500000.0), Option("Ponto de amostra, %", 87.5),
        Option("Taxa FD, bit/s", 2000000.0), Option("Ponto de amostra FD, %", 75.0))),
    Lin("LIN", listOf("LIN"), listOf(Option("Taxa, bit/s", 19200.0), Option("Checksum", 0.0, listOf("Automático", "Clássico (1.x)", "Estendido (2.x)")))),
    Dmx("DMX512", listOf("A−B"), listOf(Option("Conferir tempos", 1.0, listOf("Não", "Sim"))), difference = true, threshold = 0.0),
    Modbus("Modbus RTU", listOf("A−B"), listOf(Option("Taxa, bit/s", 19200.0), Option("Paridade", 1.0, parity), Option("Bits de parada", 1.0),
        Option("Tolerância do relógio, %", 0.0)), difference = true, threshold = 0.0),
    OneWire("1-Wire", listOf("DQ"), emptyList()),
    Mdio("MDIO", listOf("MDC", "MDIO"), listOf(Option("Margem na borda, amostras", 0.0))),
    Ws2812("WS2812", listOf("DIN"), listOf(Option("Tipo", 0.0, listOf("WS2812 / WS2812B", "WS2812B-V5")))),
    Ir("Infravermelho", listOf("OUT"), emptyList()),
    Crsf("CRSF / ELRS", listOf("Sinal"), listOf(Option("Taxa, bit/s", 420000.0))),
    Sbus("SBUS", listOf("Sinal"), emptyList(), inverted = true),
    Dshot("DShot", listOf("Sinal"), listOf(Option("Modo", 0.0, listOf("Normal", "Bidirecional")))),
    Mavlink("MAVLink", listOf("RX"), listOf(Option("Taxa, bit/s", 57600.0))),
    Pwm("PWM / servo", listOf("Sinal"), emptyList());

    class Option(val label: String, val value: Double, val choices: List<String> = emptyList())
}

private val parity = listOf("Nenhuma", "Par", "Ímpar", "Marca", "Espaço")
private fun uart(baud: Double, parityIndex: Double) = listOf(
    Protocol.Option("Taxa, bit/s", baud), Protocol.Option("Bits de dados", 8.0), Protocol.Option("Paridade", parityIndex, parity),
    Protocol.Option("Bits de parada", 1.0), Protocol.Option("Ordem", 0.0, listOf("LSB primeiro", "MSB primeiro")))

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
