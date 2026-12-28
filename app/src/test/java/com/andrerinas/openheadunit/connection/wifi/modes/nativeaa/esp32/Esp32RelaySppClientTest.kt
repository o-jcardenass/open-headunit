package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class Esp32RelaySppClientTest {

    private class FakeSocket(connects: Boolean = true) : Esp32SppSocket {
        private val gate = CountDownLatch(if (connects) 0 else 1)
        val fromBoard = LinkedBlockingQueue<ByteArray>()
        val written = ByteArrayOutputStream()
        @Volatile var closed = false
        @Volatile var bonding = false

        fun connectNow() = gate.countDown()

        override fun connect() {
            gate.await()
            if (closed) throw IOException("closed")
        }

        override val input: InputStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val next = fromBoard.take()
                if (next.isEmpty()) return -1
                next.copyInto(b, off)
                return next.size
            }
        }

        override val output: OutputStream = object : OutputStream() {
            override fun write(b: Int) = synchronized(written) { written.write(b) }
            override fun write(b: ByteArray) = synchronized(written) { written.write(b, 0, b.size) }
        }

        override fun close() {
            closed = true
            gate.countDown()
            fromBoard.put(ByteArray(0))
        }

        override fun isBonding(): Boolean = bonding

        fun types(): List<Int> =
            synchronized(written) { Esp32StreamAssembler().push(written.toByteArray()) }.map { it.type }
    }

    private val sockets = mutableListOf<FakeSocket>()
    private var connects = true
    private val client = Esp32RelaySppClient { FakeSocket(connects).also { sockets.add(it) } }
    private var lost = 0
    private val results = mutableListOf<Boolean>()

    init {
        client.onLinkLost = { lost++ }
    }

    private fun until(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < end) { "condition not met" }
            Thread.sleep(2)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun prepare() = client.prepare("AA:BB:CC:DD:EE:FF", Esp32RelayProtocol.emptyDisplayInfo(), false) {
        results.add(it.isSuccess)
    }

    @Test
    fun prepareWritesHelloAndStatusThenSucceeds() {
        prepare()
        until { results.size == 1 }
        assertEquals(listOf(true), results)
        assertEquals(listOf(Esp32RelayProtocol.CMD_HELLO, Esp32RelayProtocol.CMD_GET_STATUS), sockets[0].types())
    }

    @Test
    fun framesFromTheBoardReachOnFrame() {
        val types = mutableListOf<Int>()
        client.onFrame = { types.add(it.type) }
        prepare()
        until { results.size == 1 }
        sockets[0].fromBoard.put(Esp32RelayProtocol.encode(Esp32RelayProtocol.EVT_HELLO_ACK, 0, 1))
        until { types.size == 1 }
        assertEquals(listOf(Esp32RelayProtocol.EVT_HELLO_ACK), types)
    }

    @Test
    fun aSecondPrepareJoinsTheConnectInProgress() {
        connects = false
        prepare()
        prepare()
        assertEquals(1, sockets.size)
        sockets[0].connectNow()
        until { results.size == 2 }
        assertEquals(listOf(true, true), results)
    }

    @Test
    fun closeFailsAPendingCallbackExactlyOnceAndDropsTheResult() {
        connects = false
        prepare()
        client.ping { results.add(it) }
        client.close()
        client.close()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(90))
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false), results)
        assertEquals(0, lost)
        assertTrue(sockets[0].closed)
    }

    @Test
    fun anEndOfAnOldConnectionDoesNotTouchTheNewOne() {
        prepare()
        until { results.size == 1 }
        client.close()
        prepare()
        until { results.size == 2 }
        sockets[0].fromBoard.put(ByteArray(0))
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, lost)
        assertTrue(client.sendRfcomm(byteArrayOf(1)))
    }

    @Test
    fun aLostLinkIsReportedOnceAndStopsRfcomm() {
        prepare()
        until { results.size == 1 }
        sockets[0].fromBoard.put(ByteArray(0))
        until { lost == 1 }
        assertFalse(client.sendRfcomm(byteArrayOf(1)))
    }

    @Test
    fun aConnectThatHangsIsClosedAfterTheOpenTimeout() {
        connects = false
        prepare()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Esp32LinkPolicy.OPEN_TIMEOUT_MS + 1))
        assertEquals(listOf(false), results)
        assertTrue(sockets[0].closed)
    }

    @Test
    fun aBondInProgressGetsSixtySeconds() {
        connects = false
        prepare()
        sockets[0].bonding = true
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Esp32LinkPolicy.OPEN_TIMEOUT_MS + 1))
        assertFalse(sockets[0].closed)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Esp32LinkPolicy.OPEN_BONDING_TIMEOUT_MS))
        assertTrue(sockets[0].closed)
    }

    @Test
    fun aHandsFreeOffSentJustBeforeCloseStillReachesTheBoard() {
        prepare()
        until { results.size == 1 }
        client.setHfp(false)
        client.close()
        until { sockets[0].closed }
        assertEquals(Esp32RelayProtocol.CMD_HFP_OFF, sockets[0].types().last())
    }
}
