package app.zoyi.scope.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

typealias Op = suspend (ScpiLink) -> Unit

private const val SETTINGS_AT_ONCE = 6
private const val LOG_NAME = "BATTERY.CSV"
private const val LOG_MOST = 128L shl 10
private val RATES = listOf("display.show_fps", "display.show_sample_rate")
private const val NO_METER = "a conexão abriu, mas o multímetro não respondeu. Ele precisa estar ligado à placa e com o OpenOSC"

/**
 * The session with the meter: one loop that alternates the user's commands, the acquisition of the
 * page in use and the reading of settings that may have been changed on the meter itself.
 * No Android here: it runs against a simulator in the unit tests.
 */
class Meter(private val now: () -> Long = System::currentTimeMillis) {
    val identity = MutableStateFlow("")
    val caps = MutableStateFlow(Caps())
    val mode = MutableStateFlow("")
    val simulator = MutableStateFlow(false)
    val external = MutableStateFlow(false)   // the simulator's external generator
    val scope = MutableStateFlow(ScopeState())
    val frame = MutableStateFlow<Frame?>(null)
    val overview = MutableStateFlow<Frame?>(null)
    val measures = MutableStateFlow<Map<Int, Measures>>(emptyMap())
    val dmm = MutableStateFlow(DmmState())
    val gen = MutableStateFlow(GenState())
    val device = MutableStateFlow<List<DeviceSetting>?>(null) // null: not read yet; empty: this firmware has none
    val battery = MutableStateFlow<Battery?>(null)
    val batteryLog = MutableStateFlow(BatteryLog.Missing)
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val console = MutableSharedFlow<String>(extraBufferCapacity = 256)
    @Volatile var paused = false
    @Volatile var points = 0 // per channel; 0: by the link

    private val ops = LinkedHashMap<String, Op>()
    private var parallel = false
    private var ourParallel = false
    private var staleErrors = false

    // Acquisition
    private var setup = false
    private var recordDue = true
    private var recordStep = 0.0
    private var recordSize = 0
    private var recordStart = 0.0
    private var viewShift = 0.0
    private var window: Pair<Double, Double>? = null // stopped: center and span chosen on the screen
    private var refetch = true
    private var sentWindow = Triple(0, 0, -1)
    private var lastPoll = 0L
    private var lastSettings = 0L
    private var lastMode = 0L
    private var lastMeasure = 0L
    private var lastOverview = 0L
    private var pollAt = 0

    // The battery's log
    private var logSize = -1L
    private var logChanged = 0L
    private var logDue = 0L
    private var logRead = 0L

    /** Queues a command. The newest one of a [key] replaces the one still waiting, so a drag never piles up. */
    fun post(key: String, op: Op) = synchronized(ops) { ops.remove(key); ops[key] = op } // last in the order asked
    private fun pending(key: String) = synchronized(ops) { key in ops }

    /** Answers someone awaits: none of them outlives the link. */
    private val waiting = ArrayList<() -> Unit>()
    private fun <T : Any> waited(d: CompletableDeferred<T?>) = d.also { if (mode.value.isEmpty()) d.complete(null) else synchronized(waiting) { waiting.add { d.complete(null) } } }

    // ---- Session -----------------------------------------------------------

    /** Connects and serves until the link drops (throws) or [leave] is called (returns). */
    suspend fun run(transport: Transport) {
        val link = ScpiLink(transport) { console.tryEmit(it) }
        synchronized(ops) { ops.clear() }
        setup = false
        parallel = false
        staleErrors = false
        window = null
        viewShift = 0.0
        frame.value = null
        overview.value = null
        measures.value = emptyMap()
        mode.value = ""
        device.value = null
        battery.value = null
        batteryLog.value = BatteryLog.Missing
        logSize = -1; logDue = 0; logRead = 0
        try {
            link.open()
            identity.value = try { link.query("*IDN?") } catch (e: IOException) {
                if (e is ScpiTimeout || e is NoAnswer) throw NoAnswer(NO_METER) else throw e
            }
            simulator.value = "SIMULATOR" in identity.value.uppercase()
            readMode(link)
            keepLinkOnModeChange(link)
            readCaps(link)
            while (true) {
                if (leaving != null) {
                    if (ourParallel) link.query("*OPC?", listOf("SYST:PAR OFF"), 2000)
                    return
                }
                val op = synchronized(ops) { ops.entries.firstOrNull()?.also { ops.remove(it.key) }?.value }
                try {
                    if (op != null) { op(link); continue }
                    step(link)
                } catch (e: ScpiTimeout) {
                    // The link is clean again; what was asked is simply lost.
                    setup = false
                }
            }
        } finally {
            link.close()
            mode.value = ""
            synchronized(ops) { ops.clear() }
            synchronized(waiting) { waiting.forEach { it() }; waiting.clear() }
            leaving?.complete(Unit)
            leaving = null
        }
    }

    @Volatile private var leaving: CompletableDeferred<Unit>? = null

    /** Ends the session politely: the meter goes back to one page at a time if this app changed that. */
    suspend fun leave() {
        val done = CompletableDeferred<Unit>()
        leaving = done
        kotlinx.coroutines.withTimeoutOrNull(2500) { done.await() }
        leaving = null
    }

    private suspend fun step(link: ScpiLink) {
        if (paused) { delay(300); link.takeIf { now() - lastMode > 3000 }?.let { readMode(it) }; return }
        if (now() - lastMode > 3000) readMode(link)
        if (now() >= logDue) readBattery(link)
        when (mode.value) {
            "DMM" -> dmmStep(link)
            "GEN" -> genStep(link)
            else -> scopeStep(link)
        }
    }

    private suspend fun readMode(link: ScpiLink) {
        lastMode = now()
        val answer = link.query("SYST:MODE?").uppercase()
        // Firmware without the query is always an oscilloscope.
        val next = if (answer in listOf("SCOP", "DMM", "GEN")) answer else "SCOP"
        if (answer == "NAN") staleErrors = true
        if (next != mode.value) enter(next)
    }

    private fun enter(next: String) {
        mode.value = next
        lastSettings = 0
        lastPoll = 0
        setup = false
        if (next == "GEN") post("caps") { readCaps(it) } // the generator may have changed since the connection
        if (next == "DMM") dmm.value = DmmState()
    }

    private suspend fun keepLinkOnModeChange(link: ScpiLink) {
        when (link.query("SYST:PAR?")) {
            "1" -> parallel = true
            "0" -> {
                parallel = link.query("SYST:PAR?", listOf("SYST:PAR ON")) == "1"
                ourParallel = parallel
            }
            else -> staleErrors = true
        }
    }

    private suspend fun readCaps(link: ScpiLink) {
        val answer = link.query("SYST:CAP?")
        if (answer == "NAN") staleErrors = true
        caps.value = Caps.parse(answer)
        if (simulator.value) external.value = link.query("SIM:GEN?") == "EXT"
    }

    /** A setting: sent, then the meter's error queue tells whether it was accepted. */
    private suspend fun set(link: ScpiLink, vararg commands: String): Boolean {
        val before = if (staleErrors) listOf("*CLS") + commands else commands.asList()
        staleErrors = false
        val error = link.query("SYST:ERR?", before)
        val code = error.substringBefore(',').trim().toIntOrNull() ?: 0
        if (code == 0) return true
        notices.tryEmit("O aparelho recusou ${commands.joinToString()} (${error.substringAfter('"').trimEnd('"')})")
        staleErrors = true // there may be more than one
        return false
    }

    fun selectMode(next: String) = post("mode") { link ->
        set(link, "SYST:MODE $next")
        readMode(link)
    }

    /** Any command, from the console or a simulator panel. The answer goes to the console by itself. */
    fun command(text: String) = post("cmd$text") { link ->
        val head = text.substringBefore(' ')
        when {
            Regex("WAV\\w*:(FRAM\\w*|DATA|VIEW|ENV\\w*)\\?", RegexOption.IGNORE_CASE).matches(head) || head.equals("DISP:DATA?", true) ->
                console.tryEmit("< bloco de ${link.block(text)?.size ?: 0} bytes")
            head.endsWith('?') -> link.query(text)
            else -> set(link, text)
        }
        setup = false
        if (text.startsWith("SIM:", true)) readCaps(link)
    }

    fun setExternal(on: Boolean) = post("external") { link ->
        set(link, if (on) "SIM:GEN EXT" else "SIM:GEN INT")
        readCaps(link)
        lastSettings = 0
        setup = false
    }

    // ---- Oscilloscope settings ----------------------------------------------

    private class Setting(val key: String, val query: String, val apply: (ScopeState, String) -> ScopeState?)

    private fun channelSetting(n: Int, name: String, change: (ChannelState, String) -> ChannelState?) =
        Setting("CH$n$name", "CHAN$n:$name?") { s, a ->
            change(s.channels[n - 1], a)?.let { c -> s.copy(channels = s.channels.mapIndexed { i, old -> if (i == n - 1) c else old }) }
        }

    private fun number(a: String, use: (Double) -> ScopeState) = a.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(use)

    private val settings = (1..2).flatMap { n ->
        listOf(
            channelSetting(n, "DISP") { c, a -> c.copy(on = a.startsWith("1") || a == "ON") },
            channelSetting(n, "SCAL") { c, a -> a.toDoubleOrNull()?.takeIf { it > 0 }?.let { c.copy(scale = it) } },
            channelSetting(n, "OFFS") { c, a -> a.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { c.copy(offset = it) } },
            channelSetting(n, "COUP") { c, a -> c.copy(coupling = a.take(2).let { if (it == "GN") "GND" else it }) },
            channelSetting(n, "PROB") { c, a -> a.toDoubleOrNull()?.takeIf { it > 0 }?.let { c.copy(probe = it) } },
        )
    } + listOf(
        Setting("TSOUR", "TRIG:EDGE:SOUR?") { s, a -> a.removePrefix("CHAN").toIntOrNull()?.let { s.copy(trigger = s.trigger.copy(source = it)) } },
        Setting("TSLOP", "TRIG:EDGE:SLOP?") { s, a -> s.copy(trigger = s.trigger.copy(slope = a.take(4).let { if (it == "RFAL") it else it.take(3) })) },
        Setting("TLEV", "TRIG:EDGE:LEV?") { s, a -> number(a) { s.copy(trigger = s.trigger.copy(level = it)) } },
        Setting("TSWE", "TRIG:SWE?") { s, a -> s.copy(trigger = s.trigger.copy(sweep = a.take(4))) },
        Setting("TNREJ", "TRIG:EDGE:NREJ?") { s, a -> s.copy(trigger = s.trigger.copy(noiseReject = a.startsWith("1"))) },
        Setting("TMODE", "TRIG:MODE?") { s, a -> s.copy(trigger = s.trigger.copy(mode = a.take(4))) },
        Setting("SRAT", "ACQ:SRAT?") { s, a -> number(a) { s.copy(sampleRate = it) } },
        Setting("MDEP", "ACQ:MDEP?") { s, a -> number(a) { s.copy(memory = it.toInt()) } },
        Setting("ROLL", "ACQ:ROLL?") { s, a -> s.copy(roll = a.startsWith("1") || a == "ON") },
        Setting("FCNT", "MEAS:FCNT?") { s, a -> s.copy(counter = a.toDoubleOrNull() ?: Double.NaN) },
    )
    private val byKey = settings.associateBy { it.key }

    private fun served() = settings.filter { caps.value.channels > 1 || !it.key.startsWith("CH2") }

    private suspend fun read(link: ScpiLink, which: List<Setting>) {
        if (which.isEmpty()) return
        val answers = link.queries(which.map { it.query })
        val before = scope.value
        which.zip(answers).forEach { (s, a) ->
            if (a == "NAN" || a.isEmpty()) staleErrors = true
            if (pending(s.key)) return@forEach // the user has just asked for something else
            if (a == "NAN" && s.key != "FCNT") return@forEach
            scope.update { s.apply(it, a) ?: it }
        }
        val after = scope.value
        if (before.memory != after.memory || before.sampleRate != after.sampleRate
            || before.channels.map { it.on } != after.channels.map { it.on }) recordDue = true
        if (before.channels != after.channels) refetch = true
    }

    private fun change(key: String, command: String, reread: List<String> = emptyList(), local: (ScopeState) -> ScopeState) {
        scope.update(local)
        post(key) { link ->
            set(link, command)
            read(link, (listOf(key) + reread).mapNotNull(byKey::get))
            refetch = true
        }
    }

    private fun channel(n: Int, name: String, value: String, reread: List<String> = emptyList(), local: (ChannelState) -> ChannelState) =
        change("CH$n$name", "CHAN$n:$name $value", reread) { s ->
            s.copy(channels = s.channels.mapIndexed { i, c -> if (i == n - 1) local(c) else c })
        }

    // The meter keeps the position in divisions, so the offset in volts and the level follow a change of scale.
    fun setScale(n: Int, v: Double) = channel(n, "SCAL", arg(v), listOf("CH${n}OFFS", "TLEV")) { it.copy(scale = v, offset = it.offset / it.scale * v) }
    fun setProbe(n: Int, v: Double) = channel(n, "PROB", arg(v), listOf("CH${n}SCAL", "CH${n}OFFS", "TLEV")) { it.copy(probe = v) }
    fun setOn(n: Int, on: Boolean) { channel(n, "DISP", if (on) "1" else "0", listOf("TSOUR", "TLEV")) { it.copy(on = on) }; recordDue = true }
    fun setCoupling(n: Int, v: String) = channel(n, "COUP", v) { it.copy(coupling = v) }
    fun setOffset(n: Int, v: Double) {
        val limit = 4 * scope.value.channels[n - 1].scale * (1 - 1e-5)
        val x = v.coerceIn(-limit, limit)
        channel(n, "OFFS", arg(x), listOf("TLEV")) { it.copy(offset = x) }
    }

    fun setLevel(v: Double) {
        val c = scope.value.channels[(scope.value.trigger.source - 1).coerceIn(0, 1)]
        val x = v.coerceIn(-4 * c.scale - c.offset, 4 * c.scale - c.offset)
        change("TLEV", "TRIG:EDGE:LEV ${arg(x)}") { it.copy(trigger = it.trigger.copy(level = x)) }
    }
    fun setSource(n: Int) = change("TSOUR", "TRIG:EDGE:SOUR CHAN$n", listOf("TLEV")) { it.copy(trigger = it.trigger.copy(source = n)) }
    fun setSlope(v: String) = change("TSLOP", "TRIG:EDGE:SLOP $v") { it.copy(trigger = it.trigger.copy(slope = v)) }
    fun setSweep(v: String) = change("TSWE", "TRIG:SWE $v") { it.copy(trigger = it.trigger.copy(sweep = v)) }
    fun setNoiseReject(on: Boolean) = change("TNREJ", "TRIG:EDGE:NREJ ${if (on) 1 else 0}") { it.copy(trigger = it.trigger.copy(noiseReject = on)) }
    fun setTriggerMode(v: String) = change("TMODE", "TRIG:MODE $v") { it.copy(trigger = it.trigger.copy(mode = v)) }
    fun setRoll(on: Boolean) { change("ROLL", "ACQ:ROLL ${if (on) 1 else 0}") { it.copy(roll = on) }; recordDue = true }

    fun setTimebase(v: Double) {
        scope.update { it.copy(timebase = v) }
        viewShift = 0.0
        post("TIM") { link -> set(link, "TIM:SCAL ${arg(v)}"); recordDue = true }
    }

    /** Moves the trigger point on the screen, in % from the left. */
    fun setPosition(percent: Double) {
        val p = percent.coerceIn(0.0, 100.0)
        scope.update { it.copy(position = p) }
        viewShift = 0.0
        post("TPOS") { link -> set(link, "TIM:OFFS ${arg((0.5 - p / 100) * scope.value.screen)}"); recordDue = true }
    }

    /** Running: looks at another part of the record, in seconds from the meter's own screen. */
    fun setViewShift(seconds: Double) { viewShift = seconds; refetch = true }

    /** Stopped: any window of the record, fetched again with real samples. */
    fun setWindow(center: Double, span: Double) { window = center to span; refetch = true }

    fun runStop(run: Boolean) {
        scope.update { it.copy(running = run) }
        post("RUN") { link -> set(link, if (run) "RUN" else "STOP"); window = null; viewShift = 0.0; recordDue = true; refetch = true }
    }
    fun single() {
        scope.update { it.copy(running = true) }
        post("RUN") { link -> set(link, "SING"); window = null; viewShift = 0.0; read(link, listOf(byKey.getValue("TSWE"))); recordDue = true; refetch = true }
    }
    fun force() = post("FORCE") { link -> set(link, "TFOR") }
    fun autoSetup() = post("AUT") { link ->
        set(link, "AUT")
        link.query("*OPC?", timeoutMs = 130_000)
        window = null
        viewShift = 0.0
        setup = false
    }

    // ---- Acquisition ---------------------------------------------------------

    private suspend fun horizontal(link: ScpiLink) {
        val (scale, position, status) = link.queries(listOf("TIM:SCAL?", "TRIG:POS?", "TRIG:STAT?"))
        val old = scope.value
        scope.update { s ->
            s.copy(
                timebase = scale.toDoubleOrNull()?.takeIf { it > 0 && !pending("TIM") } ?: s.timebase,
                position = position.toDoubleOrNull()?.takeIf { it.isFinite() && !pending("TPOS") } ?: s.position,
                status = status, running = if (pending("RUN")) s.running else status != "STOP",
            )
        }
        val new = scope.value
        if (abs(old.timebase - new.timebase) > 1e-6 * new.timebase || abs(old.position - new.position) > 1e-3 || old.running != new.running) {
            recordDue = true
            refetch = true
            viewShift = if (new.timebase != old.timebase || new.position != old.position) 0.0 else viewShift
            if (new.running) window = null
        }
    }

    /** With POIN 0 the preamble describes the whole record: how many samples, how far apart, where it starts. */
    private suspend fun readRecord(link: ScpiLink): Boolean {
        val source = scope.value.channels.indexOfFirst { it.on }.takeIf { it >= 0 } ?: return false
        val f = link.query("WAV:PRE?", listOf("WAV:SOUR CHAN${source + 1}", "WAV:POIN 0"), wait()).split(',')
        sentWindow = Triple(0, 0, -1)
        val size = f.getOrNull(2)?.toIntOrNull() ?: 0
        val step = f.getOrNull(4)?.toDoubleOrNull() ?: 0.0
        if (size < 2 || step <= 0) { staleErrors = true; return false }
        recordSize = size
        recordStep = step
        recordStart = f.getOrNull(5)?.toDoubleOrNull() ?: 0.0
        // Seen in Auto with no trigger: a start of 0 cannot hold the trigger at its place.
        val position = scope.value.position
        if (position > 0 && abs(recordStart) <= step / 2) recordStart = -position / 100 * size * step
        recordDue = false
        return true
    }

    /** How long the meter may hold an answer while it waits for a trigger. */
    private fun wait(): Long = ScpiLink.TIMEOUT_MS + 2000 + (1250 * scope.value.screen).toLong().coerceAtMost(250_000)

    private suspend fun scopeStep(link: ScpiLink) {
        if (!setup) {
            link.send("WAV:FORM BYTE", "WAV:MODE RAW", "WAV:POIN:MODE PEAK")
            read(link, served())
            horizontal(link)
            setup = true
            recordDue = true
            refetch = true
        }
        val gap = if (link.slow) 500 else 250
        if (now() - lastPoll > gap) {
            lastPoll = now()
            if (now() - lastSettings > 1200) { lastSettings = now(); horizontal(link) }
            else {
                val all = served()
                read(link, List(4) { all[(pollAt + it) % all.size] })
                pollAt = (pollAt + 4) % all.size
            }
        }
        val s = scope.value
        if (s.channels.take(caps.value.channels).none { it.on }) { frame.value = null; delay(200); return }
        if (s.rolling) { rollStep(link); return }
        if (recordDue && !readRecord(link)) { delay(150); return }
        if (!s.running && !refetch) { delay(40); return }
        triggeredStep(link, s)
    }

    private suspend fun triggeredStep(link: ScpiLink, s: ScopeState) {
        val limit = points.takeIf { it > 0 } ?: if (link.slow) 400 else 1000
        val chosen = window.takeIf { !s.running }
        val span = chosen?.second ?: s.screen
        val center = chosen?.first ?: (s.center + if (s.running) viewShift else 0.0)
        val wanted = (span / recordStep).roundToInt().coerceIn(2, recordSize)
        // Samples beyond the edges: the curve needs neighbours, and a drag shows them at once.
        val margin = if (2 * wanted <= limit) wanted / 2 else maxOf(16, (limit - wanted) / 2)
        val begin = ((center - span / 2 - recordStart) / recordStep).roundToInt()
        val first = (begin - margin).coerceIn(0, recordSize - 2)
        val last = (begin + wanted - 1 + margin).coerceIn(first + 1, recordSize - 1)
        val count = last - first + 1
        val stride = if (count > limit) limit else 0
        val measureDue = caps.value.measure && stride > 0 && now() - lastMeasure > (if (link.slow) 1000 else 600)
        val preview = caps.value.view && s.running && stride in 100..1024 && !measureDue
        val setting = Triple(first + 1, last + 1, stride)
        val before = if (setting == sentWindow) emptyList()
            else listOf("WAV:STAR ${setting.first}", "WAV:STOP ${setting.second}", "WAV:POIN $stride")
        sentWindow = setting
        refetch = false
        val block = link.block(if (preview) "WAV:VIEW? $stride" else "WAV:FRAM?", before, wait())
        var next = block?.let(Frame::parse)
        if (next == null) {
            // No new trigger, or the record changed under us (-222): look again.
            staleErrors = true
            refetch = true
            horizontal(link)
            recordDue = recordDue || !s.running
            delay(30)
            return
        }
        val t = s.trigger
        val error = next.trace(t.source)?.let { Curve.triggerError(it, t.level, if (t.slope == "RFAL") it.low[it.at(0.0).coerceIn(0, it.size - 1)] < t.level else t.slope == "POS") } ?: 0.0
        next = Frame(next.sequence, next.traces.map { if (error == 0.0) it else it.shifted(-error) }, s.timebase, center, s.running, false,
            recordStart, recordStep, recordSize)
        frame.value = next
        measure(link, next, center, span, measureDue)
        val pause = if (link.slow) 3000 else 1200
        if (caps.value.envelope && (now() - lastOverview > pause || !s.running && overview.value?.sequence != next.sequence)) {
            lastOverview = now()
            link.block("WAV:ENV? 400", timeoutMs = wait())?.let(Frame::parse)?.let {
                overview.value = Frame(it.sequence, it.traces, s.timebase, center, s.running, false, recordStart, recordStep, recordSize)
            }
        }
    }

    private suspend fun measure(link: ScpiLink, f: Frame, center: Double, span: Double, due: Boolean) {
        val out = HashMap<Int, Measures>()
        for (t in f.traces) {
            if (t.high == null) Measures.of(t, t.at(center - span / 2), t.at(center + span / 2) + 1)?.let { out[t.channel] = it }
            else if (due) {
                lastMeasure = now()
                Measures.parse(link.query("WAV:MEAS?", listOf("WAV:SOUR CHAN${t.channel}"), wait()))?.let { out[t.channel] = it }
            } else measures.value[t.channel]?.let { out[t.channel] = it }
        }
        measures.value = out
    }

    /** Roll: the record grows, then slides. The newest sample sits on the right edge of the screen. */
    private suspend fun rollStep(link: ScpiLink) {
        if (!readRecord(link)) { delay(100); return }
        recordDue = true // the next triggered frame must not trust this record
        val s = scope.value
        val wanted = (s.screen / recordStep).roundToInt().coerceIn(2, recordSize)
        val limit = points.takeIf { it > 0 } ?: if (link.slow) 400 else 1000
        val stride = if (wanted > limit) limit else 0
        val f = link.block("WAV:FRAM?", listOf("WAV:STAR ${recordSize - wanted + 1}", "WAV:STOP $recordSize", "WAV:POIN $stride"), wait())?.let(Frame::parse)
        if (f == null) { staleErrors = true; delay(60); return }
        val right = s.center + s.screen / 2
        frame.value = Frame(f.sequence, f.traces.map { it.shifted(right - it.end) }, s.timebase, s.center, true, true)
        overview.value = null
        measures.value = f.traces.mapNotNull { t -> Measures.of(t)?.let { t.channel to it } }.toMap()
        delay(if (link.slow) 60 else 30)
    }

    /**
     * Raw samples for the decoder or a file: [count] around the trigger, or the whole record.
     * The meter is stopped first, so the screen and the samples are the same capture.
     */
    fun fetchRaw(count: Int, progress: (Float) -> Unit): CompletableDeferred<Frame?> {
        val result = waited(CompletableDeferred<Frame?>())
        post("RAW") { link ->
            try {
                if (scope.value.running) {
                    set(link, "STOP")
                    scope.update { it.copy(running = false) }
                    window = null
                }
                recordDue = true
                if (!readRecord(link)) { result.complete(null); return@post }
                val n = if (count <= 0) recordSize else minOf(count, recordSize)
                val middle = ((scope.value.center - recordStart) / recordStep).roundToInt()
                val first = (middle - n / 2).coerceIn(0, recordSize - n)
                val block = link.block("WAV:FRAM?", listOf("WAV:STAR ${first + 1}", "WAV:STOP ${first + n}", "WAV:POIN 0"), wait()) { got, all ->
                    progress(got.toFloat() / all)
                }
                result.complete(block?.let(Frame::parse))
            } finally {
                sentWindow = Triple(0, 0, -1)
                refetch = true
                result.complete(null)
            }
        }
        return result
    }

    /** The meter's own screen, a BMP file. */
    fun fetchScreen(): CompletableDeferred<ByteArray?> {
        val result = waited(CompletableDeferred<ByteArray?>())
        post("SCREEN") { link ->
            try {
                result.complete(link.block("DISP:DATA?", timeoutMs = 15_000))
                staleErrors = true
            } finally { result.complete(null) }
        }
        return result
    }

    // ---- The meter's settings and battery ----------------------------------------

    /** Reads every setting this meter has and the app knows. The choices are asked only once per connection. */
    fun loadSettings() = post("settings") { link ->
        val known = device.value.orEmpty().associateBy { it.path }
        val paths = known.keys.ifEmpty { settingList(link, "").map { it.trim('"') }.filter { SettingInfo.of(it) != null } }.toList()
        val values = paths.chunked(SETTINGS_AT_ONCE).flatMap { part -> link.queries(part.map { "SYST:SET? \"$it\"" }) }
        val read = ArrayList<DeviceSetting>()
        for ((path, value) in paths zip values) {
            if (value == "NAN") { staleErrors = true; continue }
            val info = SettingInfo.of(path)!!
            val choices = known[path]?.choices ?: if (value == "true" || value == "false" || info.range != null) emptyList() else info.fixed.ifEmpty { settingList(link, path) }
            read += DeviceSetting(path, value, choices)
        }
        device.value = read
    }

    private suspend fun settingList(link: ScpiLink, path: String): List<String> {
        val out = ArrayList<String>()
        while (true) {
            val (total, items) = SettingInfo.page(link.query("SYST:SET:KEYS? \"$path\",${out.size}")) ?: run { staleErrors = true; return out }
            out += items
            if (items.isEmpty() || out.size >= total) return out
        }
    }

    /** The screen shows the new value at once; the meter's own answer then replaces it. */
    fun setSetting(path: String, value: String) {
        fun show(p: String, v: String) = device.update { list -> list?.map { if (it.path == p) it.copy(value = v) else it } }
        show(path, value)
        post("set:$path") { link ->
            set(link, "SYST:SET \"$path\",$value")
            // The two rates share one place on the meter: turning one on turns the other off.
            for (p in if (path in RATES) RATES else listOf(path)) {
                if (device.value?.none { it.path == p } != false) continue
                val now = link.query("SYST:SET? \"$p\"")
                if (now == "NAN") staleErrors = true else if (!pending("set:$p")) show(p, now)
            }
        }
    }

    /** The log gains a line a minute. Only a file seen growing is current: an older one may be of another day. */
    private suspend fun readBattery(link: ScpiLink) {
        logDue = now() + 20_000
        val size = logFileSize(link) ?: return
        if (size < 0) { battery.value = null; logSize = 0; batteryLog.value = BatteryLog.Missing; return }
        if (size > LOG_MOST) { battery.value = null; logSize = size; batteryLog.value = BatteryLog.TooBig; return }
        if (size == logSize) {
            if (now() - logChanged > 200_000) { battery.value = null; batteryLog.value = BatteryLog.Waiting }
            return
        }
        val first = logSize < 0
        logSize = size
        if (first) { logChanged = now(); batteryLog.value = BatteryLog.Waiting; return }
        logChanged = now()
        // A long log takes seconds over Bluetooth: it is then read less often.
        if (battery.value != null && now() - logRead < size * 5) return
        logRead = now()
        val data = link.block("MMEM:DATA? \"LOGS/$LOG_NAME\"", timeoutMs = 10_000)
        if (data == null) { staleErrors = true; return }
        battery.value = Battery.parse(String(data, Charsets.ISO_8859_1))
        batteryLog.value = if (battery.value == null) BatteryLog.Waiting else BatteryLog.Reading
    }

    /** Bytes of the log, -1 without one, null when this firmware cannot tell. */
    private suspend fun logFileSize(link: ScpiLink): Long? {
        var start = 0
        while (true) {
            val f = link.query("MMEM:CAT? \"LOGS\",$start").split(',')
            val total = f[0].toIntOrNull()
            val count = f.getOrNull(1)?.toIntOrNull()
            if (total == null || count == null) { // NAN: no such command, or the memory is busy as a USB disk.
                staleErrors = true
                battery.value = null
                batteryLog.value = BatteryLog.Unsupported
                return null
            }
            val at = f.indexOfFirst { it.trim('"').equals(LOG_NAME, true) }
            if (at > 0) return f.getOrNull(at + 1)?.toLongOrNull() ?: -1
            start += count
            if (count == 0 || start >= total) return -1
        }
    }

    // ---- Multimeter ------------------------------------------------------------

    private fun dmmCommand(c: String) = if (parallel && !c.startsWith("SYST:")) "DMM:$c" else c
    fun dmmSet(key: String, command: String) = post("dmm$key") { link ->
        set(link, dmmCommand(command))
        lastSettings = 0
        lastPoll = 0
    }

    private suspend fun dmmStep(link: ScpiLink) {
        if (now() - lastPoll < 200) { delay(30); return }
        lastPoll = now()
        val before = dmm.value.function
        val next = dmm.value.withResult(link.query("SYST:DMM:RES?"))
        dmm.value = next
        if (next.function != before) {
            dmm.value = next.withRanges(link.query("SYST:DMM:RANG:LIST?"))
            if (dmm.value.ranges.isEmpty()) staleErrors = true
            lastSettings = 0
        }
        if (now() - lastSettings > 1000) {
            lastSettings = now()
            val (statistics, unit) = link.queries(listOf("SYST:DMM:STAT?", "SYST:DMM:TEMP:UNIT?"))
            dmm.value = dmm.value.withStatistics(statistics).copy(fahrenheit = 'F' in unit)
        }
    }

    // ---- Generator ---------------------------------------------------------------

    fun genSet(field: GenField, value: Double) = post("gen${field.name}") { link ->
        set(link, "${field.command} ${field.format(value)}")
        lastSettings = 0
    }
    fun genCommand(key: String, vararg commands: String) = post("gen$key") { link -> set(link, *commands); lastSettings = 0 }

    /** The shape changes with the output off, then the output comes back. */
    fun genShape(shape: String) = post("genShape") { link ->
        if (gen.value.output) set(link, "OUTP 0", "SOUR:FUNC $shape", "OUTP 1") else set(link, "SOUR:FUNC $shape")
        lastSettings = 0
    }

    private suspend fun genStep(link: ScpiLink) {
        if (now() - lastSettings < 1500) { delay(40); return }
        lastSettings = now()
        val kind = caps.value.generator.ifEmpty { "DAC" }
        val fields = GenField.entries.filter { kind in it.kinds.split(' ') }
        val common = listOf("SOUR:FUNC?", "OUTP?", "OUTP:STAR?")
        val levels = if (kind == "DAC") listOf("SOUR:LEV:PROF?", "SOUR:SQU:DRIV?", "SOUR:LEV:PATH?") else emptyList()
        val a = link.queries(common + levels + fields.map { it.command + "?" })
        if ("NAN" in a) staleErrors = true
        fun text(i: Int) = a[i].takeIf { it != "NAN" }.orEmpty()
        gen.value = GenState(
            shape = text(0).uppercase(), output = a[1].startsWith("1"), startup = text(2),
            profile = if (levels.isEmpty()) "" else text(3), drive = if (levels.isEmpty()) "" else text(4), path = if (levels.isEmpty()) "" else text(5),
            values = fields.mapIndexedNotNull { i, f -> a[common.size + levels.size + i].toDoubleOrNull()?.takeIf { it.isFinite() }?.let { f to it } }.toMap(),
        )
    }
}
