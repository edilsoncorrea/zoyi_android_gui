package app.zoyi.scope

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.zoyi.scope.core.*
import app.zoyi.scope.link.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.Locale

enum class LinkKind { Bluetooth, WebSocket, Tcp }
data class Target(val kind: LinkKind, val address: String, val name: String) {
    fun save() = "${kind.name}|$address|$name"
    companion object {
        fun load(s: String) = s.split('|', limit = 3).takeIf { it.size == 3 }?.let { p ->
            LinkKind.entries.firstOrNull { it.name == p[0] }?.let { Target(it, p[1], p[2]) }
        }
    }
}

enum class LinkState { Off, Connecting, On }

/** What the screen shows of the record while stopped. Null: the meter's own screen. */
data class Window(val center: Double, val span: Double)

enum class Persistence(val label: Say, val seconds: Double) {
    Off(say(R.string.persistence_none), 0.0), Short(say(R.string.seconds, "½"), 0.5), Long(say(R.string.seconds, 2), 2.0), VeryLong(say(R.string.seconds, 5), 5.0), Infinite(say(R.string.persistence_infinite), Double.POSITIVE_INFINITY)
}

data class Display(val sinc: Boolean = true, val persistence: Persistence = Persistence.Off, val xy: Boolean = false)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = app.getSharedPreferences("app", Context.MODE_PRIVATE)
    val meter = Meter()

    val link = MutableStateFlow(LinkState.Off)
    val status = MutableStateFlow<Say?>(null)
    val target = MutableStateFlow<Target?>(null)
    val recent = MutableStateFlow(store.getString("recent", "").orEmpty().lines().mapNotNull(Target::load))
    val autoReconnect = MutableStateFlow(store.getBoolean("auto", true))
    val notice = MutableStateFlow<Say?>(null)
    val console = MutableStateFlow<List<String>>(emptyList())
    @Volatile var recordConsole = false
    private var job: Job? = null

    val cursors = MutableStateFlow(Cursors(snap = store.getBoolean("snap", false)))
    val channel = MutableStateFlow(1)               // the one gestures act on
    val shift = MutableStateFlow(0.0)               // running: seconds from the meter's screen
    val window = MutableStateFlow<Window?>(null)    // stopped
    val display = MutableStateFlow(Display(sinc = store.getBoolean("sinc", true)))
    val readings = MutableStateFlow(store.getString("readings", null)?.split(',')?.mapNotNull { n -> Reading.entries.firstOrNull { it.name == n } }
        ?: listOf(Reading.Frequency, Reading.Vpp, Reading.Rms, Reading.Duty))

    val decoded = MutableStateFlow<Decoded?>(null)
    val decodedSequence = MutableStateFlow(-1L)
    val busy = MutableStateFlow<Float?>(null)
    val trend = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    val logging = MutableStateFlow(false)
    private var log: OutputStream? = null

    init {
        viewModelScope.launch { meter.notices.collect { notice.value = it } }
        viewModelScope.launch(Dispatchers.Default) {
            val kept = ArrayDeque<String>()
            var shown = 0L
            meter.console.collect {
                kept.addLast(it)
                while (kept.size > 400) kept.removeFirst()
                val time = System.currentTimeMillis()
                if (recordConsole && time - shown > 200) { shown = time; console.value = kept.toList() }
            }
        }
        viewModelScope.launch {
            var last = -1L
            var function: DmmFunction? = null
            meter.dmm.collect { d ->
                if (d.function != function) { function = d.function; trend.value = emptyList() }
                if (d.sequence == last || d.function == null) return@collect
                last = d.sequence
                val time = System.currentTimeMillis()
                val value = if (d.overload) Double.NaN else d.value
                trend.update { t -> t.dropWhile { time - it.first > TREND_KEEP_MS } + (time to value) }
                writeLog(d)
            }
        }
        viewModelScope.launch {
            // A run or a new timebase makes a pan of the old screen meaningless.
            var before = meter.scope.value
            meter.scope.collect { s ->
                if (s.running != before.running) { window.value = null; shift.value = 0.0 }
                else if (s.timebase != before.timebase || s.position != before.position) shift.value = 0.0
                before = s
            }
        }
    }

    // ---- Connection ----------------------------------------------------------

    fun connect(to: Target) {
        val previous = job
        target.value = to
        recent.update { old -> (listOf(to) + old.filter { it.address != to.address || it.kind != to.kind }).take(6) }
        store.edit { putString("recent", recent.value.joinToString("\n") { it.save() }) }
        link.value = LinkState.Connecting
        job = viewModelScope.launch(Dispatchers.Default) {
            previous?.cancel()
            previous?.join()
            var everOn = false
            while (true) {
                status.value = say(R.string.connecting_to, to.name)
                val watch = launch { meter.mode.collect { if (it.isNotEmpty()) { link.value = LinkState.On; everOn = true; status.value = null } } }
                var failure: Say? = null
                try {
                    meter.run(transport(to))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e.said()
                } finally {
                    watch.cancel()
                }
                if (failure == null) break // left on request
                // A first connection that fails is the user's to fix; a lost one comes back by itself.
                if (!autoReconnect.value || !everOn) { notice.value = say(R.string.not_connected_because, failure); break }
                link.value = LinkState.Connecting
                status.value = say(R.string.reconnecting, failure)
                delay(1500)
            }
            link.value = LinkState.Off
            status.value = null
        }
    }

    fun disconnect() {
        val running = job ?: return
        viewModelScope.launch(Dispatchers.Default) {
            if (link.value == LinkState.On) meter.leave()
            running.cancel()
            running.join()
            link.value = LinkState.Off
            status.value = null
        }
    }

    private fun transport(t: Target): Transport {
        val context = getApplication<Application>()
        if (t.kind == LinkKind.Bluetooth) return BleTransport(context, t.address) { status.value = say(R.string.named, t.name, it) }
        val host = t.address.substringBeforeLast(':', t.address)
        val port = t.address.substringAfterLast(':', "").toIntOrNull()
        return if (t.kind == LinkKind.Tcp) TcpTransport(wifiSockets(context), host, port ?: 5025) else WebSocketTransport(wifiSockets(context), host, port ?: 5026)
    }

    fun setAutoReconnect(on: Boolean) { autoReconnect.value = on; store.edit { putBoolean("auto", on) } }
    fun forget(t: Target) { recent.update { it - t }; store.edit { putString("recent", recent.value.joinToString("\n") { it.save() }) } }

    // ---- Oscilloscope view ----------------------------------------------------

    /** Center and width of the plot, in seconds from the trigger. */
    fun view(s: ScopeState, w: Window?, shift: Double): Window = if (!s.running && w != null) w else Window(s.center + shift, s.screen)
    private fun view() = view(meter.scope.value, window.value, shift.value)

    fun pan(seconds: Double) {
        val s = meter.scope.value
        val f = meter.frame.value ?: return
        if (s.rolling || f.recordSize == 0) return
        val v = view()
        // The screen may leave the record by half its width, no more.
        val center = (v.center + seconds).coerceIn(minOf(f.recordStart, s.center), maxOf(f.recordEnd, s.center))
        if (s.running) { shift.value = center - s.center; meter.setViewShift(shift.value) } else show(center, v.span)
    }

    fun show(center: Double, span: Double) {
        val f = meter.frame.value ?: return
        if (meter.scope.value.running) { shift.value = center - meter.scope.value.center; meter.setViewShift(shift.value); return }
        val whole = f.recordEnd - f.recordStart
        val w = Window(center, span.coerceIn(minOf(20 * f.recordStep, whole), maxOf(whole, 20 * f.recordStep)))
        window.value = w
        meter.setWindow(w.center, w.span)
    }

    fun stepTimebase(by: Int) {
        val s = meter.scope.value
        if (s.running) { val v = Steps.move(Steps.timebases, s.timebase, by); if (v != s.timebase) meter.setTimebase(v); return }
        val v = view()
        show(v.center, 10 * Steps.move(Steps.timebases, v.span / 10, by))
    }

    fun zoomStopped(factor: Double, around: Double) {
        val v = view()
        val span = v.span / factor
        show(around + (v.center - around) / factor, span)
    }

    fun stepScale(ch: Int, by: Int) {
        val c = meter.scope.value.channels[ch - 1]
        val v = Steps.move(Steps.volts(c.probe), c.scale, by)
        if (v != c.scale) meter.setScale(ch, v)
    }

    fun recenter() {
        window.value = null
        shift.value = 0.0
        val s = meter.scope.value
        if (s.running) meter.setViewShift(0.0) else meter.setWindow(s.center, s.screen)
    }

    // ---- Cursors ----------------------------------------------------------------

    fun toggleTimeCursors() = cursors.update { c -> if (c.time) c.copy(time = false, selected = c.selected?.takeIf { !it.isTime }) else view().let { c.placedTime(it.center, it.span) }.copy(selected = Cursor.TimeA) }
    fun toggleLevelCursors() = cursors.update { c -> if (c.level) c.copy(level = false, selected = c.selected?.takeIf { it.isTime }) else c.placedLevel(meter.scope.value.channels[c.channel - 1]).copy(selected = Cursor.LevelA) }
    fun bringCursors() = cursors.update { c ->
        val v = view()
        var out = c
        if (c.time) out = out.placedTime(v.center, v.span)
        if (c.level) out = out.placedLevel(meter.scope.value.channels[c.channel - 1])
        out
    }
    fun cursorChannel(ch: Int) = cursors.update { c -> c.copy(channel = ch).let { if (it.level) it.placedLevel(meter.scope.value.channels[ch - 1]) else it } }
    fun setSnap(on: Boolean) { cursors.update { it.copy(snap = on) }; store.edit { putBoolean("snap", on) } }

    /** One thousandth of the screen per step. */
    fun nudge(steps: Int) = cursors.update { c ->
        val s = c.selected ?: return@update c
        c.with(s, c[s] + steps * if (s.isTime) view().span / 1000 else 8 * meter.scope.value.channels[c.channel - 1].scale / 1000)
    }

    // ---- Preferences -------------------------------------------------------------

    fun setDisplay(d: Display) { display.value = d; store.edit { putBoolean("sinc", d.sinc) } }
    fun toggleReading(r: Reading) {
        readings.update { if (r in it) it - r else (it + r).sortedBy { x -> x.ordinal } }
        store.edit { putString("readings", readings.value.joinToString(",") { it.name }) }
    }

    // ---- Decoder and files ----------------------------------------------------------

    fun decode(p: Protocol, points: Int, sources: List<Int>, thresholds: List<Double?>, inverts: List<Boolean>, options: List<Double>) {
        if (busy.value != null) return
        busy.value = 0f
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val record = meter.fetchRaw(points) { busy.value = it }.await()
                if (record == null) { notice.value = say(R.string.no_capture); return@launch }
                val out = Decoder.run(p, record, sources, thresholds, inverts, options)
                if (out == null) { notice.value = say(R.string.turn_on_channels); return@launch }
                decodedSequence.value = record.sequence
                decoded.value = out
            } finally { busy.value = null }
        }
    }

    fun saveShown(uri: Uri) = write(uri) { out -> meter.frame.value?.let { csv(out, it) } != null }
    fun saveRecord(uri: Uri) {
        if (busy.value != null) return
        busy.value = 0f
        viewModelScope.launch {
            val record = try { meter.fetchRaw(0) { busy.value = it }.await() } finally { busy.value = null }
            write(uri) { out -> record?.let { csv(out, it) } != null }
        }
    }
    fun saveDecoded(uri: Uri) = write(uri) { out ->
        val d = decoded.value ?: return@write false
        out.write("start_s,end_s,type,data,error\n".toByteArray())
        for (e in d.events) out.write("${num(e.start)},${num(e.end)},${quoted(e.type)},${quoted(e.data)},${if (e.error) 1 else 0}\n".toByteArray())
        true
    }

    private fun num(v: Double) = String.format(Locale.US, "%.9g", v)
    private fun quoted(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

    private fun csv(out: OutputStream, f: Frame) {
        val w = out.bufferedWriter()
        val t = f.traces.first()
        w.write("time_s" + f.traces.joinToString("") { if (it.high == null) ",ch${it.channel}_V" else ",ch${it.channel}_min_V,ch${it.channel}_max_V" } + "\n")
        for (i in 0 until f.traces.minOf { it.size }) {
            w.write(num(t.t0 + i * t.dt))
            for (x in f.traces) { w.write("," + num(x.low[i].toDouble())); x.high?.let { w.write("," + num(it[i].toDouble())) } }
            w.write("\n")
        }
        w.flush()
    }

    private fun write(uri: Uri, body: (OutputStream) -> Boolean) = viewModelScope.launch(Dispatchers.IO) {
        notice.value = try {
            val good = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use(body) ?: false
            if (good) say(R.string.file_saved) else say(R.string.nothing_to_save)
        } catch (e: Exception) { say(R.string.save_failed, e.said()) }
    }

    fun saveScreen(uri: Uri) = viewModelScope.launch {
        val bmp = meter.fetchScreen().await()
        if (bmp == null) notice.value = say(R.string.no_screen_image) else write(uri) { it.write(bmp); true }
    }

    fun startLog(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        try {
            log = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.also { it.write("time,function,value,unit\n".toByteArray()) }
            logging.value = log != null
        } catch (e: Exception) { notice.value = say(R.string.log_failed, e.said()) }
    }
    fun stopLog() { logging.value = false; val f = log; log = null; viewModelScope.launch(Dispatchers.IO) { runCatching { f?.close() } } }
    private suspend fun writeLog(d: DmmState) {
        val f = log ?: return
        val time = java.time.LocalDateTime.now().toString()
        val value = if (d.overload) "OL" else if (d.value.isFinite()) num(d.shown(d.value)) else ""
        withContext(Dispatchers.IO) {
            try { f.write("$time,${d.function?.tag},$value,${d.unit}\n".toByteArray()); f.flush() }
            catch (e: Exception) { notice.value = say(R.string.log_stopped, e.said()); stopLog() }
        }
    }

    override fun onCleared() { runCatching { log?.close() } }

    private inline fun android.content.SharedPreferences.edit(change: android.content.SharedPreferences.Editor.() -> Unit) = edit().apply(change).apply()

    companion object { const val TREND_KEEP_MS = 3600_000L }
}
