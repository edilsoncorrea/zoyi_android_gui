package app.zoyi.scope

import app.zoyi.scope.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CoreTest {
    /** Answers each line written with what [reply] gives, cut in pieces of [piece] bytes. */
    private class Fake(val piece: Int = 7, val reply: (String) -> ByteArray?) : Transport {
        override val slow = false
        lateinit var data: (ByteArray) -> Unit
        val sent = ArrayList<String>()
        override suspend fun open(onData: (ByteArray) -> Unit, onClosed: (Say) -> Unit) { data = onData }
        override suspend fun write(data: ByteArray) {
            String(data).trim().split('\n').forEach { line ->
                sent += line
                reply(line)?.toList()?.chunked(piece)?.forEach { this.data(it.toByteArray()) }
            }
        }
        override fun close() {}
    }

    @Test fun blocksAndLinesInPieces() = runBlocking {
        val payload = ByteArray(300) { if (it % 5 == 0) 10 else it.toByte() } // line ends inside the block
        val fake = Fake { q ->
            when (q) {
                "WAV:FRAM?" -> "#9000000300".toByteArray() + payload + 10
                "WAV:VIEW?" -> "NAN\n".toByteArray()
                "*IDN?" -> "a,b,c\r\n".toByteArray()
                else -> null
            }
        }
        val link = ScpiLink(fake)
        link.open()
        assertEquals("a,b,c", link.query("*IDN?"))
        assertArrayEquals(payload, link.block("WAV:FRAM?", listOf("WAV:POIN 0")))
        assertNull(link.block("WAV:VIEW?"))
        assertEquals("a,b,c", link.query("*IDN?"))
    }

    @Test fun aLostAnswerNeverPairsWithTheNextQuestion() = runBlocking {
        var marker = ""
        val fake = Fake { q ->
            when {
                q == "LOST?" -> null
                q.startsWith("*ESE ") -> { marker = q.drop(5); "late\n".toByteArray() }
                q == "*ESE?" -> "$marker\n".toByteArray()
                else -> "good\n".toByteArray()
            }
        }
        val link = ScpiLink(fake)
        link.open()
        assertTrue(runCatching { link.query("LOST?", timeoutMs = 100) }.exceptionOrNull() is ScpiTimeout)
        assertEquals("good", link.query("NEXT?"))
    }

    @Test fun aModuleWithoutItsMeterSaysSo() = runBlocking {
        val error = runCatching { Meter().run(Fake { null }) }.exceptionOrNull()
        assertTrue("$error", error is NoAnswer && error.say.id == R.string.no_meter)
    }

    @Test fun frames() {
        val head = "7,1\nCHAN1,0,1,3,1,1e-6,-1e-6,0,0.1,20,128\n".toByteArray()
        val f = Frame.parse(head + byteArrayOf(148.toByte(), 158.toByte(), 148.toByte(), 148.toByte(), 138.toByte(), 148.toByte()))!!
        val t = f.trace(1)!!
        assertEquals(7, f.sequence)
        assertArrayEquals(floatArrayOf(0f, 0f, -1f), t.low, 1e-6f)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f), t.high, 1e-6f)
        assertEquals(1e-6, t.end, 1e-12)
        assertNull(Frame.parse(head + byteArrayOf(1, 2)))
        assertNull(Frame.parse("x\n".toByteArray()))
    }

    private fun trace(n: Int, dt: Double, wave: (Double) -> Double) =
        Trace(1, FloatArray(n) { wave((it - n / 2) * dt).toFloat() }, null, dt, -(n / 2) * dt, 0.05, 0.0)

    @Test fun readings() {
        val sine = Measures.of(trace(1000, 1e-5) { 1 + 2 * sin(2 * PI * 1000 * it) })!!
        assertEquals(1000.0, sine[Reading.Frequency]!!, 1.0)
        assertEquals(4.0, sine[Reading.Vpp]!!, 0.01)
        assertEquals(1.0, sine[Reading.Mean]!!, 0.01)
        assertEquals(1.732, sine[Reading.Rms]!!, 0.01)
        assertEquals(50.0, sine[Reading.Duty]!!, 0.5)
        val square = Measures.of(trace(1000, 1e-5) { if (((it * 1000) % 1 + 1) % 1 < 0.3) 3.0 else 0.0 })!!
        assertEquals(30.0, square[Reading.Duty]!!, 1.0)
        assertEquals(3.0, square[Reading.Amplitude]!!, 0.01)
        assertNull(Measures.of(trace(1000, 1e-5) { 1.0 })!![Reading.Frequency])
    }

    @Test fun curvePassesThroughSamplesAndFindsTheTrigger() {
        val w = 2 * PI * 0.11
        val v = FloatArray(200) { sin(w * it).toFloat() }
        assertEquals(v[50].toDouble(), Curve.at(v, 50.0), 1e-6)
        assertEquals(sin(w * 77.4), Curve.at(v, 77.4), 0.01)
        val late = trace(200, 1.0) { sin(w * (it - 0.3)) }
        assertEquals(0.3, Curve.triggerError(late, 0.0, true), 0.01)
        assertEquals(0.0, Curve.triggerError(late, 5.0, true), 0.0)
    }

    @Test fun numbers() {
        java.util.Locale.setDefault(java.util.Locale.US)
        assertEquals("1.250 kHz", si(1250.0, "Hz")); assertEquals("-3.300 V", si(-3.3, "V")); assertEquals("1.000 kV", si(999.99, "V"))
        assertEquals("200 µs", si(2e-4, "s", trim = true)); assertEquals("--", si(Double.NaN, "V")); assertEquals("0 V", si(0.0, "V"))
        assertEquals(1500.0, parseSi("1,5k")!!, 1e-9); assertEquals(0.02, parseSi("20 mV")!!, 1e-12); assertEquals(1e6, parseSi("1MHz")!!, 1e-3)
        assertNull(parseSi("abc")); assertNull(parseSi(""))
        assertEquals(5e-4, Steps.move(Steps.timebases, 1e-3, -1), 1e-12)
        assertEquals(20.0, Steps.timebases.last(), 1e-9); assertEquals(1e-8, Steps.timebases.first(), 1e-15)
    }

    @Test fun capabilities() {
        val c = Caps.parse("MODEL=ZT702S,FW=0.1.0,CHAN=1,REC=524288,GEN=AWG,DATA=WAVE;ENV;VIEW;MEAS,CAL=")
        assertTrue(c.known && c.view && c.envelope && c.measure); assertEquals(1, c.channels); assertEquals("AWG", c.generator)
        assertFalse(Caps.parse("NAN").known)
    }
}
