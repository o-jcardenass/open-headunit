package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.app.Application
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.UUID

/** The BLE client's write queue while the two subscribe writes are still open. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class Esp32RelayClientTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val client by lazy { Esp32RelayClient(context) }
    private val address = "AA:BB:CC:DD:EE:FF"
    private val results = mutableListOf<String>()

    /** The stack's side of one GATT link. Descriptor writes stay open until [ackSubscribe]. */
    private inner class Stack {
        val gatt: BluetoothGatt
        val callback: BluetoothGattCallback
        val descriptors = mutableListOf<BluetoothGattDescriptor>()
        var writes = 0

        init {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            gatt = shadowOf(adapter.getRemoteDevice(address)).bluetoothGatts.last()
            shadowOf(gatt).addDiscoverableService(relayService())
            callback = shadowOf(gatt).gattCallback
            shadowOf(gatt).setGattCallback(object : BluetoothGattCallback() {
                // The shadow hands over its own inner object, not the BluetoothGatt the client holds.
                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) =
                    callback.onServicesDiscovered(this@Stack.gatt, status)

                override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                    descriptors.add(descriptor)
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    writes++
                    callback.onCharacteristicWrite(this@Stack.gatt, characteristic, status)
                }
            })
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            callback.onMtuChanged(gatt, 247, BluetoothGatt.GATT_SUCCESS)
            idle()
        }

        fun ackSubscribe(count: Int = 2, status: Int = BluetoothGatt.GATT_SUCCESS) {
            repeat(count) {
                callback.onDescriptorWrite(gatt, descriptors.removeAt(0), status)
                idle()
            }
        }

        fun disconnect() {
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED)
            idle()
        }
    }

    private fun relayService(): BluetoothGattService {
        val service = BluetoothGattService(Esp32RelayProtocol.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        fun add(uuid: UUID, property: Int) {
            val characteristic = BluetoothGattCharacteristic(uuid, property, BluetoothGattCharacteristic.PERMISSION_WRITE)
            characteristic.addDescriptor(
                BluetoothGattDescriptor(
                    UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"),
                    BluetoothGattDescriptor.PERMISSION_WRITE,
                ),
            )
            service.addCharacteristic(characteristic)
        }
        add(Esp32RelayProtocol.COMMAND_UUID, BluetoothGattCharacteristic.PROPERTY_WRITE)
        add(Esp32RelayProtocol.EVENT_UUID, BluetoothGattCharacteristic.PROPERTY_INDICATE)
        add(Esp32RelayProtocol.DATA_RX_UUID, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)
        add(Esp32RelayProtocol.DATA_TX_UUID, BluetoothGattCharacteristic.PROPERTY_INDICATE)
        return service
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    private fun prepare(name: String) {
        client.prepare(address, Esp32RelayProtocol.emptyDisplayInfo()) {
            results.add("$name ${if (it.isSuccess) "ok" else "failed"}")
        }
        idle()
    }

    @Test
    fun noWriteGoesOutBeforeTheSubscribeEndsAndNoneIsDropped() {
        prepare("open")
        val stack = Stack()
        client.send(Esp32RelayProtocol.CMD_GET_STATUS)
        assertTrue(client.sendRfcomm(byteArrayOf(1, 2, 3)))
        idle()
        stack.ackSubscribe(1)
        assertEquals(0, stack.writes)
        stack.ackSubscribe(1)
        // HELLO, HFP_ON, AA_ENABLE, GET_STATUS from the setup, then the two sends.
        assertEquals(6, stack.writes)
        assertEquals(listOf("open ok"), results)
    }

    @Test
    fun aSecondPrepareDuringTheSubscribeReusesTheLinkAndBothAreReported() {
        prepare("first")
        val stack = Stack()
        prepare("second")
        assertEquals(emptyList<String>(), results)
        stack.ackSubscribe()
        assertEquals(listOf("first ok", "second ok").sorted(), results.sorted())
        assertEquals(8, stack.writes)
    }

    @Test
    fun aFailedSubscribeReportsBothPrepares() {
        prepare("first")
        val stack = Stack()
        prepare("second")
        stack.ackSubscribe(1, status = BluetoothGatt.GATT_FAILURE)
        assertEquals(listOf("first failed", "second failed").sorted(), results.sorted())
    }

    @Test
    fun aDisconnectDuringTheSubscribeReportsBothPrepares() {
        prepare("first")
        val stack = Stack()
        prepare("second")
        stack.disconnect()
        assertEquals(listOf("first failed", "second failed").sorted(), results.sorted())
    }

    @Test
    fun theNextLinkAfterACloseWaitsForItsOwnSubscribe() {
        prepare("first")
        Stack().ackSubscribe()
        client.close()
        prepare("second")
        val stack = Stack()
        client.send(Esp32RelayProtocol.CMD_GET_STATUS)
        idle()
        assertEquals(0, stack.writes)
    }
}
