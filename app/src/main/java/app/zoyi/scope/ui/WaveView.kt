package app.zoyi.scope.ui

import app.zoyi.scope.R
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoyi.scope.Display
import app.zoyi.scope.MainViewModel
import app.zoyi.scope.Persistence
import app.zoyi.scope.Window
import app.zoyi.scope.core.*
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Everything a drawing or a touch needs: the plot's place on the canvas and its scales. */
class Plot(size: Size, density: Density, val view: Window, val scope: ScopeState) {
    val dp = density.density
    /** Strips above and below the plot hold the handles, so a finger never covers the trace. */
    val area = Rect(0f, 22 * dp, size.width, size.height - 30 * dp)
    val left = view.center - view.span / 2
    fun x(t: Double) = (area.left + (t - left) / view.span * area.width).toFloat()
    fun time(x: Float) = left + (x - area.left) / area.width * view.span
    fun y(ch: Int, v: Double): Float {
        val c = scope.channels[ch - 1]
        return (area.center.y - (v + c.offset) / c.scale * area.height / DIVISIONS_Y).toFloat()
    }
    fun volts(ch: Int, y: Float): Double {
        val c = scope.channels[ch - 1]
        return (area.center.y - y) / area.height * DIVISIONS_Y * c.scale - c.offset
    }
    val secondsPerPixel get() = view.span / area.width
    fun voltsPerPixel(ch: Int) = DIVISIONS_Y * scope.channels[ch - 1].scale / area.height

    /** Handle of a cursor: on the bottom strip for time, near the right edge for level. Off the screen it waits at the edge. */
    fun handle(c: Cursor, cursors: Cursors): Offset =
        if (c.isTime) Offset(x(cursors[c]).coerceIn(area.left + 14 * dp, area.right - 14 * dp), area.bottom + 15 * dp)
        else Offset(area.right - 62 * dp, y(cursors.channel, cursors[c]).coerceIn(area.top + 12 * dp, area.bottom - 12 * dp))
    fun bridge(isTime: Boolean, c: Cursors): Offset =
        if (isTime) Offset(((x(c.tA) + x(c.tB)) / 2).coerceIn(area.left + 50 * dp, area.right - 50 * dp), area.top + 14 * dp)
        else Offset(area.left + 74 * dp, ((y(c.channel, c.vA) + y(c.channel, c.vB)) / 2).coerceIn(area.top + 14 * dp, area.bottom - 14 * dp))
    fun offsetTag(ch: Int) = Offset(area.left + 13 * dp, y(ch, 0.0).coerceIn(area.top + 8 * dp, area.bottom - 8 * dp))
    fun levelTag() = Offset(area.right - 12 * dp, y(scope.trigger.source.coerceIn(1, 2), scope.trigger.level).coerceIn(area.top + 8 * dp, area.bottom - 8 * dp))
    fun positionTag() = Offset(x(0.0).coerceIn(area.left + 10 * dp, area.right - 10 * dp), 10 * dp)
}

internal sealed interface Grip {
    data class One(val cursor: Cursor) : Grip
    data class Both(val isTime: Boolean) : Grip
    data class ChannelZero(val channel: Int) : Grip
    data object TriggerLevel : Grip
    data object TriggerPosition : Grip
    data object Ground : Grip
}

internal fun Plot.gripAt(p: Offset, c: Cursors, channels: Int): Grip {
    fun near(o: Offset, reach: Float) = hypot(p.x - o.x, p.y - o.y) <= reach * dp
    val shown = Cursor.entries.filter { if (it.isTime) c.time else c.level }
    // The selected cursor wins when two are close, so it can always be taken apart from the other.
    val order = shown.sortedBy { if (it == c.selected) 0f else hypot(p.x - handle(it, c).x, p.y - handle(it, c).y) + 1f }
    order.firstOrNull { near(handle(it, c), 30f) }?.let { return Grip.One(it) }
    if (c.time && near(bridge(true, c), 26f)) return Grip.Both(true)
    if (c.level && near(bridge(false, c), 26f)) return Grip.Both(false)
    if (near(levelTag(), 26f)) return Grip.TriggerLevel
    (1..channels).filter { scope.channels[it - 1].on }.minByOrNull { abs(offsetTag(it).y - p.y) }?.let { if (near(offsetTag(it), 26f)) return Grip.ChannelZero(it) }
    if (p.y < area.top && near(positionTag(), 26f)) return Grip.TriggerPosition
    // The lines themselves, anywhere along them.
    shown.map { it to if (it.isTime) abs(p.x - x(c[it])) else abs(p.y - y(c.channel, c[it])) }
        .filter { it.second <= 18 * dp }.minByOrNull { if (it.first == c.selected) -1f else it.second }?.let { return Grip.One(it.first) }
    return Grip.Ground
}

/** Afterglow of the old traces, in a bitmap that fades a little at each frame. */
private class Afterglow {
    private var bitmap: Bitmap? = null
    private var key: Any? = null
    private var last: Frame? = null
    private var time = 0L

    fun image(size: Size, frame: Frame, key: Any, mode: Persistence, paths: List<Pair<Path, Color>>, width: Float): Bitmap? {
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 0 || h <= 0) return null
        var b = bitmap
        if (b == null || b.width != w || b.height != h) { b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); bitmap = b }
        if (this.key != key) { b!!.eraseColor(0); this.key = key; last = null }
        if (last !== frame) {
            val canvas = android.graphics.Canvas(b!!)
            val now = System.currentTimeMillis()
            if (last != null && mode.seconds.isFinite()) {
                val keep = exp(-(now - time) / 1000.0 / mode.seconds * 2)
                canvas.drawPaint(Paint().apply { color = android.graphics.Color.argb((keep * 255).toInt().coerceIn(0, 254), 0, 0, 0); xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            }
            time = now
            for ((path, color) in paths) canvas.drawPath(path.asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = width; this.color = color.copy(alpha = 0.6f).toArgb()
            })
            last = frame
        }
        return b
    }
}

fun tracePath(t: Trace, plot: Plot, sinc: Boolean): Path {
    val path = Path()
    val first = max(0, t.at(plot.left) - 2)
    val last = min(t.size - 1, t.at(plot.left + plot.view.span) + 2)
    if (last <= first) return path
    val high = t.high
    if (high != null) {
        var up = true
        for (i in first..last) {
            val x = plot.x(t.t0 + i * t.dt)
            val a = plot.y(t.channel, (if (up) t.low[i] else high[i]).toDouble())
            if (i == first) path.moveTo(x, a) else path.lineTo(x, a)
            path.lineTo(x, plot.y(t.channel, (if (up) high[i] else t.low[i]).toDouble()))
            up = !up
        }
        return path
    }
    val pixels = t.dt / plot.secondsPerPixel // between two samples
    if (sinc && pixels > 1.5) {
        val step = 1.5 * plot.secondsPerPixel / t.dt
        var u = first.toDouble()
        path.moveTo(plot.x(t.t0 + u * t.dt), plot.y(t.channel, Curve.at(t.low, u)))
        while (u < last) {
            u = min(u + step, last.toDouble())
            path.lineTo(plot.x(t.t0 + u * t.dt), plot.y(t.channel, Curve.at(t.low, u)))
        }
    } else for (i in first..last) {
        val x = plot.x(t.t0 + i * t.dt)
        val y = plot.y(t.channel, t.low[i].toDouble())
        if (i == first) path.moveTo(x, y) else path.lineTo(x, y)
    }
    return path
}

@Composable
fun WaveView(
    vm: MainViewModel, frame: Frame?, scope: ScopeState, view: Window, cursors: Cursors, display: Display,
    measures: Map<Int, Measures>, channels: Int, selected: Int, decoded: Decoded?, modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val noChannel = tr(R.string.no_channel_on)
    val waiting = tr(R.string.waiting_signal)
    val fineText = tr(R.string.fine_control)
    val haptic = LocalHapticFeedback.current
    val afterglow = remember { Afterglow() }
    var grip by remember { mutableStateOf<Grip?>(null) }
    var fine by remember { mutableStateOf(false) }

    // The gesture outlives many frames: it always looks at the newest state.
    val nowFrame by rememberUpdatedState(frame)
    val nowScope by rememberUpdatedState(scope)
    val nowView by rememberUpdatedState(view)
    val nowCursors by rememberUpdatedState(cursors)
    val nowMeasures by rememberUpdatedState(measures)
    val nowChannels by rememberUpdatedState(channels)
    val nowSelected by rememberUpdatedState(selected)
    val nowXy by rememberUpdatedState(display.xy)

    Canvas(modifier.pointerInput(Unit) {
        var lastTap = 0L
        var lastTapAt = Offset.Zero
        awaitEachGesture {
            fun plot() = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, nowView, nowScope)
            val down = awaitFirstDown()
            if (nowXy) return@awaitEachGesture
            val held = plot().gripAt(down.position, nowCursors, nowChannels)
            down.consume()
            grip = held
            if (held !is Grip.Ground) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (held is Grip.One) vm.cursors.value = nowCursors.copy(selected = held.cursor)
            if (held is Grip.ChannelZero) vm.channel.value = held.channel

            // Where the thing held would be without snapping or limits.
            var value = when (held) {
                is Grip.One -> {
                    // A cursor left off the screen comes back to where its handle is.
                    val p = plot()
                    val at = nowCursors[held.cursor]
                    if (held.cursor.isTime) at.coerceIn(p.left, p.left + p.view.span)
                    else at.coerceIn(p.volts(nowCursors.channel, p.area.bottom), p.volts(nowCursors.channel, p.area.top))
                }
                is Grip.ChannelZero -> nowScope.channels[held.channel - 1].offset
                Grip.TriggerLevel -> nowScope.trigger.level
                Grip.TriggerPosition -> nowScope.position
                else -> 0.0
            }
            var moved = Offset.Zero
            var horizontal: Boolean? = null
            var pinching = false
            var stepX = 1f
            var stepY = 1f
            var spread = Offset.Zero
            var snappedAt = Double.NaN
            val slop = viewConfiguration.touchSlop
            while (true) {
                val event = awaitPointerEvent()
                val fingers = event.changes.filter { it.pressed }
                if (fingers.isEmpty()) { event.changes.forEach { it.consume() }; break }
                val p = plot()
                if (held == Grip.Ground && fingers.size >= 2) {
                    val a = fingers[0].position
                    val b = fingers[1].position
                    val now = Offset(abs(a.x - b.x), abs(a.y - b.y))
                    if (!pinching) { pinching = true; spread = now }
                    val least = 40 * p.dp
                    val fx = if (spread.x > least && now.x > least) now.x / spread.x else 1f
                    val fy = if (spread.y > least && now.y > least) now.y / spread.y else 1f
                    spread = now
                    if (!nowScope.running && fx != 1f) vm.zoomStopped(fx.toDouble(), p.time((a.x + b.x) / 2))
                    else {
                        stepX *= fx
                        if (stepX > 1.45f) { vm.stepTimebase(-1); stepX = 1f } else if (stepX < 0.69f) { vm.stepTimebase(1); stepX = 1f }
                    }
                    stepY *= fy
                    if (stepY > 1.45f) { vm.stepScale(nowSelected, -1); stepY = 1f } else if (stepY < 0.69f) { vm.stepScale(nowSelected, 1); stepY = 1f }
                    fingers.forEach { it.consume() }
                    continue
                }
                val finger = fingers.first()
                var d = finger.positionChange()
                finger.consume()
                if (pinching || d == Offset.Zero) continue
                moved += d
                if (horizontal == null) {
                    if (hypot(moved.x, moved.y) < slop / 2) continue
                    horizontal = abs(moved.x) >= abs(moved.y)
                    d = moved // the start counts too, or what is dragged would trail the finger
                }
                // Away from the line the same movement counts for less, as in a scrubber.
                val isTime = (held as? Grip.One)?.cursor?.isTime ?: (held as? Grip.Both)?.isTime
                fine = isTime != null && (if (isTime) abs(moved.y) else abs(moved.x)) > 90 * p.dp
                val gain = if (fine) 0.15 else 1.0
                when (held) {
                    is Grip.One -> {
                        val c = held.cursor
                        value += if (c.isTime) d.x * gain * p.secondsPerPixel else -d.y * gain * p.voltsPerPixel(nowCursors.channel)
                        var to = value
                        if (nowCursors.snap && !fine) {
                            val reach = 12 * p.dp * if (c.isTime) p.secondsPerPixel else p.voltsPerPixel(nowCursors.channel)
                            val t = nowFrame?.trace(nowCursors.channel)
                            to = Cursors.snapped(value, reach, if (!c.isTime) Cursors.levels(nowMeasures[nowCursors.channel])
                                else t?.let { Cursors.crossings(it, value - 2 * reach, value + 2 * reach) }.orEmpty())
                            if (to != value && abs(to - snappedAt) > reach / 4) { snappedAt = to; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            if (to == value) snappedAt = Double.NaN
                        }
                        vm.cursors.value = vm.cursors.value.with(c, to)
                    }
                    is Grip.Both -> vm.cursors.value = vm.cursors.value.let {
                        it.movedTogether(held.isTime, gain * if (held.isTime) d.x * p.secondsPerPixel else -d.y * p.voltsPerPixel(it.channel))
                    }
                    is Grip.ChannelZero -> { value += -d.y * p.voltsPerPixel(held.channel); vm.meter.setOffset(held.channel, value) }
                    Grip.TriggerLevel -> { value += -d.y * p.voltsPerPixel(nowScope.trigger.source.coerceIn(1, 2)); vm.meter.setLevel(value) }
                    Grip.TriggerPosition -> if (nowScope.running) { value += 100.0 * d.x / p.area.width; vm.meter.setPosition(value) }
                    Grip.Ground -> if (horizontal == true) vm.pan(-d.x * p.secondsPerPixel) else {
                        if (value == 0.0) value = nowScope.channels[nowSelected - 1].offset
                        value += -d.y * p.voltsPerPixel(nowSelected)
                        vm.meter.setOffset(nowSelected, value)
                    }
                }
            }
            grip = null
            fine = false
            if (horizontal == null && !pinching && held == Grip.Ground) {
                val time = System.currentTimeMillis()
                if (time - lastTap < 350 && (down.position - lastTapAt).getDistance() < 60 * density) { vm.recenter(); lastTap = 0 }
                else { lastTap = time; lastTapAt = down.position }
            }
        }
    }) {
        val plot = Plot(size, this, view, scope)
        drawRect(Ink.plot, plot.area.topLeft, plot.area.size)
        drawGrid(plot)
        if (display.xy) { drawXy(plot, frame); return@Canvas }
        val on = frame?.traces.orEmpty().filter { it.channel <= channels && scope.channels[it.channel - 1].on }
            .sortedBy { it.channel == selected } // the selected one on top
        val paths = on.map { tracePath(it, plot, display.sinc) to Ink.channel(it.channel) }
        clipRect(plot.area.left, plot.area.top, plot.area.right, plot.area.bottom) {
            if (display.persistence != Persistence.Off && frame != null && !frame.rolling) {
                val key = listOf(view, scope.channels.map { listOf(it.scale, it.offset, it.on) }, display.persistence)
                afterglow.image(size, frame, key, display.persistence, paths, 1.5f * density)?.let { drawImage(it.asImageBitmap()) }
            }
            for ((path, color) in paths) drawPath(path, color, style = Stroke(1.6f * density, join = StrokeJoin.Round))
            if (decoded != null) drawEvents(plot, decoded, measurer)
        }
        drawTags(plot, channels, selected, measurer)
        drawCursors(plot, cursors, grip, if (fine) fineText else null, measurer)
        (grip as? Grip.One)?.let { drawLens(plot, cursors, it.cursor, paths) }
        if (frame == null) label(measurer, if (scope.channels.take(channels).none { it.on }) noChannel else waiting, plot.area.center, Ink.dim, centered = true)
    }
}

private fun DrawScope.drawGrid(plot: Plot) {
    val a = plot.area
    for (i in 0..DIVISIONS_X) { val x = a.left + a.width * i / DIVISIONS_X; drawLine(if (i == DIVISIONS_X / 2) Ink.axis else Ink.grid, Offset(x, a.top), Offset(x, a.bottom)) }
    for (i in 0..DIVISIONS_Y) { val y = a.top + a.height * i / DIVISIONS_Y; drawLine(if (i == DIVISIONS_Y / 2) Ink.axis else Ink.grid, Offset(a.left, y), Offset(a.right, y)) }
}

private fun DrawScope.drawXy(plot: Plot, frame: Frame?) {
    val x = frame?.trace(1) ?: return
    val y = frame.trace(2) ?: return
    val path = Path()
    val a = plot.area
    val c = plot.scope.channels[0]
    for (i in 0 until min(x.size, y.size)) {
        val px = (a.center.x + (x.low[i] + c.offset) / c.scale * a.width / DIVISIONS_X).toFloat()
        val py = plot.y(2, y.low[i].toDouble())
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    clipRect(a.left, a.top, a.right, a.bottom) { drawPath(path, Ink.good, style = Stroke(1.6f * density)) }
}

private fun DrawScope.label(m: TextMeasurer, text: String, at: Offset, color: Color, box: Color? = null, centered: Boolean = false, size: Int = 12) {
    val t = m.measure(text, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.SemiBold), softWrap = false)
    val pad = 5 * density
    val w = t.size.width + 2 * pad
    val h = t.size.height + pad
    val x = (if (centered) at.x - w / 2 else at.x).coerceIn(0f, max(0f, this.size.width - w))
    val y = (at.y - h / 2).coerceIn(0f, max(0f, this.size.height - h))
    if (box != null) drawRoundRect(box, Offset(x, y), Size(w, h), CornerRadius(5 * density))
    drawText(t, topLeft = Offset(x + pad, y + pad / 2))
}

private fun DrawScope.drawTags(plot: Plot, channels: Int, selected: Int, m: TextMeasurer) {
    val dark = Color(0xFF04101F)
    for (ch in 1..channels) if (plot.scope.channels[ch - 1].on) {
        val o = plot.offsetTag(ch)
        val color = Ink.channel(ch)
        val path = Path().apply {
            moveTo(0f, o.y - 9 * density); lineTo(18 * density, o.y - 9 * density); lineTo(27 * density, o.y)
            lineTo(18 * density, o.y + 9 * density); lineTo(0f, o.y + 9 * density); close()
        }
        drawPath(path, if (ch == selected) color else color.copy(alpha = 0.55f))
        label(m, "$ch", Offset(0f, o.y), dark)
    }
    val l = plot.levelTag()
    drawPath(Path().apply {
        moveTo(size.width, l.y - 9 * density); lineTo(size.width - 18 * density, l.y - 9 * density); lineTo(size.width - 27 * density, l.y)
        lineTo(size.width - 18 * density, l.y + 9 * density); lineTo(size.width, l.y + 9 * density); close()
    }, Ink.trigger)
    label(m, "T", Offset(size.width - 18 * density, l.y), dark)
    val p = plot.positionTag()
    drawPath(Path().apply { moveTo(p.x - 8 * density, p.y - 7 * density); lineTo(p.x + 8 * density, p.y - 7 * density); lineTo(p.x, p.y + 9 * density); close() }, Ink.trigger)
}

private fun DrawScope.drawCursors(plot: Plot, c: Cursors, grip: Grip?, fine: String?, m: TextMeasurer) {
    val a = plot.area
    val dash = PathEffect.dashPathEffect(floatArrayOf(7 * density, 4 * density))
    val dark = Color(0xFF04101F)
    for (which in Cursor.entries) {
        if (!(if (which.isTime) c.time else c.level)) continue
        val color = if (which.isTime) Ink.time else Ink.level
        val chosen = which == c.selected
        val width = (if (chosen) 2f else 1.2f) * density
        val h = plot.handle(which, c)
        val visible: Boolean
        if (which.isTime) {
            val x = plot.x(c[which])
            visible = x in a.left..a.right
            if (visible) drawLine(color, Offset(x, a.top), Offset(x, a.bottom), width, pathEffect = if (chosen) null else dash)
        } else {
            val y = plot.y(c.channel, c[which])
            visible = y in a.top..a.bottom
            if (visible) drawLine(color, Offset(a.left, y), Offset(a.right, y), width, pathEffect = if (chosen) null else dash)
        }
        drawCircle(color.copy(alpha = if (visible) 1f else 0.45f), 13 * density, h)
        if (chosen) drawCircle(Color.White, 13 * density, h, style = Stroke(2 * density))
        label(m, which.label, h, dark, centered = true, size = 13)
        // The value beside the line, on the side with more room.
        if (visible) {
            val text = if (which.isTime) si(c[which], "s") else si(c[which], "V")
            if (which.isTime) {
                // Outwards, so that two close cursors do not write over each other.
                val other = plot.x(if (which == Cursor.TimeA) c.tB else c.tA).coerceIn(a.left, a.right)
                val left = h.x < other || (h.x == other && which == Cursor.TimeA)
                val out = if (left) -50 * density else 50 * density
                val fits = h.x + out - 36 * density >= 0 && h.x + out + 36 * density <= size.width
                if (fits) label(m, text, Offset(h.x + out, h.y), color, centered = true)
                else if (abs(other - h.x) > 100 * density) label(m, text, Offset(h.x - out, h.y), color, centered = true)
            }
            else label(m, text, Offset(h.x - 52 * density, h.y - 13 * density), color, Ink.plot.copy(alpha = 0.8f), centered = true)
        }
    }
    if (c.time) {
        val b = plot.bridge(true, c)
        drawLine(Ink.time, Offset(plot.x(c.tA).coerceIn(a.left, a.right), b.y), Offset(plot.x(c.tB).coerceIn(a.left, a.right), b.y), density)
        label(m, "Δ ${si(abs(c.dt), "s")}  ${si(c.frequency, "Hz")}", b, dark, Ink.time, centered = true)
    }
    if (c.level) {
        val b = plot.bridge(false, c)
        drawLine(Ink.level, Offset(b.x, plot.y(c.channel, c.vA).coerceIn(a.top, a.bottom)), Offset(b.x, plot.y(c.channel, c.vB).coerceIn(a.top, a.bottom)), density)
        label(m, "Δ ${si(abs(c.dv), "V")}", b, dark, Ink.level, centered = true)
    }
    if (fine != null && grip != null) label(m, fine, Offset(a.center.x, a.bottom - 14 * density), Ink.text, Ink.panel, centered = true)
}

/** The trace four times larger around the cursor, on the side away from the finger. */
private fun DrawScope.drawLens(plot: Plot, c: Cursors, which: Cursor, paths: List<Pair<Path, Color>>) {
    val a = plot.area
    val radius = min(58 * density, a.height / 3)
    val zoom = 4f
    val trace = plot.x(c[which])
    val focus = if (which.isTime) {
        // Follow the trace of the cursors' channel where the cursor cuts it.
        val y = nearestY(plot, c, trace, paths) ?: a.center.y
        Offset(trace, y)
    } else Offset(a.center.x, plot.y(c.channel, c[which]))
    if (focus.x !in a.left..a.right || focus.y !in a.top..a.bottom) return
    val at = Offset(if (focus.x < size.width / 2) a.right - radius - 80 * density else a.left + radius + 34 * density,
        if (which.isTime || focus.y > a.center.y) a.top + radius + 30 * density else a.bottom - radius - 10 * density)
    val circle = Path().apply { addOval(Rect(at, radius)) }
    clipPath(circle) {
        drawRect(Ink.panel, at - Offset(radius, radius), Size(2 * radius, 2 * radius))
        withTransform({ translate(at.x - focus.x, at.y - focus.y); scale(zoom, zoom, focus) }) {
            for ((path, color) in paths) drawPath(path, color, style = Stroke(1.8f * density / zoom, join = StrokeJoin.Round))
        }
        val color = if (which.isTime) Ink.time else Ink.level
        if (which.isTime) drawLine(color, Offset(at.x, at.y - radius), Offset(at.x, at.y + radius), density)
        else drawLine(color, Offset(at.x - radius, at.y), Offset(at.x + radius, at.y), density)
    }
    drawCircle(Ink.axis, radius, at, style = Stroke(1.5f * density))
}

private fun nearestY(plot: Plot, c: Cursors, x: Float, paths: List<Pair<Path, Color>>): Float? {
    val path = paths.firstOrNull { it.second == Ink.channel(c.channel) }?.first ?: return null
    // Walk the drawn path: it is what the eye sees, whatever kind of points made it.
    val measure = android.graphics.PathMeasure(path.asAndroidPath(), false)
    val at = FloatArray(2)
    var low = 0f
    var high = measure.length
    repeat(18) {
        val middle = (low + high) / 2
        if (!measure.getPosTan(middle, at, null)) return null
        if (at[0] < x) low = middle else high = middle
    }
    return at[1]
}

private fun DrawScope.drawEvents(plot: Plot, d: Decoded, m: TextMeasurer) {
    val a = plot.area
    val h = 20 * density
    val top = a.bottom - h - 4 * density
    val color = Ink.channel(d.channel)
    var free = -1f
    for (e in d.events) {
        val x0 = plot.x(e.start)
        val x1 = plot.x(e.end)
        if (x1 < a.left) continue
        if (x0 > a.right) break
        if (x1 - x0 < 1.5f && x0 < free) continue // too dense to tell apart
        drawRect((if (e.error) Ink.bad else color).copy(alpha = 0.25f), Offset(x0, top), Size(max(x1 - x0, 1f), h))
        drawRect(if (e.error) Ink.bad else color, Offset(x0, top), Size(max(x1 - x0, 1f), h), style = Stroke(density))
        free = max(x1, x0 + 1.5f)
        if (x1 - x0 > 9 * density * max(1, e.label.length)) label(m, e.label, Offset((x0 + x1) / 2, top + h / 2), Ink.text, centered = true, size = 11)
    }
}

/** The whole record with the window on the screen; a touch moves it. */
@Composable
fun Overview(vm: MainViewModel, record: Frame?, frame: Frame?, scope: ScopeState, view: Window, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(frame)
    val nowView by rememberUpdatedState(view)
    Canvas(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var finger = down
            while (true) {
                val f = now
                if (f != null && f.recordSize > 1) {
                    val t = f.recordStart + finger.position.x / size.width * (f.recordEnd - f.recordStart)
                    vm.show(t.coerceIn(f.recordStart, f.recordEnd), nowView.span)
                }
                finger.consume()
                finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id }?.takeIf { it.pressed } ?: break
            }
        }
    }) {
        drawRect(Ink.plot)
        val f = record ?: return@Canvas
        val span = f.recordEnd - f.recordStart
        if (span <= 0) return@Canvas
        fun x(t: Double) = ((t - f.recordStart) / span * size.width).toFloat()
        for (t in f.traces) {
            val c = scope.channels[t.channel - 1]
            fun y(v: Float) = (size.height / 2 - (v + c.offset) / c.scale * size.height / DIVISIONS_Y).toFloat().coerceIn(0f, size.height)
            val path = Path()
            for (i in 0 until t.size) {
                val px = i.toFloat() / (t.size - 1) * size.width
                if (i == 0) path.moveTo(px, y(t.low[i])) else path.lineTo(px, y(t.low[i]))
                path.lineTo(px, y(t.high?.get(i) ?: t.low[i]))
            }
            drawPath(path, Ink.channel(t.channel).copy(alpha = 0.7f), style = Stroke(density))
        }
        val x0 = x(view.center - view.span / 2)
        val x1 = x(view.center + view.span / 2)
        drawRect(Color.White.copy(alpha = 0.12f), Offset(x0, 0f), Size(max(x1 - x0, 2 * density), size.height))
        drawRect(Ink.text, Offset(x0, 0f), Size(max(x1 - x0, 2 * density), size.height), style = Stroke(density))
    }
}
