package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.annotation.SuppressLint
import androidx.annotation.RequiresApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.andrerinas.openheadunit.utils.AppLog
import java.util.ArrayDeque
import java.util.UUID

/**
 * BLE client for the Esp32Relay. The session stays open after the display snapshot is sent
 * so later RFCOMM bytes can cross the same link.
 */
// API 18 and up: BluetoothGatt types are in its fields. Newer calls are each behind a version check.
@RequiresApi(Build.VERSION_CODES.JELLY_BEAN_MR2)
class Esp32RelayClient(context: Context) : Esp32RelayTransport {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? =
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var gatt: BluetoothGatt? = null
    private var attPayload = 20
    private var appSeq = 1
    private var transportSeq = 1
    private var writeBusy = false
    private var writeWithoutResponse = false
    private var activeResult: ((Result<Unit>) -> Unit)? = null
    private val pending = ArrayDeque<PendingWrite>()
    private val controlAssembly = Assembly()
    private val dataAssembly = Assembly()

    override var onFrame: ((Esp32RelayProtocol.Frame) -> Unit)? = null
    override var onLinkLost: (() -> Unit)? = null
    /** Here: a GATT write for RFCOMM bytes was rejected or reported failed after retries. */
    override var onTransportError: ((String) -> Unit)? = null

    @Volatile
    override var stage = "open"
        private set

    override val mtu: Int get() = attPayload + 3

    private var linkGeneration = 0
    private var linkUp = false
    /** Both subscribe writes are done. A write before that gets no callback on Android 4.4. */
    private var subscribed = false
    private var inFlight: PendingWrite? = null
    private var writeRetries = 0

    override fun isReady(): Boolean = adapter?.isEnabled == true

    override fun send(type: Int, payload: ByteArray, onRecorded: ((Boolean) -> Unit)?) {
        val link = gatt
        if (link == null) {
            if (onRecorded != null) main.post { onRecorded(false) }
            return
        }
        queueFrame(type, Esp32RelayProtocol.CH_CONTROL, payload, onRecorded = onRecorded)
        writeNext(link)
    }

    override fun open(address: String, onResult: (Result<Unit>) -> Unit) =
        connect(address, emptyList(), onResult)

    override fun prepare(
        address: String,
        info: Esp32RelayProtocol.DisplayInfo,
        restartProjection: Boolean,
        confirmProjection: Boolean,
        bondMode: Int?,
        onResult: (Result<Unit>) -> Unit,
    ) = connect(address, Esp32RelayCommands.setup(info, restartProjection, confirmProjection, bondMode), onResult)

    @SuppressLint("MissingPermission")
    private fun connect(
        address: String,
        setup: List<Esp32RelayCommands.Command>,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val device = try {
            adapter?.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            null
        }
        if (device == null) {
            onResult(Result.failure(IllegalStateException("invalid address")))
            return
        }
        if (linkUp && gatt != null) {
            main.post { reuse(setup, onResult) }
            return
        }
        close()
        pending.clear()
        stage = "open"
        attPayload = 20
        // A scan in progress slows or breaks a connect.
        Esp32BleScanner.stopActive()
        try {
            adapter?.cancelDiscovery()
        } catch (_: SecurityException) {
        }
        val generation = linkGeneration
        var delivered = false
        val report: (Result<Unit>) -> Unit = { result ->
            if (!delivered) {
                delivered = true
                main.post { onResult(result) }
            }
        }
        val callback = object : BluetoothGattCallback() {
            private fun live(callbackGatt: BluetoothGatt): Boolean =
                generation == linkGeneration && callbackGatt === this@Esp32RelayClient.gatt

            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    if (!live(gatt)) return
                    stage = "service"
                    if (device.bondState == BluetoothDevice.BOND_NONE) {
                        bond(device)
                    }
                    if (Build.VERSION.SDK_INT >= 21) {
                        gatt.requestMtu(247)
                    } else {
                        gatt.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    // Check generation before touching shared state so a stale disconnect cannot
                    // clear a newer connection's linkUp.
                    if (!live(gatt)) return
                    linkUp = false
                    linkGeneration++
                    val failure = Result.failure<Unit>(IllegalStateException("disconnected"))
                    report(failure)
                    // A prepare that joined this link during the setup waits here.
                    val waiting = activeResult
                    activeResult = null
                    if (waiting != null) main.post { waiting(failure) }
                    main.post { onLinkLost?.invoke() }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (!live(gatt)) return
                attPayload = (if (mtu >= 23) mtu else 23) - 3
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (!live(gatt)) return
                val service = gatt.getService(Esp32RelayProtocol.SERVICE_UUID)
                val command = service?.getCharacteristic(Esp32RelayProtocol.COMMAND_UUID)
                val event = service?.getCharacteristic(Esp32RelayProtocol.EVENT_UUID)
                val dataRx = service?.getCharacteristic(Esp32RelayProtocol.DATA_RX_UUID)
                val dataTx = service?.getCharacteristic(Esp32RelayProtocol.DATA_TX_UUID)
                if (command == null || event == null || dataRx == null || dataTx == null) {
                    fail(report, IllegalStateException("ESP32 relay service missing"))
                    return
                }
                linkUp = true
                stage = "subscribe"
                queueSetup(setup)
                subscribe(gatt, event)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (!live(gatt)) return
                inbound(characteristic, value)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (!live(gatt)) return
                inbound(characteristic, characteristic.value ?: return)
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                if (!live(gatt)) return
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    addResult(report)
                    val waiting = activeResult ?: report
                    activeResult = null
                    linkUp = false
                    fail(waiting, IllegalStateException("notify subscribe $status"))
                    return
                }
                val service = gatt.getService(Esp32RelayProtocol.SERVICE_UUID)
                val dataTx = service?.getCharacteristic(Esp32RelayProtocol.DATA_TX_UUID)
                if (descriptor.characteristic.uuid == Esp32RelayProtocol.EVENT_UUID && dataTx != null) {
                    subscribe(gatt, dataTx)
                    return
                }
                addResult(report)
                subscribed = true
                writeNext(gatt)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                main.post {
                    if (!live(gatt)) return@post
                    // WRITE_NR has no reliable completion; pacing already advanced after accept.
                    if (writeWithoutResponse) return@post
                    writeBusy = false
                    val flight = inFlight
                    inFlight = null
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (flight?.onRecorded != null) {
                            flight.onRecorded.invoke(false)
                            writeNext(gatt)
                            return@post
                        }
                        onTransportError?.invoke("write status $status")
                        fail(report, IllegalStateException("write status $status"))
                        return@post
                    }
                    flight?.onRecorded?.invoke(true)
                    writeNext(gatt)
                }
            }
        }
        gatt = try {
            connectGatt(device, callback)
        } catch (e: SecurityException) {
            report(Result.failure(e))
            return
        }
        if (gatt == null) report(Result.failure(IllegalStateException("connectGatt failed")))
    }

    /** API 23 forces LE. API 21-22 have the same call hidden; below that the stack chooses. */
    @SuppressLint("MissingPermission")
    private fun connectGatt(device: BluetoothDevice, callback: BluetoothGattCallback): BluetoothGatt? {
        if (Build.VERSION.SDK_INT >= 23) {
            return device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE)
        }
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                return BluetoothDevice::class.java.getMethod(
                    "connectGatt",
                    Context::class.java,
                    Boolean::class.javaPrimitiveType,
                    BluetoothGattCallback::class.java,
                    Int::class.javaPrimitiveType,
                ).invoke(device, app, false, callback, TRANSPORT_LE) as? BluetoothGatt
            } catch (e: Exception) {
                // Never ReflectiveOperationException here: API 18 lacks it and the class would not verify.
                AppLog.w("ESP32 relay: no LE transport overload (${e.javaClass.simpleName})")
            }
        }
        return device.connectGatt(app, false, callback)
    }

    /** Public from API 19. A failure is left to the first encrypted write, which bonds too. */
    @SuppressLint("MissingPermission")
    private fun bond(device: BluetoothDevice) {
        try {
            if (Build.VERSION.SDK_INT >= 19) {
                device.createBond()
            } else {
                BluetoothDevice::class.java.getMethod("createBond").invoke(device)
            }
        } catch (e: Exception) {
            AppLog.w("ESP32 relay: createBond failed (${e.javaClass.simpleName})")
        }
    }

    override fun sendRfcomm(bytes: ByteArray): Boolean {
        val link = gatt ?: return false
        if (!linkUp) return false
        queueFrame(Esp32RelayProtocol.DATA_RFCOMM_TX, Esp32RelayProtocol.CH_RFCOMM, bytes)
        writeNext(link)
        return true
    }

    @SuppressLint("MissingPermission")
    override fun close() {
        linkGeneration++
        linkUp = false
        subscribed = false
        val abandoned = mutableListOf<(Boolean) -> Unit>()
        inFlight?.onRecorded?.let { abandoned.add(it) }
        inFlight = null
        pending.mapNotNullTo(abandoned) { it.onRecorded }
        pending.clear()
        writeBusy = false
        writeWithoutResponse = false
        writeRetries = 0
        activeResult = null
        controlAssembly.reset()
        dataAssembly.reset()
        gatt?.close()
        gatt = null
        abandoned.forEach { it(false) }
    }

    private fun inbound(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        val assembly = if (characteristic.uuid == Esp32RelayProtocol.DATA_TX_UUID) dataAssembly else controlAssembly
        val frame = assembly.push(value) ?: return
        val decoded = try {
            Esp32RelayProtocol.decode(frame)
        } catch (_: Exception) {
            return
        }
        main.post { onFrame?.invoke(decoded) }
    }

    private fun reuse(setup: List<Esp32RelayCommands.Command>, onResult: (Result<Unit>) -> Unit) {
        val link = gatt
        if (!linkUp || link == null) {
            onResult(Result.failure(IllegalStateException("disconnected")))
            return
        }
        queueSetup(setup)
        addResult(onResult)
        writeNext(link)
    }

    /** Every open or prepare that waits for the queue to drain gets the result. */
    private fun addResult(next: (Result<Unit>) -> Unit) {
        val previous = activeResult
        activeResult = if (previous == null) {
            next
        } else {
            { result ->
                previous(result)
                next(result)
            }
        }
    }

    private fun queueSetup(setup: List<Esp32RelayCommands.Command>) {
        setup.forEach { queueFrame(it.type, Esp32RelayProtocol.CH_CONTROL, it.payload) }
    }

    private fun queueFrame(
        type: Int,
        channel: Int,
        payload: ByteArray,
        onRecorded: ((Boolean) -> Unit)? = null,
    ) {
        val frame = Esp32RelayProtocol.encode(type, channel, appSeq++, payload)
        val uuid = if (channel == Esp32RelayProtocol.CH_RFCOMM) {
            Esp32RelayProtocol.DATA_RX_UUID
        } else {
            Esp32RelayProtocol.COMMAND_UUID
        }
        val writeType = if (channel == Esp32RelayProtocol.CH_RFCOMM) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val parts = Esp32RelayProtocol.fragment(frame, attPayload, transportSeq++)
        parts.forEachIndexed { index, bytes ->
            pending.add(
                PendingWrite(
                    uuid,
                    writeType,
                    bytes,
                    onRecorded = if (index == parts.lastIndex) onRecorded else null,
                ),
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(CCCD)
        if (descriptor == null) {
            return
        }
        // ESP32 relay indicates RFCOMM bytes; indication ACKs keep the BLINK-style relay ordered.
        val enable = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, enable)
        } else {
            descriptor.value = enable
            gatt.writeDescriptor(descriptor)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeNext(gatt: BluetoothGatt) {
        if (writeBusy || !subscribed) return
        if (gatt !== this.gatt) return
        val next = pending.poll()
        if (next == null) {
            val done = activeResult
            activeResult = null
            if (done != null) main.post { done(Result.success(Unit)) }
            return
        }
        val service = gatt.getService(Esp32RelayProtocol.SERVICE_UUID)
        val characteristic = service?.getCharacteristic(next.uuid)
        if (characteristic == null) {
            writeBusy = false
            inFlight = null
            if (next.onRecorded != null) {
                next.onRecorded.invoke(false)
                writeNext(gatt)
                return
            }
            // RFCOMM chunk already left the queue — fail the stream rather than drop silently.
            onTransportError?.invoke("RFCOMM characteristic missing")
            return
        }
        writeBusy = true
        inFlight = next
        writeWithoutResponse = next.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeCharacteristic(characteristic, next.bytes, next.writeType) ==
                BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.writeType = next.writeType
            characteristic.value = next.bytes
            gatt.writeCharacteristic(characteristic)
        }
        if (!ok) {
            writeBusy = false
            inFlight = null
            writeRetries++
            if (writeRetries <= MAX_WRITE_RETRIES) {
                // Keep the same chunk until the stack accepts it (congestion / transient busy).
                pending.addFirst(next)
                main.postDelayed({ writeNext(gatt) }, WRITE_RETRY_MS)
                return
            }
            writeRetries = 0
            if (next.onRecorded != null) {
                next.onRecorded.invoke(false)
                writeNext(gatt)
                return
            }
            onTransportError?.invoke("write rejected")
            val done = activeResult
            activeResult = null
            if (done != null) fail(done, IllegalStateException("write rejected"))
            return
        }
        writeRetries = 0
        if (writeWithoutResponse) {
            // Stack accepted the buffer; WRITE_NR has no reliable completion callback.
            writeBusy = false
            inFlight = null
            main.postDelayed({ writeNext(gatt) }, WRITE_PACE_MS)
        }
    }

    private fun fail(onResult: (Result<Unit>) -> Unit, error: Exception) {
        main.post {
            close()
            onResult(Result.failure(error))
        }
    }

    companion object {
        /** BluetoothDevice.TRANSPORT_LE, for the hidden API 21-22 call. */
        private const val TRANSPORT_LE = 2
        private const val WRITE_PACE_MS = 15L
        private const val WRITE_RETRY_MS = 20L
        private const val MAX_WRITE_RETRIES = 8
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private data class PendingWrite(
        val uuid: UUID,
        val writeType: Int,
        val bytes: ByteArray,
        val onRecorded: ((Boolean) -> Unit)? = null,
    )

    private class Assembly {
        private var seq = -1
        private var count = 0
        private var expect = 0
        private var body = ByteArray(0)

        fun reset() {
            seq = -1
            count = 0
            expect = 0
            body = ByteArray(0)
        }

        fun push(piece: ByteArray): ByteArray? {
            if (piece.size < 4) return null
            val transport = (piece[0].toInt() and 0xFF) or (piece[1].toInt() and 0xFF shl 8)
            val index = piece[2].toInt() and 0xFF
            val total = piece[3].toInt() and 0xFF
            if (total == 0 || index >= total) return null
            if (seq != transport || index == 0) {
                seq = transport
                count = total
                expect = 0
                body = ByteArray(0)
            }
            if (index != expect || total != count) {
                reset()
                return null
            }
            body += piece.copyOfRange(4, piece.size)
            expect++
            if (expect != count) return null
            val frame = body
            reset()
            return frame
        }
    }
}
