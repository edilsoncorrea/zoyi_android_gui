package app.zoyi.scope.core

import java.util.Locale

/** The meter's functions, in the order of the number SYST:DMM:RES? answers. */
enum class DmmFunction(val label: String, val command: String, val unit: String) {
    VoltsDc("V DC", "CONF:VOLT:DC", "V"), VoltsAc("V AC", "CONF:VOLT:AC", "V"), Resistance("Ω", "CONF:RES", "Ω"),
    Continuity("Contin.", "CONF:CONT", "Ω"), Diode("Diodo", "CONF:DIOD", "V"), Capacitance("Capac.", "CONF:CAP", "F"),
    AmpsDc("A DC", "CONF:CURR:DC", "A"), AmpsAc("A AC", "CONF:CURR:AC", "A"), MilliVoltsDc("mV DC", "CONF:MVOL:DC", "V"),
    MilliVoltsAc("mV AC", "CONF:MVOL:AC", "V"), MilliAmpsDc("mA DC", "CONF:MCUR:DC", "A"), MilliAmpsAc("mA AC", "CONF:MCUR:AC", "A"),
    Temperature("Temp.", "CONF:TEMP", "°C"),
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
        function == DmmFunction.Temperature -> String.format(Locale.US, "%.1f %s", shown(v), unit)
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
enum class GenField(val label: String, val command: String, val unit: String, val low: Double, val high: Double, val kinds: String) {
    Frequency("Frequência", "SOUR:FREQ", "Hz", 0.1, 25e6, "PIN DAC AWG"),
    Duty("Duty", "SOUR:PULS:DCYC", "%", 0.1, 99.9, "PIN DAC AWG"),
    Amplitude("Amplitude (pico)", "SOUR:VOLT", "V", 0.0, 2.5, "AWG"),
    Offset("Offset", "SOUR:VOLT:OFFS", "V", -2.5, 2.5, "AWG"),
    Symmetry("Simetria da rampa", "SOUR:FUNC:RAMP:SYMM", "%", 0.0, 100.0, "AWG"),
    Rise("Trapézio: subida", "SOUR:TRAP:RISE", "%", 0.0, 100.0, "AWG"),
    High("Trapézio: topo", "SOUR:TRAP:HIGH", "%", 0.0, 100.0, "AWG"),
    Fall("Trapézio: descida", "SOUR:TRAP:FALL", "%", 0.0, 100.0, "AWG"),
    Low("Código baixo", "SOUR:LEV:LOW", "", 0.0, 4095.0, "DAC"),
    Top("Código alto", "SOUR:LEV:HIGH", "", 0.0, 4095.0, "DAC");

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
        val names = linkedMapOf("SIN" to "Senoide", "SQU" to "Quadrada", "TRI" to "Triângulo", "HALF" to "Meia senoide",
            "POS" to "Senoide positiva", "RAMP" to "Rampa", "TRAP" to "Trapézio")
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
