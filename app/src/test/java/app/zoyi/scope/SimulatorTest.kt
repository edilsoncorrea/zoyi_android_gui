package app.zoyi.scope

import app.zoyi.scope.core.*
import app.zoyi.scope.link.TcpTransport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import javax.net.SocketFactory

/** The whole session against a simulator: ZOYI_SIM=host:port gradlew testDebugUnitTest */
class SimulatorTest {
    private val target = System.getenv("ZOYI_SIM").orEmpty()

    private fun session(test: suspend CoroutineScope.(Meter) -> Unit) {
        assumeTrue("ZOYI_SIM not set", ':' in target)
        runBlocking(Dispatchers.Default) {
            val meter = Meter()
            val refused = java.util.Collections.synchronizedList(ArrayList<String>())
            val watch = launch { meter.notices.collect { refused += it.toString() } }
            val job = launch { meter.run(TcpTransport(SocketFactory.getDefault(), target.substringBefore(':'), target.substringAfter(':').toInt())) }
            try {
                withTimeout(5000) { meter.mode.first { it.isNotEmpty() } }
                meter.selectMode("SCOP")
                withTimeout(5000) { meter.mode.first { it == "SCOP" } }
                meter.command("*RST")
                delay(300)
                test(meter)
                assertEquals("refused by the meter", emptyList<String>(), refused.toList())
                meter.leave()
                withTimeout(3000) { job.join() }
            } finally { job.cancelAndJoin(); watch.cancel() }
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.StateFlow<T>.until(what: String, ok: (T) -> Boolean): T =
        withTimeoutOrNull(8000) { first(ok) } ?: throw AssertionError("$what never came; last: $value")

    private suspend fun Meter.reading(r: Reading, ch: Int = 1, ok: (Double) -> Boolean) =
        measures.until("$r") { m -> m[ch]?.get(r)?.let(ok) == true }[ch]!![r]!!

    @Test fun scopeAndExternalGenerator() = session { m ->
        assertTrue(m.simulator.value)
        m.setExternal(true)
        m.external.until("external generator") { it }
        assertEquals("AWG", m.caps.value.generator)
        m.setScale(1, 1.0); m.setTimebase(5e-4); m.setLevel(0.0); m.setOffset(1, 0.0)
        delay(400) // the settings show at once here, before the meter has them
        m.reading(Reading.Vpp) { it in 3.8..4.2 }
        m.reading(Reading.Frequency) { it in 990.0..1010.0 }
        val f = m.frame.until("frame") { it != null && it.timebase == 5e-4 }!!
        val t = f.trace(1)!!
        println("points ${t.size} dt ${t.dt} record ${f.recordSize} from ${f.recordStart} to ${f.recordEnd}; screen ${f.center} +- 2.5 ms")
        assertTrue("covers the screen", t.t0 <= -2.4e-3 && t.end >= 2.4e-3)
        // The trigger: a rising edge through 0 V at t = 0.
        val middle = t.at(0.0)
        assertTrue("rising at the trigger", t.low[middle - 5] < t.low[middle + 5] && kotlin.math.abs(t.low[middle]) < 0.3)
        assertNotNull(m.overview.until("overview") { it != null })
        assertTrue(m.scope.value.sampleRate > 0)
    }

    @Test fun fastTimebaseIsRawAndSteady() = session { m ->
        m.setExternal(true); m.external.until("external") { it }
        m.command("SOUR:FREQ 1000000")
        m.setTimebase(2e-7); m.setLevel(0.0)
        val f = m.frame.until("raw frame") { it?.timebase == 2e-7 && it.trace(1)?.high == null }!!
        assertTrue(f.trace(1)!!.size < 1000)
        m.reading(Reading.Frequency) { it in 0.98e6..1.02e6 }
    }

    @Test fun stopZoomAndRecord() = session { m ->
        m.setExternal(true); m.external.until("external") { it }
        m.setTimebase(1e-3)
        m.frame.until("running") { it?.timebase == 1e-3 }
        m.runStop(false)
        val held = m.frame.until("held") { it?.running == false }!!
        m.setWindow(1e-3, 1e-4)
        val zoom = m.frame.until("zoom") { it?.center == 1e-3 }!!
        assertEquals(held.sequence, zoom.sequence)
        val t = zoom.trace(1)!!
        assertTrue("zoom covers its window", t.t0 <= 0.951e-3 && t.end >= 1.049e-3 && t.end - t.t0 < 1e-3)
        var last = 0f
        val raw = withTimeout(10000) { m.fetchRaw(20000) { last = it }.await() }!!
        assertEquals(20000, raw.trace(1)!!.size); assertEquals(1f, last); assertNull(raw.trace(1)!!.high)
        assertEquals(held.sequence, raw.sequence)
        m.runStop(true)
        m.frame.until("running again") { it?.running == true }
    }

    @Test fun rollAndNormalWithoutTrigger() = session { m ->
        m.setExternal(true); m.external.until("external") { it }
        m.setTimebase(0.2)
        val roll = m.frame.until("roll") { it?.rolling == true }!!
        assertEquals(roll.center + 1.0, roll.trace(1)!!.end, 1e-6)
        m.setTimebase(1e-3); m.setSweep("NORM")
        m.frame.until("triggered") { it?.rolling == false && it.timebase == 1e-3 }
        m.setScale(1, 5.0); m.setLevel(15.0)
        m.scope.until("waiting") { it.status == "WAIT" }
        m.setLevel(0.0) // the command must pass although no frame comes
        val from = m.frame.value
        m.frame.until("frames again") { it !== from }
        m.setSweep("AUTO"); m.setScale(1, 1.0)
        delay(300)
    }

    @Test fun ownGeneratorAndAutoSetup() = session { m ->
        m.setExternal(false); m.external.until("own generator") { !it }
        m.selectMode("GEN"); m.gen.until("generator page") { it.shape == "SQU" }
        assumeTrue("the 702S has a square on a pin, the 703S a real generator", m.caps.value.generator == "PIN")
        m.genCommand("OUT", "OUTP 1"); m.genSet(GenField.Frequency, 2500.0); m.genSet(GenField.Duty, 25.0)
        m.gen.until("settings") { it.output && it.values[GenField.Frequency] == 2500.0 && it.values[GenField.Duty] == 25.0 }
        m.selectMode("SCOP"); m.mode.until("scope") { it == "SCOP" }
        m.autoSetup()
        m.reading(Reading.Frequency) { it in 2450.0..2550.0 }
        m.reading(Reading.Duty) { it in 23.0..27.0 }
    }

    @Test fun awgPageAndMultimeter() = session { m ->
        m.setExternal(true); m.external.until("external") { it }
        m.selectMode("GEN"); m.gen.until("awg") { it.values[GenField.Amplitude] == 2.0 }
        m.genShape("RAMP"); m.genSet(GenField.Symmetry, 30.0); m.genSet(GenField.Amplitude, 1.0); m.genSet(GenField.Offset, 0.5)
        m.gen.until("ramp") { it.shape == "RAMP" && it.values[GenField.Symmetry] == 30.0 && it.values[GenField.Offset] == 0.5 && it.output }
        m.selectMode("DMM"); m.dmm.until("reading") { it.function != null && it.value.isFinite() }
        for (f in DmmFunction.entries) {
            m.dmmSet("fn", f.command)
            m.dmm.until("$f") { it.function == f }
        }
        m.dmmSet("fn", DmmFunction.VoltsDc.command)
        val v = m.dmm.until("ranges") { it.function == DmmFunction.VoltsDc && it.ranges.size > 1 }
        m.dmmSet("range", "RANG 2"); m.dmm.until("manual") { !it.automatic && it.range == 2 }
        m.dmmSet("auto", "AUTO 1"); m.dmm.until("automatic") { it.automatic }
        m.dmmSet("hold", "SYST:DMM:HOLD 1"); m.dmm.until("hold") { it.hold }
        m.dmmSet("hold", "SYST:DMM:HOLD 0"); m.dmm.until("free") { !it.hold }
        println("ranges ${v.ranges} value ${v.text(v.value)}")
        m.selectMode("SCOP"); m.mode.until("scope") { it == "SCOP" }
    }

    @Test fun recoversFromFaults() = session { m ->
        m.frame.until("frames") { it != null }
        m.command("SIM:FAUL:TRUN 1") // half a block, then silence
        delay(500)
        val before = m.frame.value
        withTimeoutOrNull(15000) { m.frame.first { it !== before && it != null } } ?: fail("no frame after a cut block")
        m.command("SIM:FAUL:SIL 2")
        delay(500)
        val again = m.frame.value
        withTimeoutOrNull(20000) { m.frame.first { it !== again && it != null } } ?: fail("no frame after silence")
    }

    @Test fun aCutConnectionReleasesWhoWaits() {
        assumeTrue("ZOYI_SIM not set", ':' in target)
        runBlocking(Dispatchers.Default) {
            val meter = Meter()
            val job = launch { runCatching { meter.run(TcpTransport(SocketFactory.getDefault(), target.substringBefore(':'), target.substringAfter(':').toInt())) } }
            meter.frame.until("frame") { it != null }
            meter.command("SIM:FAUL:DROP 3")
            withTimeout(8000) { meter.fetchRaw(0) {}.await() }
            withTimeout(8000) { job.join() }
            assertNull(withTimeout(1000) { meter.fetchRaw(0) {}.await() })
        }
    }

    @Test fun twoChannels() = session { m ->
        assumeTrue("one channel", m.caps.value.channels == 2)
        m.setOn(1, true); m.setOn(2, true)
        m.setTimebase(5e-4)
        val f = m.frame.until("both") { it?.traces?.size == 2 && it.timebase == 5e-4 }!!
        assertEquals(f.trace(1)!!.size, f.trace(2)!!.size)
        m.setSource(2); m.scope.until("source") { it.trigger.source == 2 }
        m.setOn(2, false); m.frame.until("one") { it?.traces?.size == 1 }
        m.setOn(2, true); m.setSource(1)
        m.frame.until("both again") { it?.traces?.size == 2 } // a stopped record keeps the channels it was made with
        val raw = withTimeout(10000) { m.fetchRaw(5000) {}.await() }!!
        assertEquals(2, raw.traces.size); assertEquals(5000, raw.trace(2)!!.size)
        m.runStop(true); delay(200)
    }

    @Test fun framesPerSecond() = session { m ->
        m.frame.until("first") { it != null }
        var n = 0
        val count = launch { m.frame.collect { n++ } }
        delay(3000); count.cancel()
        println("frames per second: ${n / 3}")
        assertTrue(n > 6)
    }
}
