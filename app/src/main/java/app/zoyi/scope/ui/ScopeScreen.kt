package app.zoyi.scope.ui

import app.zoyi.scope.R
import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zoyi.scope.MainViewModel
import app.zoyi.scope.Persistence
import app.zoyi.scope.core.*
import kotlin.math.abs

private enum class Tab(val title: Int) { Channel(R.string.tab_channel), Time(R.string.tab_time), Trigger(R.string.tab_trigger), Cursors(R.string.tab_cursors), Measure(R.string.tab_measure), View(R.string.tab_view) }

@Composable
fun ScopeScreen(vm: MainViewModel) {
    val s by vm.meter.scope.collectAsStateWithLifecycle()
    val frame by vm.meter.frame.collectAsStateWithLifecycle()
    val overview by vm.meter.overview.collectAsStateWithLifecycle()
    val measures by vm.meter.measures.collectAsStateWithLifecycle()
    val caps by vm.meter.caps.collectAsStateWithLifecycle()
    val window by vm.window.collectAsStateWithLifecycle()
    val shift by vm.shift.collectAsStateWithLifecycle()
    val cursors by vm.cursors.collectAsStateWithLifecycle()
    val display by vm.display.collectAsStateWithLifecycle()
    val selected by vm.channel.collectAsStateWithLifecycle()
    val decoded by vm.decoded.collectAsStateWithLifecycle()
    val decodedSequence by vm.decodedSequence.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Channel) }
    val channels = caps.channels
    val view = vm.view(s, window, shift)

    val plot: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Status(vm, s, view.center, view.span)
            WaveView(vm, frame, s, view, cursors, display, measures, channels, selected,
                decoded.takeIf { !s.running && frame?.sequence == decodedSequence }, Modifier.fillMaxWidth().weight(1f))
            if (!s.rolling && caps.envelope) Overview(vm, overview, frame, s, view, Modifier.fillMaxWidth().height(34.dp))
            if (cursors.active) CursorBar(vm, cursors, channels)
            Readings(vm, s, measures, channels)
        }
    }
    val panel: @Composable () -> Unit = {
        val rows = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 6
        for (row in Tab.entries.chunked(rows)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((t, title) in row.map { it to tr(it.title) }) Key(title, Modifier.weight(if (rows == 3) 1f else title.length + 2f), t == tab, pad = 3.dp) { tab = t }
        }
        when (tab) {
            Tab.Channel -> ChannelPanel(vm, s, channels, selected)
            Tab.Time -> TimePanel(vm, s, view.span)
            Tab.Trigger -> TriggerPanel(vm, s, channels)
            Tab.Cursors -> CursorPanel(vm, cursors, channels)
            Tab.Measure -> MeasurePanel(vm)
            Tab.View -> ViewPanel(vm, channels)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
            plot(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(310.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RunRow(vm, s)
                panel()
            }
        } else Column(Modifier.fillMaxSize()) {
            plot(Modifier.weight(1f))
            Column(Modifier.fillMaxWidth().height(272.dp).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RunRow(vm, s)
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { panel() }
            }
        }
    }
}

@Composable
private fun Status(vm: MainViewModel, s: ScopeState, center: Double, span: Double) {
    val (text, color) = when {
        s.rolling -> "ROLL" to Ink.good
        !s.running || s.status == "STOP" -> tr(R.string.state_stopped) to Ink.bad
        s.status == "WAIT" -> tr(R.string.state_waiting) to Ink.trigger
        s.status == "TD" -> tr(R.string.state_triggered) to Ink.good
        else -> s.status.ifEmpty { "..." } to Ink.good
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text("${si(span / DIVISIONS_X, "s", 3, trim = true)}/div", fontSize = 13.sp)
        s.channels.forEachIndexed { i, c -> if (c.on && i < vm.meter.caps.value.channels) Text("CH${i + 1} ${si(c.scale, "V", 3, trim = true)}/div ${c.coupling}", color = Ink.channel(i + 1), fontSize = 13.sp) }
        if (s.sampleRate > 0) Text(si(s.sampleRate, "S/s", 3, trim = true), color = Ink.dim, fontSize = 13.sp)
        if (abs(center - s.center) > span / 200) Text(tr(R.string.back_to_center), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, modifier = Modifier.clickable { vm.recenter() })
    }
}

@Composable
private fun RunRow(vm: MainViewModel, s: ScopeState) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Key(if (s.running) tr(R.string.stop) else tr(R.string.run), Modifier.weight(1.2f), true, if (s.running) Ink.bad else Ink.good) { vm.meter.runStop(!s.running) }
        Key(tr(R.string.single), Modifier.weight(1f)) { vm.meter.single() }
        Key(tr(R.string.force), Modifier.weight(1f)) { vm.meter.force() }
        Key("Auto", Modifier.weight(1f)) { vm.meter.autoSetup() }
    }
}

@Composable
private fun Readings(vm: MainViewModel, s: ScopeState, measures: Map<Int, Measures>, channels: Int) {
    val readings by vm.readings.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().background(Ink.panel)) {
        for (ch in 1..channels) if (s.channels[ch - 1].on) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (r in readings) Row {
                Text(r.tag.text() + " ", color = Ink.dim, fontSize = 13.sp)
                Text(r.format(measures[ch]?.get(r)), color = Ink.channel(ch), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            if (s.trigger.source == ch && s.counter.isFinite()) Row {
                Text(tr(R.string.counter) + " ", color = Ink.dim, fontSize = 13.sp)
                Text(si(s.counter, "Hz", 6), color = Ink.trigger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Fine steps for the chosen cursor, always under the plot while cursors are in use. */
@Composable
private fun CursorBar(vm: MainViewModel, c: Cursors, channels: Int) {
    Row(Modifier.fillMaxWidth().background(Ink.background).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (which in Cursor.entries) if (if (which.isTime) c.time else c.level) {
            val color = if (which.isTime) Ink.time else Ink.level
            Box(Modifier.padding(3.dp).size(46.dp, 38.dp).clip(RoundedCornerShape(8.dp)).background(if (c.selected == which) color else Ink.panel)
                .clickable { vm.cursors.value = c.copy(selected = which) }, contentAlignment = Alignment.Center) {
                Text((if (which.isTime) "t" else "V") + which.label, color = if (c.selected == which) Ink.background else color, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.weight(1f))
        val chosen = c.selected
        if (chosen != null) {
            Text(si(c[chosen], if (chosen.isTime) "s" else "V", 5), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = if (chosen.isTime) Ink.time else Ink.channel(if (channels > 1) c.channel else 1))
            Repeat("−", tr(R.string.cursor_back)) { vm.nudge(-1) }
            Repeat("+", tr(R.string.cursor_forward)) { vm.nudge(1) }
        }
    }
}

@Composable
private fun CursorPanel(vm: MainViewModel, c: Cursors, channels: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Key(tr(R.string.tab_time), Modifier.weight(1f), c.time, Ink.time) { vm.toggleTimeCursors() }
        Key(tr(R.string.gen_level), Modifier.weight(1f), c.level, Ink.level) { vm.toggleLevelCursors() }
        Key(tr(R.string.bring_to_screen), Modifier.weight(1.3f), enabled = c.active) { vm.bringCursors() }
    }
    if (channels > 1) Choice(listOf(1 to tr(R.string.measure_ch, 1), 2 to tr(R.string.measure_ch, 2)), c.channel, color = Ink.channel(c.channel)) { vm.cursorChannel(it) }
    if (c.time) Table(Ink.time, "tA" to si(c.tA, "s"), "tB" to si(c.tB, "s"), "Δt" to si(c.dt, "s"), "1/Δt" to si(c.frequency, "Hz"))
    if (c.level) Table(Ink.level, "VA" to si(c.vA, "V"), "VB" to si(c.vB, "V"), "ΔV" to si(c.dv, "V"))
    SwitchRow(tr(R.string.snap), c.snap, tr(R.string.snap_detail)) { vm.setSnap(it) }
    Text(tr(R.string.cursor_help), color = Ink.dim, fontSize = 12.sp)
}

@Composable
private fun Table(color: androidx.compose.ui.graphics.Color, vararg cells: Pair<String, String>) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    for ((k, v) in cells) Column { Text(k, color = Ink.dim, fontSize = 11.sp); Text(v, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun ChannelPanel(vm: MainViewModel, s: ScopeState, channels: Int, selected: Int) {
    val ch = selected.coerceAtMost(channels)
    val c = s.channels[ch - 1]
    val color = Ink.channel(ch)
    var asking by remember { mutableStateOf(false) }
    if (channels > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (n in 1..channels) Key("CH$n", Modifier.weight(1f), n == ch, Ink.channel(n)) { vm.channel.value = n }
        Key(if (c.on) tr(R.string.on) else tr(R.string.off), Modifier.weight(1.2f), c.on, color) { vm.meter.setOn(ch, !c.on) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Stepper(tr(R.string.scale), "${si(c.scale, "V", 3, trim = true)}/div", Modifier.weight(1f), color) { vm.stepScale(ch, it) }
        Stepper(tr(R.string.position), si(c.offset, "V", 3), Modifier.weight(1f), color, onValue = { asking = true }) { vm.meter.setOffset(ch, c.offset + it * c.scale / 20) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Choice(listOf("DC" to "DC", "AC" to "AC"), c.coupling, Modifier.weight(1f), color) { vm.meter.setCoupling(ch, it) }
        Pick(tr(R.string.probe), listOf(1.0, 10.0, 100.0, 1000.0).map { it to "${it.toInt()}×" }, c.probe, Modifier.weight(1f)) { vm.meter.setProbe(ch, it) }
    }
    if (channels == 1) Key(if (c.on) tr(R.string.channel_on) else tr(R.string.channel_off), Modifier.fillMaxWidth(), c.on, color) { vm.meter.setOn(1, !c.on) }
    if (asking) NumberDialog(tr(R.string.position_of_ch, ch), "0", "V", { asking = false }) { vm.meter.setOffset(ch, it) }
}

@Composable
private fun TimePanel(vm: MainViewModel, s: ScopeState, span: Double) {
    // More to the right of the button means more time on the screen, as on the meter.
    Stepper(if (s.running) tr(R.string.timebase) else tr(R.string.zoom_capture), "${si(span / DIVISIONS_X, "s", 3, trim = true)}/div", Modifier.fillMaxWidth()) { vm.stepTimebase(it) }
    Stepper(tr(R.string.trigger_position), fixed(s.position, 0) + " %", Modifier.fillMaxWidth(), enabled = s.running) { vm.meter.setPosition(s.position + it) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in listOf(10.0, 50.0, 90.0)) Key("${p.toInt()} %", Modifier.weight(1f), enabled = s.running) { vm.meter.setPosition(p) }
        Key(tr(R.string.center), Modifier.weight(1.2f)) { vm.recenter() }
    }
    SwitchRow(tr(R.string.roll_mode), s.roll, tr(R.string.roll_detail)) { vm.meter.setRoll(it) }
}

@Composable
private fun TriggerPanel(vm: MainViewModel, s: ScopeState, channels: Int) {
    val t = s.trigger
    var asking by remember { mutableStateOf(false) }
    val scale = s.channels[(t.source - 1).coerceIn(0, 1)].scale
    Choice(listOf("AUTO" to "Auto", "NORM" to "Normal", "SING" to tr(R.string.single)), t.sweep, color = Ink.trigger) { vm.meter.setSweep(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Choice(listOf("POS" to tr(R.string.rising), "NEG" to tr(R.string.falling)), t.slope, Modifier.weight(1f), Ink.trigger) { vm.meter.setSlope(it) }
        if (channels > 1) Choice(listOf(1 to "CH1", 2 to "CH2"), t.source, Modifier.weight(0.7f), Ink.trigger) { vm.meter.setSource(it) }
    }
    Stepper(tr(R.string.gen_level), si(t.level, "V", 3), Modifier.fillMaxWidth(), Ink.trigger, onValue = { asking = true }) { vm.meter.setLevel(t.level + it * scale / 20) }
    Pick(tr(R.string.opt_type), listOf("EDGE" to tr(R.string.trigger_edge), "PULS" to tr(R.string.trigger_pulse), "RUNT" to "Runt", "SLOP" to tr(R.string.trigger_slope), "VID" to tr(R.string.trigger_video)), t.mode, Modifier.fillMaxWidth()) { vm.meter.setTriggerMode(it) }
    SwitchRow(tr(R.string.noise_reject), t.noiseReject) { vm.meter.setNoiseReject(it) }
    if (asking) NumberDialog(tr(R.string.trigger_level), "0", "V", { asking = false }) { vm.meter.setLevel(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeasurePanel(vm: MainViewModel) {
    val on by vm.readings.collectAsStateWithLifecycle()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (r in Reading.entries) Key(r.title.text(), on = r in on) { vm.toggleReading(r) }
    }
}

@Composable
private fun ViewPanel(vm: MainViewModel, channels: Int) {
    val d by vm.display.collectAsStateWithLifecycle()
    val shown = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::saveShown) }
    val whole = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::saveRecord) }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/bmp")) { it?.let(vm::saveScreen) }
    Title(tr(R.string.persistence))
    Choice(Persistence.entries.map { it to it.label.text() }, d.persistence) { vm.setDisplay(d.copy(persistence = it)) }
    SwitchRow(tr(R.string.smooth), d.sinc, tr(R.string.smooth_detail)) { vm.setDisplay(d.copy(sinc = it)) }
    if (channels > 1) SwitchRow(tr(R.string.xy_mode), d.xy, tr(R.string.xy_detail)) { vm.setDisplay(d.copy(xy = it)) }
    Title(tr(R.string.save))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Key(tr(R.string.csv_screen), Modifier.weight(1f)) { shown.launch("zoyi_screen.csv") }
        Key(tr(R.string.csv_full), Modifier.weight(1f)) { whole.launch("zoyi_record.csv") }
        Key(tr(R.string.meter_image), Modifier.weight(1.4f)) { screen.launch("zoyi_screen.bmp") }
    }
}
