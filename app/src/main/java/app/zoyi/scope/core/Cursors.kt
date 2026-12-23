package app.zoyi.scope.core

import kotlin.math.abs

enum class Cursor(val isTime: Boolean, val label: String) { TimeA(true, "A"), TimeB(true, "B"), LevelA(false, "A"), LevelB(false, "B") }

/** Two time cursors and two level cursors, kept in seconds and volts so they stay on the signal when the scales change. */
data class Cursors(
    val time: Boolean = false, val level: Boolean = false,
    val tA: Double = 0.0, val tB: Double = 0.0, val vA: Double = 0.0, val vB: Double = 0.0,
    val channel: Int = 1, val selected: Cursor? = null, val snap: Boolean = false,
) {
    val active get() = time || level
    val dt get() = tB - tA
    val dv get() = vB - vA
    val frequency get() = if (dt == 0.0) Double.NaN else 1 / abs(dt)

    operator fun get(c: Cursor) = when (c) { Cursor.TimeA -> tA; Cursor.TimeB -> tB; Cursor.LevelA -> vA; Cursor.LevelB -> vB }
    fun with(c: Cursor, v: Double) = when (c) {
        Cursor.TimeA -> copy(tA = v); Cursor.TimeB -> copy(tB = v); Cursor.LevelA -> copy(vA = v); Cursor.LevelB -> copy(vB = v)
    }

    /** Both cursors of a kind keep their distance. */
    fun movedTogether(isTime: Boolean, by: Double) = if (isTime) copy(tA = tA + by, tB = tB + by) else copy(vA = vA + by, vB = vB + by)

    fun placedTime(center: Double, span: Double) = copy(time = true, tA = center - 0.2 * span, tB = center + 0.2 * span)
    fun placedLevel(c: ChannelState) = copy(level = true, vA = 2 * c.scale - c.offset, vB = -2 * c.scale - c.offset)

    companion object {
        /** The value to stop at near [value], or [value] itself when nothing is within [reach]. */
        fun snapped(value: Double, reach: Double, targets: List<Double>): Double =
            targets.minByOrNull { abs(it - value) }?.takeIf { abs(it - value) <= reach } ?: value

        /** Where the trace crosses the middle of its swing, between [from] and [to]. */
        fun crossings(t: Trace, from: Double, to: Double): List<Double> {
            fun v(i: Int) = if (t.high == null) t.low[i].toDouble() else (t.low[i] + t.high[i]) / 2.0
            var min = Double.MAX_VALUE
            var max = -Double.MAX_VALUE
            for (i in 0 until t.size) { min = minOf(min, v(i)); max = maxOf(max, v(i)) }
            if (max - min < 3 * t.voltsPerCode) return emptyList()
            val middle = (min + max) / 2
            val out = ArrayList<Double>()
            for (i in t.at(from).coerceIn(0, t.size - 1) until t.at(to).coerceIn(0, t.size - 1)) {
                val a = v(i)
                val b = v(i + 1)
                if ((a < middle) != (b < middle)) out += t.t0 + (i + (middle - a) / (b - a)) * t.dt
            }
            return out
        }

        fun levels(m: Measures?): List<Double> =
            listOf(0.0) + listOf(Reading.Top, Reading.Base, Reading.Max, Reading.Min, Reading.Mean).mapNotNull { m?.get(it) }
    }
}
