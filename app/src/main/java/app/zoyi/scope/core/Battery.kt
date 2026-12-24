package app.zoyi.scope.core

import app.zoyi.scope.R
import kotlin.math.roundToInt

enum class PowerSource(val label: Say) { Battery(say(R.string.on_battery)), Charging(say(R.string.charging)), Full(say(R.string.fully_charged)) }

/**
 * The battery, from the log the meter writes while its "Battery log" is on (the published firmware has no command
 * for it). [minutes]: use left; null while on the cable. [measured]: from this discharge, not from a typical cell.
 */
data class Battery(val volts: Double, val percent: Int, val source: PowerSource, val low: Boolean, val minutes: Int?, val measured: Boolean) {
    companion object {
        /** A full charge in OpenOSC's first curve for this meter: 2 h 57 min. Its percent is a share of run time. */
        private const val TYPICAL_FULL_MINUTES = 177.0
        private const val ENOUGH_DROP = 5

        private class Line(val seconds: Long, val volts: Double, val percent: Int, val source: PowerSource, val low: Boolean)

        fun parse(csv: String): Battery? {
            var columns = emptyMap<String, Int>()
            val lines = ArrayList<Line>()
            // A file still growing may end in half a line.
            for (row in csv.substringBeforeLast('\n', "").lineSequence()) {
                val f = row.trim().split(',')
                if (f[0] == "s") { columns = f.withIndex().associate { it.value to it.index }; continue }
                fun at(name: String) = columns[name]?.let(f::getOrNull)?.toLongOrNull()
                val seconds = at("s") ?: continue
                val percent = at("percent")?.toInt()?.takeIf { it in 0..100 } ?: continue
                val volts = (at("shown_mv") ?: continue) / 1000.0
                if (volts <= 0) continue // not measured yet
                // The cable line may stay high with nothing connected; the meter notes when it doubts it.
                val source = when {
                    at("external") != 1L -> PowerSource.Battery
                    at("full") != 1L -> PowerSource.Charging
                    at("pe3_doubted") == 1L -> PowerSource.Battery
                    else -> PowerSource.Full
                }
                lines += Line(seconds, volts, percent, source, at("low") == 1L)
            }
            val last = lines.lastOrNull() ?: return null
            if (last.source != PowerSource.Battery) return Battery(last.volts, last.percent, last.source, last.low, null, false)
            // This discharge: back to the cable, a restart (the seconds start over) or a rise of the level.
            var first = lines.size - 1
            while (first > 0) {
                val before = lines[first - 1]
                if (before.source != PowerSource.Battery || before.seconds > lines[first].seconds || before.percent < lines[first].percent) break
                first--
            }
            val drop = lines[first].percent - last.percent
            val measured = drop >= ENOUGH_DROP
            val full = if (measured) (last.seconds - lines[first].seconds) / 60.0 * 100 / drop else TYPICAL_FULL_MINUTES
            return Battery(last.volts, last.percent, last.source, last.low, (full * last.percent / 100).roundToInt(), measured)
        }

        fun duration(minutes: Int) = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
    }
}

/** Why there is no battery to show. */
enum class BatteryLog { Unsupported, Missing, Waiting, TooBig, Reading }
