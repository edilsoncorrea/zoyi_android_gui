package app.zoyi.scope.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** ADC codes per vertical division, as the meter reports them. */
const val CODES_PER_DIV = 80.0 / 3.0
const val DIVISIONS_X = 10
const val DIVISIONS_Y = 8

/** SYST:CAP? — what this firmware offers. Unknown keys are ignored. */
data class Caps(
    val known: Boolean = false,
    val model: String = "",
    val firmware: String = "",
    val channels: Int = 1,
    val generator: String = "",
    val data: Set<String> = emptySet(),
) {
    val view get() = "VIEW" in data
    val envelope get() = "ENV" in data
    val measure get() = "MEAS" in data

    companion object {
        fun parse(answer: String): Caps {
            if ('=' !in answer) return Caps()
            val keys = answer.split(',').filter { '=' in it }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            return Caps(
                known = true,
                model = keys["MODEL"].orEmpty(),
                firmware = keys["FW"].orEmpty(),
                channels = if (keys["CHAN"] == "1") 1 else 2,
                generator = keys["GEN"].orEmpty(),
                data = keys["DATA"].orEmpty().split(';').filter { it.isNotEmpty() }.toSet(),
            )
        }
    }
}

data class ChannelState(
    val on: Boolean = false,
    val scale: Double = 1.0,   // V/div with the probe factor
    val offset: Double = 0.0,  // V
    val coupling: String = "DC",
    val probe: Double = 1.0,
)

data class TriggerState(
    val source: Int = 1,
    val slope: String = "POS",
    val level: Double = 0.0,
    val sweep: String = "AUTO",
    val noiseReject: Boolean = false,
    val mode: String = "EDGE",
)

data class ScopeState(
    val channels: List<ChannelState> = listOf(ChannelState(on = true), ChannelState()),
    val trigger: TriggerState = TriggerState(),
    val timebase: Double = 1e-3,   // s/div
    val position: Double = 50.0,   // trigger position, % of the screen
    val running: Boolean = true,
    val status: String = "",
    val roll: Boolean = true,      // roll allowed at 200 ms/div and slower
    val sampleRate: Double = 0.0,
    val memory: Int = 0,
    val counter: Double = Double.NaN,
) {
    val screen get() = DIVISIONS_X * timebase
    val rolling get() = running && roll && trigger.sweep == "AUTO" && timebase >= 0.2 * (1 - 1e-6)
    /** Time at the middle of the screen, from the trigger. */
    val center get() = (0.5 - position / 100) * screen
}

/** One channel of a block. Point i is at t0 + i*dt. With [high] each point is the min and max of its bucket. */
class Trace(
    val channel: Int, val low: FloatArray, val high: FloatArray?, val dt: Double, val t0: Double,
    val voltsPerCode: Double, val zeroCode: Double,
) {
    val size get() = low.size
    val end get() = t0 + (size - 1) * dt
    val scale get() = voltsPerCode * CODES_PER_DIV
    val offset get() = zeroCode * voltsPerCode
    fun shifted(by: Double) = Trace(channel, low, high, dt, t0 + by, voltsPerCode, zeroCode)
    fun at(t: Double): Int = ((t - t0) / dt).roundToInt()
}

class Frame(
    val sequence: Long, val traces: List<Trace>,
    val timebase: Double = 0.0, val center: Double = 0.0, val running: Boolean = true, val rolling: Boolean = false,
    val recordStart: Double = 0.0, val recordStep: Double = 0.0, val recordSize: Int = 0,
) {
    fun trace(channel: Int) = traces.firstOrNull { it.channel == channel }
    val recordEnd get() = recordStart + (recordSize - 1).coerceAtLeast(0) * recordStep

    companion object {
        /** "seq,n\n", n lines "CHANx,<preamble>\n", then the bytes of each channel. Null when malformed. */
        fun parse(block: ByteArray): Frame? {
            var at = 0
            fun line(): String? {
                var end = at
                while (end < block.size && block[end] != '\n'.code.toByte()) end++
                if (end == block.size) return null
                return String(block, at, end - at, Charsets.US_ASCII).trim().also { at = end + 1 }
            }
            val first = line()?.split(',') ?: return null
            val sequence = first.getOrNull(0)?.toLongOrNull() ?: return null
            val count = first.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..2 } ?: return null
            val heads = List(count) {
                line()?.split(',')?.takeIf { f -> f.size >= 11 && f[0].startsWith("CHAN") } ?: return null
            }
            val traces = heads.map { f ->
                val channel = f[0].drop(4).toIntOrNull() ?: return null
                val type = f[2].toIntOrNull() ?: return null
                val points = f[3].toIntOrNull() ?: return null
                val dt = f[5].toDoubleOrNull() ?: return null
                val t0 = f[6].toDoubleOrNull() ?: return null
                val gain = f[8].toDoubleOrNull() ?: return null
                val zero = f[9].toDoubleOrNull() ?: return null
                val reference = f[10].toDoubleOrNull() ?: return null
                val width = if (type == 1) 2 else if (type == 2) 4 else 1
                if (points <= 0 || dt <= 0 || gain <= 0 || points.toLong() * width > block.size - at) return null
                val start = at
                at += points * width
                fun volts(offset: Int) = FloatArray(points) { i ->
                    (((block[start + i * width + offset].toInt() and 255) - zero - reference) * gain).toFloat()
                }
                Trace(channel, volts(0), if (width > 1) volts(1) else null, dt, t0, gain, zero)
            }
            return Frame(sequence, traces)
        }
    }
}

/** Steps 1-2-5 of the meter's controls. */
object Steps {
    val timebases = ladder(-8, 1, 10e-9, 20.0)
    fun volts(probe: Double) = ladder(-3, 1, 10e-3, 10.0).map { it * probe }

    private fun ladder(from: Int, to: Int, low: Double, high: Double) =
        (from..to).flatMap { e -> listOf(1.0, 2.0, 5.0).map { it * 10.0.pow(e) } }
            .filter { it > low * 0.99 && it < high * 1.01 }

    /** The step [by] places from the one nearest to [value]. */
    fun move(list: List<Double>, value: Double, by: Int): Double {
        val at = list.indices.minByOrNull { abs(kotlin.math.ln(list[it] / value)) } ?: return value
        return list[(at + by).coerceIn(list.indices)]
    }
}
