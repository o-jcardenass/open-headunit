package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import androidx.annotation.RequiresApi

/** Loads on API 21 and up only. */
@RequiresApi(21)
internal object Esp32ScanLollipop {
    @SuppressLint("MissingPermission")
    fun start(adapter: BluetoothAdapter, onDevice: (BluetoothDevice, String?) -> Unit): (() -> Unit)? {
        val scanner = adapter.bluetoothLeScanner ?: return null
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord
                val name = record?.deviceName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: Esp32AdvertisedName.of(record?.bytes, result.device)
                onDevice(result.device, name)
            }
        }
        scanner.startScan(
            null,
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            callback,
        )
        return { scanner.stopScan(callback) }
    }
}
