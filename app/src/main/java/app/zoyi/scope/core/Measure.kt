package app.zoyi.scope.core

import app.zoyi.scope.R
import kotlin.math.abs
import kotlin.math.sqrt

enum class Reading(val tag: Say, val title: Say, val unit: String) {
    Frequency(plain("f"), say(R.string.gen_frequency), "Hz"), Vpp(plain("Vpp"), say(R.string.rd_vpp), "V"), Rms(plain("RMS"), say(R.string.rd_rms), "V"),
    Period(plain("T"), say(R.string.rd_period), "s"), Mean(say(R.string.rd_mean_tag), say(R.string.rd_mean), "V"), Min(say(R.string.rd_min_tag), say(R.string.rd_min), "V"), Max(say(R.string.rd_max_tag), say(R.string.rd_max), "V"),
    AcRms(say(R.string.rd_ac_tag), say(R.string.rd_ac), "V"), Duty(plain("Duty"), say(R.string.rd_duty), "%"), Pulses(plain("n"), say(R.string.rd_pulses), ""),
    Amplitude(plain("Amp"), say(R.string.rd_amplitude), "V"), Top(say(R.string.rd_top_tag), say(R.string.rd_top), "V"), Base(plain("Base"), say(R.string.rd_base), "V");

    fun format(v: Double?): String = when {
        v == null || !v.isFinite() -> "--"
        this == Pulses -> v.toLong().toString()
        this == Duty -> fixed(v, 1) + " %"
        else -> si(v, unit)
    }
}

class Measures(private val values: Map<Reading, Double>) {
    operator fun get(r: Reading) = values[r]

    companion object {
        /** WAV:MEAS?: f,Vpp,rms,T,mean,min,max,ac,duty,pulses,-,counter,amplitude,top,base,clipped,source. */
        fun parse(answer: String): Measures? {
            val f = answer.split(',')
            if (f.size < 15) return null
            val order = listOf(Reading.Frequency, Reading.Vpp, Reading.Rms, Reading.Period, Reading.Mean, Reading.Min, Reading.Max,
                Reading.AcRms, Reading.Duty, Reading.Pulses, null, null, Reading.Amplitude, Reading.Top, Reading.Base)
            return Measures(order.mapIndexedNotNull { i, r ->
                val v = f[i].trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                if (r != null && v != null) r to v else null
            }.toMap())
        }

        /** The same readings from raw samples [from] until [to]. */
        fun of(t: Trace, from: Int = 0, to: Int = t.size): Measures? {
            val first = from.coerceIn(0, t.size)
            val last = to.coerceIn(first, t.size)
            val n = last - first
            if (n < 2 || t.high != null) return null
            var min = Float.MAX_VALUE
            var max = -Float.MAX_VALUE
            var sum = 0.0
            var squares = 0.0
            for (i in first until last) {
                val v = t.low[i]
                if (v < min) min = v
                if (v > max) max = v
                sum += v
                squares += v.toDouble() * v
            }
            val mean = sum / n
            val out = linkedMapOf(
                Reading.Vpp to (max - min).toDouble(), Reading.Min to min.toDouble(), Reading.Max to max.toDouble(),
                Reading.Mean to mean, Reading.Rms to sqrt(squares / n), Reading.AcRms to sqrt(maxOf(0.0, squares / n - mean * mean)),
            )
            val (base, top) = levels(t, first, last, min, max)
            out[Reading.Top] = top
            out[Reading.Base] = base
            out[Reading.Amplitude] = top - base
            if (max - min >= 4 * t.voltsPerCode) edges(t, first, last, base, top, out)
            return Measures(out)
        }

        /** The level each half of the signal rests at: the middle of a clear peak of the histogram, else the extreme. */
        private fun levels(t: Trace, first: Int, last: Int, min: Float, max: Float): Pair<Double, Double> {
            val span = max - min
            if (span <= 0) return min.toDouble() to max.toDouble()
            val bins = IntArray(64)
            for (i in first until last) bins[((t.low[i] - min) / span * 63).toInt()]++
            fun peak(range: IntRange, extreme: Float): Double {
                val total = range.sumOf { bins[it] }
                val best = range.maxByOrNull { bins[it] } ?: return extreme.toDouble()
                val near = (best - 1..best + 1).filter { it in range }.sumOf { bins[it] }
                if (total == 0 || near * 5 < total * 2) return extreme.toDouble()
                var sum = 0.0
                var count = 0
                for (i in first until last)
                    if (abs(((t.low[i] - min) / span * 63).toInt() - best) <= 1) { sum += t.low[i]; count++ }
                return sum / count
            }
            return peak(0..31, min) to peak(32..63, max)
        }

        /** Crossings of the middle level with hysteresis; frequency only when the periods agree. */
        private fun edges(t: Trace, first: Int, last: Int, base: Double, top: Double, out: MutableMap<Reading, Double>) {
            val middle = (base + top) / 2
            val margin = (top - base) * 0.15
            val rises = ArrayList<Double>()
            val falls = ArrayList<Double>()
            var high = t.low[first] > middle
            var cross = Double.NaN
            for (i in first + 1 until last) {
                val a = t.low[i - 1]
                val b = t.low[i]
                if ((a <= middle) != (b <= middle)) cross = i - 1 + (middle - a) / (b - a)
                if (!high && b > middle + margin) { high = true; if (!cross.isNaN()) rises += cross }
                else if (high && b < middle - margin) { high = false; if (!cross.isNaN()) falls += cross }
            }
            out[Reading.Pulses] = rises.size.toDouble()
            if (rises.size < 2) return
            val period = (rises.last() - rises.first()) / (rises.size - 1)
            val agree = rises.zipWithNext().count { (a, b) -> abs(b - a - period) <= 0.2 * period }
            if (agree * 4 < (rises.size - 1) * 3 || period < 2) return
            out[Reading.Period] = period * t.dt
            out[Reading.Frequency] = 1 / (period * t.dt)
            val highs = rises.dropLast(1).mapNotNull { r -> falls.firstOrNull { it > r }?.minus(r) }
            if (highs.isNotEmpty()) out[Reading.Duty] = (100 * highs.average() / period).coerceIn(0.0, 100.0)
        }
    }
}
