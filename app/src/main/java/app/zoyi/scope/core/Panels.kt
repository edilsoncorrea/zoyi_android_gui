package app.zoyi.scope.core

import app.zoyi.scope.R
import java.util.Locale

/** The meter's functions, in the order of the number SYST:DMM:RES? answers. */
/** [tag] names it in files, the same in every language. */
enum class DmmFunction(val tag: String, val command: String, val unit: String, text: Int = 0) {
    VoltsDc("V DC", "CONF:VOLT:DC", "V"), VoltsAc("V AC", "CONF:VOLT:AC", "V"), Resistance("Ω", "CONF:RES", "Ω"),
    Continuity("CONT", "CONF:CONT", "Ω", R.string.fn_continuity), Diode("DIODE", "CONF:DIOD", "V", R.string.fn_diode), Capacitance("CAP", "CONF:CAP", "F", R.string.fn_capacitance),
    AmpsDc("A DC", "CONF:CURR:DC", "A"), AmpsAc("A AC", "CONF:CURR:AC", "A"), MilliVoltsDc("mV DC", "CONF:MVOL:DC", "V"),
    MilliVoltsAc("mV AC", "CONF:MVOL:AC", "V"), MilliAmpsDc("mA DC", "CONF:MCUR:DC", "A"), MilliAmpsAc("mA AC", "CONF:MCUR:AC", "A"),
    Temperature("TEMP", "CONF:TEMP", "°C", R.string.fn_temperature);

    val label = if (text == 0) plain(tag) else say(text)
}

data class DmmState(
    val function: DmmFunction? = null,
    val value: Double = Double.NaN,
    val overload: Boolean = false,
    val health: Int = 0,
    val hertz: Double = Double.NaN,
    val range: Int = 0,          // 1-based, 0 unknown
    val automatic: Boolean = false,
    val hold: Boolean = false,
    val relative: Boolean = false,
    val sequence: Long = -1,
    val ranges: List<Double> = emptyList(),
    val fahrenheit: Boolean = false,
    val count: String = "", val min: Double = Double.NaN, val max: Double = Double.NaN, val average: Double = Double.NaN,
) {
    val unit get() = if (function == DmmFunction.Temperature && fahrenheit) "°F" else function?.unit.orEmpty()

    /** The meter always answers in °C; a relative reading is a difference and takes no offset. */
    fun shown(v: Double) = if (function == DmmFunction.Temperature && fahrenheit) v * 1.8 + (if (relative) 0.0 else 32.0) else v
    fun text(v: Double) = when {
        !v.isFinite() -> "--"
        function == DmmFunction.Temperature -> fixed(shown(v), 1) + " " + unit
        else -> si(v, unit, 5)
    }

    /** fn,value,health,secondary,quantity,range,auto,hold,rel,seq,time */
    fun withResult(answer: String): DmmState {
        val f = answer.split(',')
        if (f.size < 10) return this
        val number = f[0].toIntOrNull() ?: return this
        val function = DmmFunction.entries.getOrNull(number)
        val health = f[2].toIntOrNull() ?: 0
        return (if (function != this.function) DmmState(fahrenheit = fahrenheit) else this).copy(
            function = function, value = f[1].toDoubleOrNull() ?: Double.NaN, health = health, overload = health == 6,
            hertz = if (f[4].toIntOrNull() == 5) f[3].toDoubleOrNull() ?: Double.NaN else Double.NaN,
            range = f[5].toIntOrNull() ?: 0, automatic = f[6].trim() == "1", hold = f[7].trim() == "1",
            relative = f[8].trim() == "1", sequence = f[9].trim().toLongOrNull() ?: 0,
        )
    }

    fun withStatistics(answer: String): DmmState {
        val f = answer.split(',').map { it.trim() }
        if (f.size < 4) return this
        return copy(count = f[0], min = f[1].toDoubleOrNull() ?: Double.NaN, max = f[2].toDoubleOrNull() ?: Double.NaN,
            average = f[3].toDoubleOrNull() ?: Double.NaN)
    }

    fun withRanges(answer: String) = copy(ranges = answer.split(',').drop(1).mapNotNull { it.toDoubleOrNull()?.takeIf(Double::isFinite) })
}

/** What a setting of the generator page is sent and read with. */
enum class GenField(val label: Say, val command: String, val unit: String, val low: Double, val high: Double, val kinds: String) {
    Frequency(say(R.string.gen_frequency), "SOUR:FREQ", "Hz", 0.1, 25e6, "PIN DAC AWG"),
    Duty(say(R.string.gen_duty), "SOUR:PULS:DCYC", "%", 0.1, 99.9, "PIN DAC AWG"),
    Amplitude(say(R.string.gen_amplitude), "SOUR:VOLT", "V", 0.0, 2.5, "AWG"),
    Offset(say(R.string.gen_offset), "SOUR:VOLT:OFFS", "V", -2.5, 2.5, "AWG"),
    Symmetry(say(R.string.gen_symmetry), "SOUR:FUNC:RAMP:SYMM", "%", 0.0, 100.0, "AWG"),
    Rise(say(R.string.gen_rise), "SOUR:TRAP:RISE", "%", 0.0, 100.0, "AWG"),
    High(say(R.string.gen_high), "SOUR:TRAP:HIGH", "%", 0.0, 100.0, "AWG"),
    Fall(say(R.string.gen_fall), "SOUR:TRAP:FALL", "%", 0.0, 100.0, "AWG"),
    Low(say(R.string.gen_low_code), "SOUR:LEV:LOW", "", 0.0, 4095.0, "DAC"),
    Top(say(R.string.gen_high_code), "SOUR:LEV:HIGH", "", 0.0, 4095.0, "DAC");

    fun format(v: Double) = when {
        this == Low || this == Top -> String.format(Locale.US, "%.0f", v)
        unit == "%" -> String.format(Locale.US, "%.1f", v)
        else -> arg(v)
    }
}

data class GenState(
    val shape: String = "", val output: Boolean = false, val profile: String = "", val drive: String = "", val path: String = "",
    val startup: String = "", val values: Map<GenField, Double> = emptyMap(),
) {
    companion object {
        val names = linkedMapOf("SIN" to say(R.string.wave_sine), "SQU" to say(R.string.wave_square), "TRI" to say(R.string.wave_triangle), "HALF" to say(R.string.wave_half),
            "POS" to say(R.string.wave_positive), "RAMP" to say(R.string.wave_ramp), "TRAP" to say(R.string.wave_trapezoid))
        fun shapes(kind: String) = when (kind) {
            "PIN" -> listOf("SQU")
            "AWG" -> listOf("SIN", "SQU", "RAMP", "TRAP")
            else -> listOf("SIN", "SQU", "TRI", "HALF", "POS", "RAMP")
        }
        fun fields(kind: String, shape: String) = GenField.entries.filter { kind in it.kinds.split(' ') }.filter {
            when (it) {
                GenField.Duty -> shape == "SQU"
                GenField.Symmetry -> shape == "RAMP"
                GenField.Rise, GenField.High, GenField.Fall -> shape == "TRAP"
                else -> true
            }
        }
    }
}
