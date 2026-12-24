package app.zoyi.scope

import app.zoyi.scope.core.*
import app.zoyi.scope.link.TcpTransport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Collections.synchronizedList
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

class SettingsTest {
    private val head = "s,raw_mv,shown_mv,percent,bars,PE3,PC11,external,full,low,lowest_mv,whole,settle_s,learned,pe3_doubted\r\n"
    private fun line(s: Int, mv: Int, percent: Int, external: Int = 0, full: Int = 0, doubted: Int = 0) =
        "$s,$mv,$mv,$percent,3,$external,1,$external,$full,0,$mv,1,0,0,$doubted\r\n"

    @Test fun batteryFromTheLog() {
        assertNull(Battery.parse("")); assertNull(Battery.parse(head))
        val fresh = Battery.parse(head + line(60, 3900, 60))!!
        assertEquals(PowerSource.Battery, fresh.source); assertFalse(fresh.measured); assertEquals(106, fresh.minutes)
        // An earlier run and a charge do not count: 10 points in 30 minutes leave 150 minutes at 50 %.
        val log = head + line(5000, 3700, 90) + line(10, 4000, 58, external = 1) + line(60, 3900, 60) + line(960, 3880, 55) + line(1860, 3850, 50)
        val b = Battery.parse(log + "1920,38")!!
        assertEquals(50, b.percent); assertEquals(3.85, b.volts, 1e-9); assertTrue(b.measured); assertEquals(150, b.minutes)
        assertEquals("2 h 30 min", Battery.duration(150))
        val charging = Battery.parse(log + line(1920, 4000, 51, external = 1))!!
        assertEquals(PowerSource.Charging, charging.source); assertNull(charging.minutes)
        assertEquals(PowerSource.Full, Battery.parse(head + line(9, 4200, 100, 1, 1))!!.source)
        assertEquals(PowerSource.Battery, Battery.parse(head + line(9, 3700, 40, 1, 1, 1))!!.source) // the line stuck high
    }

    @Test fun labels() {
        val portuguese = Texts("values-pt")
        val english = Texts("values")
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("pt-BR"))
        fun s(path: String, value: String) = portuguese.of(DeviceSetting(path, value, emptyList()).label(value))
        assertEquals("Never", english.of(DeviceSetting("power_off_minutes", "0", emptyList()).label("0")))
        assertEquals("65 %", s("display.brightness", "65")); assertEquals("Nunca", s("power_off_minutes", "0"))
        assertEquals("1,5 s", s("hold_ms", "1500")); assertEquals("2 s", s("hold_ms", "2000"))
        java.util.Locale.setDefault(before)
        assertEquals("Automático", s("usb.controller", "\"auto\"")); assertEquals("8 mil", s("scope.record_points", "8192"))
        assertEquals("Só quando muda o borne", s("multimeter.lead_notice", "1"))
        assertNull(SettingInfo.page("NAN"))
        assertEquals(3 to listOf("0", "1", "2"), SettingInfo.page("3,3,0,1,2")); assertEquals(0 to emptyList<String>(), SettingInfo.page("0,0"))
    }

    /** A meter with a few settings and a log, answering as the real one does. */
    private class FakeMeter : Transport {
        override val slow = false
        val values = java.util.Collections.synchronizedMap(linkedMapOf("display.brightness" to "65", "display.show_fps" to "true",
            "display.show_sample_rate" to "false", "display.battery" to "\"icon\"", "scope.run_mode" to "0", "future.thing" to "1"))
        @Volatile var log: String? = null
        private var error = 0
        private var data: (ByteArray) -> Unit = {}
        override suspend fun open(onData: (ByteArray) -> Unit, onClosed: (Say) -> Unit) { data = onData }
        override fun close() {}
        override suspend fun write(data: ByteArray) = String(data).trim().split('\n').forEach { l -> answer(l)?.let { this.data((it + "\n").toByteArray()) } }
        private fun answer(l: String): String? {
            val path = l.substringAfter('"', "").substringBefore('"')
            return when {
                l == "*IDN?" -> "OpenOSC,DS1052,1,0.23.32-702s"
                l == "SYST:MODE?" -> "DMM"
                l == "SYST:PAR?" -> "1"
                l == "SYST:ERR?" -> "$error,\"x\"".also { error = 0 }
                l.startsWith("SYST:SET:KEYS? \"\"") -> { // two at a time, as a long list comes
                    val part = values.keys.drop(l.substringAfterLast(',').toInt()).take(2)
                    "${values.size},${part.size}" + part.joinToString("") { ",\"$it\"" }
                }
                l.startsWith("SYST:SET:KEYS?") -> "3,3,\"icon\",\"volts\",\"percent\""
                l.startsWith("SYST:SET?") -> values[path] ?: "NAN"
                l.startsWith("SYST:SET ") -> {
                    val v = l.substringAfter("\",")
                    if (path == "display.brightness" && v.toInt() > 100) error = -222 else values[path] = v
                    if (path == "display.show_sample_rate" && v == "true") values["display.show_fps"] = "false"
                    null
                }
                l.startsWith("MMEM:CAT?") -> log?.let { "2,2,\"A.CSV\",5,\"BATTERY.CSV\",${it.length}" } ?: "0,0"
                l.startsWith("MMEM:DATA?") -> log!!.let { "#9%09d".format(it.length) + it }
                l.endsWith("?") -> "NAN"
                else -> null
            }
        }
    }

    private suspend fun <T> StateFlow<T>.until(what: String, ok: (T) -> Boolean): T =
        withTimeoutOrNull(8000) { first(ok) } ?: throw AssertionError("$what never came; last: $value")

    @Test fun settingsAndBatteryOfTheMeter() = runBlocking(Dispatchers.Default) {
        val fake = FakeMeter()
        val skew = AtomicLong()
        val m = Meter { System.currentTimeMillis() + skew.get() }
        val refused = synchronizedList(ArrayList<String>())
        val watch = launch { m.notices.collect { refused += it.toString() } }
        fake.log = head + line(60, 3900, 60)
        val job = launch { m.run(fake) }
        try {
            m.mode.until("mode") { it == "DMM" }
            m.loadSettings()
            val all = m.device.until("settings") { it != null }!!
            assertEquals(listOf("display.brightness", "display.show_fps", "display.show_sample_rate", "display.battery"), all.map { it.path })
            assertEquals(3, all.last().choices.size)
            m.setSetting("display.brightness", "70")
            m.setSetting("display.show_sample_rate", "true")
            m.device.until("the other rate off") { l -> l!!.first { it.path == "display.show_fps" }.value == "false" }
            assertEquals("70", fake.values["display.brightness"])
            m.setSetting("display.brightness", "500")
            m.device.until("the refused value gone") { l -> l!![0].value == "70" }
            delay(100)
            assertEquals(1, refused.size)
            // An old file says nothing of now; once it grows, it does; once it stops, no more.
            m.batteryLog.until("waiting") { it == BatteryLog.Waiting }
            assertNull(m.battery.value)
            fake.log += line(120, 3890, 59); skew.addAndGet(21_000)
            assertEquals(59, m.battery.until("battery") { it != null }!!.percent)
            skew.addAndGet(210_000)
            m.batteryLog.until("the old value gone") { it == BatteryLog.Waiting }
            assertNull(m.battery.value)
            fake.log = null; skew.addAndGet(21_000)
            m.batteryLog.until("no log") { it == BatteryLog.Missing }
            Unit
        } finally { job.cancelAndJoin(); watch.cancel() }
    }

    /** A real meter behind a socket: ZOYI_REAL=host:port. It writes back the values it read, so nothing changes. */
    @Test fun aRealMeter() {
        val target = System.getenv("ZOYI_REAL").orEmpty()
        assumeTrue("ZOYI_REAL not set", ':' in target)
        runBlocking(Dispatchers.Default) {
            val m = Meter()
            val refused = synchronizedList(ArrayList<String>())
            val watch = launch { m.notices.collect { refused += it.toString() } }
            val job = launch { m.run(TcpTransport(SocketFactory.getDefault(), target.substringBefore(':'), target.substringAfter(':').toInt())) }
            try {
                m.mode.until("mode") { it.isNotEmpty() }
                val started = System.currentTimeMillis()
                m.loadSettings()
                val all = withTimeout(20_000) { m.device.first { it != null } }!!
                println("${m.identity.value}: ${all.size} settings in ${System.currentTimeMillis() - started} ms; battery ${m.batteryLog.value}")
                assertTrue(all.size > 25)
                for (s in all) if (!s.isSwitch && s.info!!.range == null) assertTrue("$s", s.value in s.choices)
                for (s in all) if (!s.path.startsWith("usb.")) m.setSetting(s.path, s.value)
                delay(8000)
                m.loadSettings()
                delay(3000)
                assertEquals(all, m.device.value)
                assertEquals(emptyList<String>(), refused.toList())
                m.leave()
            } finally { job.cancelAndJoin(); watch.cancel() }
        }
    }
}
