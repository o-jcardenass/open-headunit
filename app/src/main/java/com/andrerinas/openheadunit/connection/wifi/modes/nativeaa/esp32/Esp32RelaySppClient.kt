package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.bluetooth.BluetoothAdapter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.andrerinas.openheadunit.utils.AppLog
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * Classic SPP link to the relay: logical frames back to back, no fragment header.
 * A connector thread connects and then reads; a writer thread drains one queue.
 */
class Esp32RelaySppClient(
    private val openSocket: (String) -> Esp32SppSocket,
) : Esp32RelayTransport {

    constructor(secure: Boolean) : this({ address -> Esp32SppSocket.open(address, secure) })

    override var onFrame: ((Esp32RelayProtocol.Frame) -> Unit)? = null
    override var onLinkLost: (() -> Unit)? = null
    override var onTransportError: ((String) -> Unit)? = null
    override val stage: String = "open"
    override val mtu: Int = 0

    private val main = Handler(Looper.getMainLooper())
    private val appSeq = AtomicInteger(1)

    /** Every callback from a thread compares its own connection with this one. */
    @Volatile
    private var current: Connection? = null

    override fun isReady(): Boolean = BluetoothAdapter.getDefaultAdapter()?.isEnabled == true

    override fun open(address: String, onResult: (Result<Unit>) -> Unit) =
        start(address, emptyList(), onResult)

    override fun prepare(
        address: String,
        info: Esp32RelayProtocol.DisplayInfo,
        restartProjection: Boolean,
        confirmProjection: Boolean,
        bondMode: Int?,
        onResult: (Result<Unit>) -> Unit,
    ) = start(address, Esp32RelayCommands.setup(info, restartProjection, confirmProjection, bondMode), onResult)

    /** A connect in progress is joined, not restarted: a restart would cancel a pairing. */
    private fun start(
        address: String,
        commands: List<Esp32RelayCommands.Command>,
        onResult: (Result<Unit>) -> Unit,
    ) {
        current?.takeIf { it.address == address }?.let {
            it.enqueue(commands, onResult)
            return
        }
        close()
        // A scan in progress slows or breaks a connect.
        Esp32BleScanner.stopActive()
        val socket = try {
            openSocket(address)
        } catch (e: Exception) {
            main.post { onResult(Result.failure(e)) }
            return
        }
        val connection = Connection(address, socket)
        current = connection
        connection.enqueue(commands, onResult)
        connection.start()
    }

    override fun send(type: Int, payload: ByteArray, onRecorded: ((Boolean) -> Unit)?) {
        val connection = current
        if (connection == null) {
            if (onRecorded != null) main.post { onRecorded(false) }
            return
        }
        connection.put(Out(frame(type, Esp32RelayProtocol.CH_CONTROL, payload), onRecorded = onRecorded))
    }

    override fun sendRfcomm(bytes: ByteArray): Boolean {
        val connection = current?.takeIf { it.connected } ?: return false
        connection.put(Out(frame(Esp32RelayProtocol.DATA_RFCOMM_TX, Esp32RelayProtocol.CH_RFCOMM, bytes)))
        return true
    }

    override fun close() {
        val connection = current ?: return
        current = null
        connection.retire(drain = true)
    }

    private fun frame(type: Int, channel: Int, payload: ByteArray): ByteArray =
        Esp32RelayProtocol.encode(type, channel, appSeq.getAndIncrement(), payload)

    private fun lost(connection: Connection, reason: String, writeFailed: Boolean = false) {
        if (current !== connection) return
        current = null
        val wasConnected = connection.connected
        AppLog.w("ESP32 relay: SPP ${if (wasConnected) "link lost" else "connect failed"}: $reason")
        connection.retire(drain = false, failure = IllegalStateException(reason))
        if (writeFailed) onTransportError?.invoke(reason)
        if (wasConnected) onLinkLost?.invoke()
    }

    /** A frame to write, or with no bytes the point where a prepare result is due. */
    private class Out(
        val bytes: ByteArray?,
        val onRecorded: ((Boolean) -> Unit)? = null,
        val onResult: ((Result<Unit>) -> Unit)? = null,
    )

    private inner class Connection(val address: String, private val socket: Esp32SppSocket) {
        private val queue = LinkedBlockingQueue<Out>()
        /** Whoever removes an item owns its callback, so each runs exactly once. */
        private val pending = LinkedHashSet<Out>()
        private val end = Out(null)
        private var retired = false
        private var startedAtMs = 0L

        @Volatile
        var connected = false
            private set

        private val openTimeout = object : Runnable {
            override fun run() {
                if (current !== this@Connection || connected) return
                val waited = SystemClock.elapsedRealtime() - startedAtMs
                val more = Esp32LinkPolicy.openExtensionMs(waited, socket.isBonding())
                if (more > 0) main.postDelayed(this, more) else lost(this@Connection, "open timeout")
            }
        }

        fun start() {
            startedAtMs = SystemClock.elapsedRealtime()
            main.postDelayed(openTimeout, Esp32LinkPolicy.OPEN_TIMEOUT_MS)
            Thread({ connectAndRead() }, "Esp32SppRead").start()
        }

        fun enqueue(commands: List<Esp32RelayCommands.Command>, onResult: (Result<Unit>) -> Unit) {
            commands.forEach { put(Out(frame(it.type, Esp32RelayProtocol.CH_CONTROL, it.payload))) }
            put(Out(null, onResult = onResult))
        }

        fun put(out: Out) {
            synchronized(pending) {
                if (!retired) {
                    pending.add(out)
                    queue.put(out)
                    return
                }
            }
            out.onRecorded?.let { main.post { it(false) } }
        }

        /** [drain] lets queued frames (an HFP_OFF before a close) reach the socket first. */
        fun retire(drain: Boolean, failure: Exception? = null) {
            val abandoned = synchronized(pending) {
                if (retired) return
                retired = true
                val left = pending.toList()
                pending.clear()
                left
            }
            main.removeCallbacks(openTimeout)
            if (drain && connected) {
                queue.put(end)
                main.postDelayed({ closeSocket() }, DRAIN_MS)
            } else {
                queue.clear()
                queue.put(end)
                closeSocket()
            }
            abandoned.forEach { out ->
                out.onRecorded?.invoke(false)
                if (failure != null) out.onResult?.invoke(Result.failure(failure))
            }
        }

        private fun closeSocket() {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }

        private fun connectAndRead() {
            try {
                socket.connect()
                synchronized(pending) {
                    if (retired) return closeSocket()
                    connected = true
                }
                main.post { main.removeCallbacks(openTimeout) }
                val input = socket.input
                Thread({ write() }, "Esp32SppWrite").start()
                val assembler = Esp32StreamAssembler()
                val buffer = ByteArray(1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) throw java.io.IOException("end of stream")
                    val frames = assembler.push(buffer, read)
                    if (frames.isEmpty()) continue
                    main.post {
                        frames.forEach { if (current === this) onFrame?.invoke(it) }
                    }
                }
            } catch (e: Exception) {
                main.post { lost(this, e.message ?: e.javaClass.simpleName) }
            }
        }

        private fun write() {
            try {
                val output = socket.output
                while (true) {
                    val next = queue.take()
                    if (next === end) break
                    val bytes = next.bytes
                    if (bytes != null) {
                        output.write(bytes)
                        output.flush()
                    }
                    if (synchronized(pending) { pending.remove(next) }) {
                        next.onRecorded?.let { main.post { it(true) } }
                        next.onResult?.let { main.post { it(Result.success(Unit)) } }
                    }
                }
                closeSocket()
            } catch (e: Exception) {
                main.post { lost(this, "write: ${e.message}", writeFailed = true) }
            }
        }
    }

    private companion object {
        const val DRAIN_MS = 500L
    }
}
