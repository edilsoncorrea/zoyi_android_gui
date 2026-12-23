package app.zoyi.scope.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

/** "12.34 mV". [digits] significant digits; "--" when there is no number. */
fun si(value: Double, unit: String, digits: Int = 4, trim: Boolean = false): String {
    if (!value.isFinite()) return "--"
    if (value == 0.0) return "0 $unit"
    var power = floor(log10(abs(value)) / 3).toInt().coerceIn(-4, 3)
    fun rounded(p: Int): Pair<Double, Int> {
        val m = value / 1000.0.pow(p)
        val whole = floor(log10(abs(m))).toInt().coerceAtLeast(0)
        val decimals = (digits - 1 - whole).coerceIn(0, 9)
        val f = 10.0.pow(decimals)
        return round(m * f) / f to decimals
    }
    var (mantissa, decimals) = rounded(power)
    if (abs(mantissa) >= 1000 && power < 3) {
        power++
        rounded(power).let { mantissa = it.first; decimals = it.second }
    }
    var text = String.format(Locale.US, "%.${decimals}f", mantissa)
    if (trim && '.' in text) text = text.trimEnd('0').trimEnd('.')
    return "$text ${arrayOf("p", "n", "µ", "m", "", "k", "M", "G")[power + 4]}$unit"
}

/** A number for a command. */
fun arg(value: Double): String = String.format(Locale.US, "%.6e", value)

/** "10m", "4k7"-free: a number with an optional SI prefix and unit, comma or point. Null when it is not one. */
fun parseSi(text: String): Double? {
    val m = Regex("""\s*([-+]?\d*[.,]?\d+(?:[eE][-+]?\d+)?)\s*([pnuµmkMG]?)[a-zA-Z%Ω]*\s*""").matchEntire(text) ?: return null
    val factor = when (m.groupValues[2]) {
        "p" -> 1e-12; "n" -> 1e-9; "u", "µ" -> 1e-6; "m" -> 1e-3; "k" -> 1e3; "M" -> 1e6; "G" -> 1e9; else -> 1.0
    }
    return m.groupValues[1].replace(',', '.').toDoubleOrNull()?.times(factor)
}
