package app.zoyi.scope.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sin

/** Curve through raw samples: sin(x)/x under a Lanczos window, as an oscilloscope draws it. */
object Curve {
    private const val LOBES = 8
    private const val STEPS = 256
    private val table = DoubleArray(LOBES * STEPS + 2) { i ->
        val x = PI * i / STEPS
        if (i == 0) 1.0 else if (i >= LOBES * STEPS) 0.0 else sin(x) / x * sin(x / LOBES) / (x / LOBES)
    }

    /** Value at the fractional sample [u], normalized so the ends of the data do not droop. */
    fun at(v: FloatArray, u: Double): Double {
        val from = maxOf(0, ceil(u - LOBES).toInt())
        val to = minOf(v.size - 1, floor(u + LOBES).toInt())
        var sum = 0.0
        var weights = 0.0
        for (k in from..to) {
            val d = abs(u - k) * STEPS
            val i = d.toInt()
            val w = table[i] + (table[minOf(i + 1, table.size - 1)] - table[i]) * (d - i)
            sum += v[k] * w
            weights += w
        }
        return if (abs(weights) > 1e-6) sum / weights else 0.0
    }

    /**
     * Time between the trigger as the meter placed it (a whole sample, t = 0) and where the curve really
     * crosses [level]. Subtracting it stops the trace from jittering by a sample. 0 when there is no crossing.
     */
    fun triggerError(t: Trace, level: Double, rising: Boolean): Double {
        if (t.high != null || t.size < 4 || !level.isFinite()) return 0.0
        val zero = -t.t0 / t.dt
        val base = floor(zero).toInt()
        var best = Double.NaN
        for (i in maxOf(0, base - 2)..minOf(t.size - 2, base + 2)) {
            val a = t.low[i]
            val b = t.low[i + 1]
            if (if (rising) !(a < level && b >= level) else !(a > level && b <= level)) continue
            var low = i.toDouble()
            var high = i + 1.0
            repeat(16) {
                val middle = (low + high) / 2
                val before = at(t.low, middle).let { if (rising) it < level else it > level }
                if (before) low = middle else high = middle
            }
            val cross = (low + high) / 2
            if (best.isNaN() || abs(cross - zero) < abs(best - zero)) best = cross
        }
        val error = (best - zero) * t.dt
        return if (error.isNaN() || abs(error) > 1.5 * t.dt) 0.0 else error
    }
}
