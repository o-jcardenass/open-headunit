package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class Esp32LinkProbeTest {

    private fun args(vararg extras: Pair<String, String>) = Esp32LinkProbeArgs.parse(mapOf(*extras)::get)

    private val mac = "aa:bb:cc:dd:ee:ff"

    @Test
    fun theDefaultsAreTenCyclesAndTenMinutes() {
        val a = args("mode" to "connect", "link" to "spp", "address" to mac)
        assertEquals("AA:BB:CC:DD:EE:FF", a.address)
        assertEquals(10, a.cycles)
        assertEquals(600, a.seconds)
    }

    @Test
    fun onlyAnLeScanMayLeaveTheAddressOut() {
        assertEquals(null, args("mode" to "connect", "link" to "le", "scan" to "1").address)
        assertThrows(IllegalArgumentException::class.java) { args("mode" to "connect", "link" to "spp", "scan" to "1") }
        assertThrows(IllegalArgumentException::class.java) { args("mode" to "save", "link" to "le", "scan" to "1") }
        assertEquals(Esp32LinkProbeArgs.Mode.STOP, args("mode" to "stop").mode)
    }

    @Test
    fun repliesMatchOldestFirstAndALostOneIsDropped() {
        val stats = Esp32ProbeStats()
        stats.onSent(0)
        stats.onSent(6_000)
        stats.onReply(6_040)
        assertEquals(2, stats.sent)
        assertEquals(1, stats.answered)
        assertEquals(40L, stats.rttMaxMs)
        assertEquals(40L, stats.rttP50Ms)
    }

    private class FakeLink(private val opens: Boolean) : Esp32RelayTransport {
        override var onFrame: ((Esp32RelayProtocol.Frame) -> Unit)? = null
        override var onLinkLost: (() -> Unit)? = null
        override var onTransportError: ((String) -> Unit)? = null
        override val stage = "open"
        override val mtu = 23
        var closed = false

        override fun isReady() = true
        override fun open(address: String, onResult: (Result<Unit>) -> Unit) =
            onResult(if (opens) Result.success(Unit) else Result.failure(IllegalStateException("refused")))

        override fun prepare(
            address: String,
            info: Esp32RelayProtocol.DisplayInfo,
            restartProjection: Boolean,
            confirmProjection: Boolean,
            bondMode: Int?,
            onResult: (Result<Unit>) -> Unit,
        ) = error("the probe sends no setup")

        override fun send(type: Int, payload: ByteArray, onRecorded: ((Boolean) -> Unit)?) {
            val reply = if (type == Esp32RelayProtocol.CMD_HELLO) Esp32RelayProtocol.EVT_HELLO_ACK
            else Esp32RelayProtocol.EVT_STATUS
            onFrame?.invoke(Esp32RelayProtocol.Frame(reply, 0, 0, 0, ByteArray(0)))
        }

        override fun sendRfcomm(bytes: ByteArray) = true
        override fun close() {
            closed = true
        }
    }

    private val lines: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val links: MutableList<FakeLink> = Collections.synchronizedList(mutableListOf())

    private fun run(args: Esp32LinkProbeArgs, opens: (Int) -> Boolean) {
        val probe = Esp32LinkProbe(
            args,
            createLink = { FakeLink(opens(links.size)).also { links.add(it) } },
            scan = { {} },
            bondState = { "none" },
            sdk = 17,
            log = { lines.add(it) },
        )
        val thread = Thread { probe.run() }
        thread.start()
        val end = System.currentTimeMillis() + 30_000
        while (thread.isAlive && System.currentTimeMillis() < end) {
            // The probe's deadlines use elapsedRealtime, which only the looper advances here.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(2)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("probe did not end", !thread.isAlive)
    }

    @Test
    fun connectLogsOneLinePerCycleAndClosesEveryLink() {
        run(args("mode" to "connect", "link" to "spp_open", "address" to mac, "cycles" to "2")) { it == 0 }
        assertTrue(lines[0], lines[0].startsWith("RELAYPROBE: start mode=connect link=spp_open address=AA:BB:CC:DD:EE:FF scan=0 cycles=2"))
        assertTrue(lines[1], lines[1].matches(Regex("RELAYPROBE: cycle n=1 ok=1 scan_ms=0 open_ms=\\d+ hello_ms=\\d+ status_ms=\\d+ mtu=23 bond=none")))
        assertTrue(lines[2], lines[2].matches(Regex("RELAYPROBE: cycle n=2 ok=0 step=open after_ms=\\d+ reason=refused")))
        assertTrue(lines[3], lines[3].startsWith("RELAYPROBE: end mode=connect link=spp_open ok=1 failed=1 sent=1 answered=1 "))
        assertTrue(lines[3].endsWith("result=failed"))
        assertEquals(listOf(true, true), links.map { it.closed })
    }

    @Test
    fun theProbeActivityStaysBehindTheDumpPermission() {
        val m = listOf("src/debug/AndroidManifest.xml", "app/src/debug/AndroidManifest.xml")
            .map(::File).first { it.exists() }.readText()
        val at = m.indexOf("Esp32LinkProbeActivity")
        assertTrue(at >= 0)
        val tag = m.substring(m.lastIndexOf("<activity", at), m.indexOf("/>", at))
        assertTrue(tag.contains("android:permission=\"android.permission.DUMP\""))
    }
}
