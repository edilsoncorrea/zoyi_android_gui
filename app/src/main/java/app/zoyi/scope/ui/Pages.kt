package app.zoyi.scope.ui

import app.zoyi.scope.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zoyi.scope.MainViewModel
import app.zoyi.scope.core.*

// ---- Multimeter --------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DmmScreen(vm: MainViewModel) {
    val d by vm.meter.dmm.collectAsStateWithLifecycle()
    val trend by vm.trend.collectAsStateWithLifecycle()
    val logging by vm.logging.collectAsStateWithLifecycle()
    var minutes by rememberSaveable { mutableStateOf(5) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::startLog) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(d.function?.label?.text() ?: "--", fontWeight = FontWeight.Bold)
            if (d.automatic) Text("AUTO", color = Ink.good) else Text("MANUAL", color = Ink.trigger)
            if (d.hold) Text("HOLD", color = Ink.bad)
            if (d.relative) Text("REL", color = Ink.channels[1])
            if (d.health != 0 && !d.overload) Text(tr(R.string.no_valid_reading), color = Ink.dim)
        }
        Text(if (d.overload) "OL ${d.unit}" else d.text(d.value), color = Ink.channels[0], fontSize = 52.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
            maxLines = 1, modifier = Modifier.align(Alignment.CenterHorizontally))
        if (d.hertz.isFinite()) Text(si(d.hertz, "Hz", 5), color = Ink.text, fontSize = 20.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in DmmFunction.entries) Key(f.label.text(), Modifier.widthIn(min = 78.dp), f == d.function) { vm.meter.dmmSet("fn", f.command) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Key("Hold", Modifier.weight(1f), d.hold) { vm.meter.dmmSet("hold", "SYST:DMM:HOLD ${if (d.hold) 0 else 1}") }
            Key("Rel", Modifier.weight(1f), d.relative) { vm.meter.dmmSet("rel", "SYST:DMM:REL ${if (d.relative) 0 else 1}") }
            Key("Hz", Modifier.weight(1f), d.hertz.isFinite(), enabled = d.function?.tag?.endsWith("AC") == true) { vm.meter.dmmSet("hz", if (d.hertz.isFinite()) "FUNC2 NONE" else "FUNC2 FREQ") }
            Key(if (d.fahrenheit) "°F" else "°C", Modifier.weight(1f), enabled = d.function == DmmFunction.Temperature) { vm.meter.dmmSet("unit", "SYST:DMM:TEMP:UNIT ${if (d.fahrenheit) "C" else "F"}") }
        }
        Pick(tr(R.string.range), listOf(0 to tr(R.string.automatic_f)) + d.ranges.mapIndexed { i, r -> i + 1 to si(r, d.unit, 5, trim = true) }, if (d.automatic) 0 else d.range,
            Modifier.fillMaxWidth(), d.ranges.isNotEmpty()) { vm.meter.dmmSet("range", if (it == 0) "AUTO 1" else "RANG $it") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.dmm_statistics, d.text(d.min), d.text(d.average), d.text(d.max)), fontSize = 13.sp, modifier = Modifier.weight(1f))
            Key(tr(R.string.reset)) { vm.meter.dmmSet("stat", "SYST:DMM:STAT:RES") }
        }
        Trend(trend, minutes, d, Modifier.fillMaxWidth().height(160.dp))
        Choice(listOf(1, 5, 15).map { it to tr(R.string.minutes, it) } + (60 to tr(R.string.hours, 1)), minutes) { minutes = it }
        Key(if (logging) tr(R.string.stop_recording) else tr(R.string.record_csv), Modifier.fillMaxWidth(), logging, Ink.bad) { if (logging) vm.stopLog() else file.launch("zoyi_dmm.csv") }
    }
}

@Composable
private fun Trend(points: List<Pair<Long, Double>>, minutes: Int, d: DmmState, modifier: Modifier) {
    val end = points.lastOrNull()?.first ?: 0L
    val shown = points.filter { it.first > end - minutes * 60_000L }
    val valid = shown.filter { it.second.isFinite() }
    var low = valid.minOfOrNull { it.second } ?: 0.0
    var high = valid.maxOfOrNull { it.second } ?: 1.0
    val pad = ((high - low) * 0.1).takeIf { it > 0 } ?: (kotlin.math.abs(high) * 0.05 + 1e-9)
    low -= pad; high += pad
    Box(modifier.background(Ink.plot)) {
        Canvas(Modifier.fillMaxSize()) {
            for (i in 1..3) drawLine(Ink.grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4))
            val path = Path()
            var pen = false
            var before = 0L
            for ((t, v) in shown) {
                if (!v.isFinite() || t - before > 5000) pen = false
                before = t
                if (!v.isFinite()) continue
                val x = size.width * (1 - (end - t) / (minutes * 60_000f))
                val y = (size.height * (1 - (v - low) / (high - low))).toFloat()
                if (pen) path.lineTo(x, y) else path.moveTo(x, y)
                pen = true
            }
            drawPath(path, Ink.channels[0], style = Stroke(1.6f * density))
        }
        if (valid.isNotEmpty()) {
            Text(d.text(high), color = Ink.dim, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(3.dp))
            Text(d.text(low), color = Ink.dim, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomStart).padding(3.dp))
        }
    }
}

// ---- Generator -----------------------------------------------------------------

@Composable
fun GenScreen(vm: MainViewModel) {
    val g by vm.meter.gen.collectAsStateWithLifecycle()
    val caps by vm.meter.caps.collectAsStateWithLifecycle()
    val simulator by vm.meter.simulator.collectAsStateWithLifecycle()
    val kind = caps.generator.ifEmpty { "DAC" }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Key(if (g.output) tr(R.string.output_on) else tr(R.string.output_off), Modifier.fillMaxWidth().height(52.dp), g.output, Ink.good) { vm.meter.genCommand("OUT", "OUTP ${if (g.output) 0 else 1}") }
        val shapes = GenState.shapes(kind)
        if (shapes.size > 1) for (row in shapes.chunked(if (shapes.size == 4) 2 else 3)) Choice(row.map { it to GenState.names.getValue(it).text() }, g.shape) { vm.meter.genShape(it) }
        else Text(tr(R.string.square_3v), color = Ink.dim)
        for (f in GenState.fields(kind, g.shape)) Setting(f, g.values[f]) { vm.meter.genSet(f, it) }
        if (kind == "AWG") Text(tr(R.string.amplitude_note), color = Ink.dim, fontSize = 12.sp)
        if (kind == "DAC") {
            Pick(tr(R.string.gen_level), listOf("DED" to tr(R.string.dedicated), "LOW" to tr(R.string.low), "HIGH" to tr(R.string.high), "CUST" to tr(R.string.custom)), listOf("DED", "LOW", "HIGH", "CUST").firstOrNull { g.profile.startsWith(it) }, Modifier.fillMaxWidth()) { vm.meter.genCommand("PROF", "SOUR:LEV:PROF $it") }
            Pick(tr(R.string.square_output), listOf("FACT" to tr(R.string.factory), "PWM" to "PWM"), if (g.drive.startsWith("PWM")) "PWM" else "FACT", Modifier.fillMaxWidth()) { vm.meter.genCommand("DRIV", "SOUR:SQU:DRIV $it") }
        }
        if (g.startup.isNotEmpty()) Pick(tr(R.string.on_entering_gen), listOf("OFF" to tr(R.string.off_f), "REST" to tr(R.string.as_it_was)), if (g.startup.startsWith("REST")) "REST" else "OFF", Modifier.fillMaxWidth()) { vm.meter.genCommand("STAR", "OUTP:STAR $it") }
        Text(tr(R.string.output_stays), color = Ink.dim, fontSize = 12.sp)
        if (simulator) SimulatorPanel(vm)
    }
}

@Composable
private fun Setting(f: GenField, value: Double?, set: (Double) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val v = value ?: f.low
    val step = when (f) {
        GenField.Frequency -> Double.NaN
        GenField.Amplitude, GenField.Offset -> 0.05
        else -> if (f.high > 1000) 50.0 else 1.0
    }
    val text = when {
        value == null -> "--"
        f.unit == "%" -> fixed(v, 1) + " %"
        f.unit.isEmpty() -> fixed(v, 0)
        else -> si(v, f.unit, 5, trim = true)
    }
    Stepper(f.label.text(), text, Modifier.fillMaxWidth(), onValue = { asking = true }) { by ->
        set((if (step.isNaN()) nextFrequency(v, by) else v + by * step).coerceIn(f.low, f.high))
    }
    if (asking) NumberDialog(f.label.text(), "", f.unit, { asking = false }) { set(it.coerceIn(f.low, f.high)) }
}

private fun nextFrequency(v: Double, by: Int): Double {
    val ladder = (-1..7).flatMap { e -> listOf(1.0, 2.0, 5.0).map { it * Math.pow(10.0, e.toDouble()) } }
    return if (by > 0) ladder.firstOrNull { it > v * 1.001 } ?: v else ladder.lastOrNull { it < v * 0.999 } ?: v
}

/** Signals no instrument gives: only with the simulator. */
@Composable
private fun SimulatorPanel(vm: MainViewModel) {
    val external by vm.meter.external.collectAsStateWithLifecycle()
    var shape by rememberSaveable { mutableStateOf("GEN") }
    HorizontalDivider(color = Ink.grid)
    Title(tr(R.string.simulator), Ink.trigger)
    SwitchRow(tr(R.string.external_gen), external, tr(R.string.external_gen_detail)) { vm.meter.setExternal(it) }
    Pick(tr(R.string.input_signal), listOf("GEN" to tr(R.string.from_generator), "HALF" to tr(R.string.wave_half), "POS" to tr(R.string.wave_positive), "UART" to "UART (ZOYI SIM)",
        "CRSF" to tr(R.string.crsf_16), "SBUS" to tr(R.string.sbus_16), "DSH" to "DShot300", "MAVL" to "MAVLink", "DC" to tr(R.string.steady)), shape, Modifier.fillMaxWidth()) {
        shape = it
        vm.meter.command("SIM:CHAN1:SHAP $it")
    }
    if (shape == "UART") Choice(listOf(9600, 19200, 115200).map { it to "$it" }, null) { vm.meter.command("SIM:CHAN1:BAUD $it") }
    Title(tr(R.string.noise))
    Choice(listOf(0.0 to tr(R.string.persistence_none), 0.02 to "20 mV", 0.1 to "100 mV", 0.5 to "500 mV"), null) { vm.meter.command("SIM:CHAN1:NOIS $it") }
}

// ---- Protocol decoder ------------------------------------------------------------

@Composable
fun DecoderScreen(vm: MainViewModel, onShow: () -> Unit) {
    val caps by vm.meter.caps.collectAsStateWithLifecycle()
    val decoded by vm.decoded.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var protocol by rememberSaveable { mutableStateOf(Protocol.Uart) }
    var points by rememberSaveable { mutableStateOf(65536) }
    // Per protocol: inputs, thresholds, inversion and options start from its defaults.
    val sources = remember(protocol, caps.channels) { mutableStateListOf(*protocol.lines.indices.map { if (protocol.difference && caps.channels > 1) 0 else it + 1 }.toTypedArray()) }
    val thresholds = remember(protocol) { mutableStateListOf(*protocol.lines.map { protocol.threshold }.toTypedArray()) }
    val inverts = remember(protocol) { mutableStateListOf(*protocol.lines.map { protocol.inverted }.toTypedArray()) }
    val options = remember(protocol) { mutableStateListOf(*protocol.options.map { it.value }.toTypedArray()) }
    var asking by remember { mutableStateOf<Pair<Say, (Double) -> Unit>?>(null) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::saveDecoded) }
    val possible = protocol.lines.size <= caps.channels

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item { Pick(tr(R.string.protocol), Protocol.entries.map { it to it.title.text() }, protocol, Modifier.fillMaxWidth()) { protocol = it } }
        if (!possible) item { Text(tr(R.string.two_lines, protocol.title.text()), color = Ink.trigger) }
        else items(protocol.lines.indices.toList()) { i ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pick(protocol.lines[i].text(), (1..caps.channels).map { it to "CH$it" } + if (caps.channels > 1) listOf(0 to "CH1 − CH2") else emptyList(), sources.getOrNull(i), Modifier.weight(1f)) { sources[i] = it }
                Key(thresholds[i]?.let { tr(R.string.threshold, si(it, "V", 3)) } ?: tr(R.string.threshold_auto), Modifier.weight(1.2f), thresholds[i] != null) {
                    if (thresholds[i] != null) thresholds[i] = null else asking = say(R.string.threshold_of, protocol.lines[i]) to { v -> thresholds[i] = v }
                }
                Key(tr(R.string.invert), Modifier.weight(0.9f), inverts[i]) { inverts[i] = !inverts[i] }
            }
        }
        items(protocol.options.indices.toList()) { i ->
            val o = protocol.options[i]
            if (o.choices.isNotEmpty()) Pick(o.label.text(), o.choices.mapIndexed { n, t -> n to t.text() }, options[i].toInt(), Modifier.fillMaxWidth()) { options[i] = it.toDouble() }
            else Row(Modifier.fillMaxWidth().background(Ink.panel).clickable { asking = o.label to { v -> options[i] = v } }.padding(12.dp)) {
                Text(o.label.text(), Modifier.weight(1f), color = Ink.dim, fontSize = 14.sp)
                Text(fixed(options[i], 3).trimEnd('0').trimEnd('.', ','), fontWeight = FontWeight.SemiBold)
            }
        }
        item {
            Pick(tr(R.string.samples_around), listOf(16384, 65536, 262144, 0).map { it to if (it == 0) tr(R.string.all_f) else tr(R.string.thousand, it / 1024) }, points, Modifier.fillMaxWidth()) { points = it }
        }
        item {
            Key(tr(R.string.stop_and_decode), Modifier.fillMaxWidth(), true, enabled = possible && busy == null) {
                vm.decode(protocol, points, sources.toList(), thresholds.toList(), inverts.toList(), options.toList())
            }
        }
        busy?.let { b -> item { LinearProgressIndicator({ b }, Modifier.fillMaxWidth()) } }
        decoded?.let { d ->
            item {
                Text(tr(R.string.decoded_summary, d.protocol.title.text(), d.events.size, d.events.count { it.error }, d.points, si(d.rate, "S/s", 3, trim = true), d.thresholds.joinToString { si(it.toDouble(), "V", 3) }), color = Ink.dim, fontSize = 13.sp)
                for (n in d.notes) Text(n, color = Ink.trigger, fontSize = 13.sp)
                if (d.events.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Key(tr(R.string.see_on_scope), Modifier.weight(1f)) { onShow() }
                    Key(tr(R.string.save_csv), Modifier.weight(1f)) { file.launch("zoyi_${d.protocol.name.lowercase()}.csv") }
                }
            }
            items(d.events) { e ->
                Row(Modifier.fillMaxWidth().clickable { vm.show((e.start + e.end) / 2, (e.end - e.start) * 6); onShow() }.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(si(e.start, "s", 5), color = Ink.dim, fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    Text(e.type, color = if (e.error) Ink.bad else Ink.text, fontSize = 13.sp, modifier = Modifier.width(76.dp))
                    Text(e.data, color = if (e.error) Ink.bad else Ink.channel(d.channel), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
    asking?.let { (title, set) -> NumberDialog(title.text(), "", "", { asking = null }, set) }
}

// ---- Console ------------------------------------------------------------------------

@Composable
fun ConsoleScreen(vm: MainViewModel) {
    val lines by vm.console.collectAsStateWithLifecycle()
    val identity by vm.meter.identity.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var hold by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    DisposableEffect(Unit) { vm.recordConsole = true; onDispose { vm.recordConsole = false } }
    val shown = remember(hold) { mutableStateOf(lines) }
    if (!hold) shown.value = lines
    LaunchedEffect(shown.value.size, shown.value.lastOrNull()) { if (shown.value.isNotEmpty() && !hold) list.scrollToItem(shown.value.size - 1) }
    fun send() { if (text.isNotBlank()) { vm.meter.command(text.trim()); text = "" } }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(identity, color = Ink.dim, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Ink.plot).padding(6.dp), state = list) {
            items(shown.value) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = when (it.firstOrNull()) { '>' -> Ink.channels[1]; '!' -> Ink.bad; else -> Ink.text }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("*IDN?") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }))
            Key(tr(R.string.send)) { send() }
            Key(tr(R.string.freeze), on = hold) { hold = !hold }
        }
    }
}
