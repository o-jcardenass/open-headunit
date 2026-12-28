package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import androidx.annotation.RequiresApi

/** API 18-20. No UUID filter: the platform drops 128-bit ones. */
@RequiresApi(18)
internal object Esp32ScanLegacy {
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun start(adapter: BluetoothAdapter, onDevice: (BluetoothDevice, String?) -> Unit): (() -> Unit)? {
        val callback = object : BluetoothAdapter.LeScanCallback {
            override fun onLeScan(device: BluetoothDevice, rssi: Int, scanRecord: ByteArray?) {
                onDevice(device, Esp32AdvertisedName.of(scanRecord, device))
            }
        }
        if (!adapter.startLeScan(callback)) return null
        return { adapter.stopLeScan(callback) }
    }
}
