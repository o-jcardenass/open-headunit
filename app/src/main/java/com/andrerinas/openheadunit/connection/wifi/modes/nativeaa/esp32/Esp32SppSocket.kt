package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** The part of a [BluetoothSocket] that [Esp32RelaySppClient] uses, so its threads run in a JVM test. */
interface Esp32SppSocket {
    /** Blocks and ignores interrupts: only [close] from another thread ends it. */
    fun connect()
    val input: InputStream
    val output: OutputStream
    fun close()
    fun isBonding(): Boolean

    companion object {
        val SECURE_UUID: UUID = UUID.fromString("8e6d1010-3f45-4f1e-a000-6e2b8d012345")
        val OPEN_UUID: UUID = UUID.fromString("8e6d1011-3f45-4f1e-a000-6e2b8d012345")

        /** [secure] pairs and encrypts; otherwise the board's second server takes an unpaired link. */
        @SuppressLint("MissingPermission")
        fun open(address: String, secure: Boolean): Esp32SppSocket {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: throw IllegalStateException("no Bluetooth adapter")
            val device = adapter.getRemoteDevice(address)
            try {
                adapter.cancelDiscovery()
            } catch (_: SecurityException) {
            }
            val socket = if (secure) {
                device.createRfcommSocketToServiceRecord(SECURE_UUID)
            } else {
                device.createInsecureRfcommSocketToServiceRecord(OPEN_UUID)
            }
            return Platform(device, socket)
        }
    }

    private class Platform(
        private val device: BluetoothDevice,
        private val socket: BluetoothSocket,
    ) : Esp32SppSocket {
        @SuppressLint("MissingPermission")
        override fun connect() = socket.connect()
        override val input: InputStream get() = socket.inputStream
        override val output: OutputStream get() = socket.outputStream
        override fun close() = socket.close()

        @SuppressLint("MissingPermission")
        override fun isBonding(): Boolean = try {
            device.bondState == BluetoothDevice.BOND_BONDING
        } catch (_: SecurityException) {
            false
        }
    }
}
