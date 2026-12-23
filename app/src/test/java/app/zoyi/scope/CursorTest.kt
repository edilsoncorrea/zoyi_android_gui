package app.zoyi.scope

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import app.zoyi.scope.core.*
import app.zoyi.scope.ui.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CursorTest {
    private val scope = ScopeState(channels = listOf(ChannelState(on = true, scale = 1.0, offset = 0.5), ChannelState()), timebase = 1e-3)
    private fun plot(center: Double = 0.0) = Plot(Size(1000f, 800f), Density(2f), Window(center, 1e-2), scope)

    @Test fun scalesAreInverse() {
        val p = plot(2e-3)
        assertEquals(3e-3, p.time(p.x(3e-3)), 1e-8)
        assertEquals(1.7, p.volts(1, p.y(1, 1.7)), 1e-4)
        assertEquals(p.area.center.y, p.y(1, -0.5), 1e-3f)
    }

    @Test fun aFingerFindsTheRightThing() {
        val p = plot()
        val c = Cursors().placedTime(0.0, 1e-2).placedLevel(scope.channels[0])
        for (which in Cursor.entries) assertEquals(Grip.One(which), p.gripAt(p.handle(which, c), c, 1))
        assertEquals(Grip.One(Cursor.TimeA), p.gripAt(Offset(p.x(c.tA) + 20, p.area.center.y + 30), c, 1)) // on the line
        assertEquals(Grip.Both(true), p.gripAt(p.bridge(true, c), c, 1))
        assertEquals(Grip.Both(false), p.gripAt(p.bridge(false, c), c, 1))
        assertEquals(Grip.ChannelZero(1), p.gripAt(p.offsetTag(1), c, 1))
        assertEquals(Grip.TriggerLevel, p.gripAt(p.levelTag(), c, 1))
        assertEquals(Grip.TriggerPosition, p.gripAt(p.positionTag(), Cursors(), 1))
        assertEquals(Grip.Ground, p.gripAt(Offset(p.x(0.0) + 90, p.area.center.y + 75), c, 1))
        assertEquals(Grip.Ground, p.gripAt(Offset(p.x(c.tA), p.area.center.y + 75), Cursors(), 1)) // no cursors, nothing to grab
    }

    @Test fun cursorsOnTopOfEachOtherCanBeTakenApart() {
        val p = plot()
        val c = Cursors(time = true, tA = 1e-3, tB = 1e-3)
        assertEquals(Grip.One(Cursor.TimeB), p.gripAt(p.handle(Cursor.TimeB, c), c.copy(selected = Cursor.TimeB), 1))
        assertEquals(Grip.One(Cursor.TimeA), p.gripAt(p.handle(Cursor.TimeA, c), c.copy(selected = Cursor.TimeA), 1))
    }

    @Test fun aCursorOffTheScreenKeepsAHandle() {
        val p = plot()
        val c = Cursors(time = true, tA = -1.0, tB = 1.0)
        assertTrue(p.handle(Cursor.TimeA, c).x in p.area.left..p.area.right && p.handle(Cursor.TimeB, c).x in p.area.left..p.area.right)
        assertEquals(Grip.One(Cursor.TimeB), p.gripAt(p.handle(Cursor.TimeB, c), c, 1))
    }

    @Test fun readingsAndTogether() {
        val c = Cursors(tA = 1e-3, tB = 3e-3, vA = 2.0, vB = -1.0)
        assertEquals(2e-3, c.dt, 1e-12); assertEquals(500.0, c.frequency, 1e-6); assertEquals(-3.0, c.dv, 1e-12)
        val m = c.movedTogether(true, 1e-3).movedTogether(false, 0.5)
        assertEquals(c.dt, m.dt, 1e-12); assertEquals(c.dv, m.dv, 1e-12); assertEquals(2e-3, m.tA, 1e-12)
        assertTrue(Cursors().frequency.isNaN())
    }

    @Test fun snapsToTheSignal() {
        val t = Trace(1, FloatArray(1000) { sin(2 * PI * (it - 500) / 100).toFloat() }, null, 1e-5, -5e-3, 0.01, 0.0)
        val x = Cursors.crossings(t, 0.4e-3, 0.6e-3)
        assertEquals(1, x.size); assertEquals(0.5e-3, x[0], 1e-6)
        assertEquals(x[0], Cursors.snapped(0.52e-3, 5e-5, x), 0.0)
        assertEquals(0.6e-3, Cursors.snapped(0.6e-3, 5e-5, x), 0.0)
    }
}
