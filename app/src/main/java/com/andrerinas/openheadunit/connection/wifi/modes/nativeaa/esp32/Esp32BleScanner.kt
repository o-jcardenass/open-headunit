package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * LE scan on API 18 and up; below that it finishes at once.
 * No API 18+ type here: each platform scanner is its own class, so this one loads on API 16.
 */
class Esp32BleScanner {
    private val main = Handler(Looper.getMainLooper())
    private var stopRadio: (() -> Unit)? = null
    private var finish: Runnable? = null

    /** [onDevice] and [onFinished] run on the main thread. */
    fun scan(onDevice: (BluetoothDevice, String?) -> Unit, onFinished: () -> Unit, windowMs: Long = WINDOW_MS) {
        // An earlier scan's timer would end this one early.
        finish?.let { main.removeCallbacks(it) }
        stopScan()
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val found: (BluetoothDevice, String?) -> Unit = { device, name -> main.post { onDevice(device, name) } }
        val stop = try {
            when {
                adapter == null -> null
                Build.VERSION.SDK_INT >= 21 -> Esp32ScanLollipop.start(adapter, found)
                Build.VERSION.SDK_INT >= 18 -> Esp32ScanLegacy.start(adapter, found)
                else -> null
            }
        } catch (_: SecurityException) {
            null
        }
        if (stop == null) {
            onFinished()
            return
        }
        stopRadio = stop
        active = this
        val done = Runnable {
            stopScan()
            onFinished()
        }
        finish = done
        main.postDelayed(done, windowMs)
    }

    /** Stops the radio. [scan]'s onFinished still runs when its window ends. */
    fun stopScan() {
        val stop = stopRadio ?: return
        stopRadio = null
        try {
            stop()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val WINDOW_MS = 8_000L

        @Volatile
        private var active: Esp32BleScanner? = null

        /** For a connect: whoever scans, the radio stops. */
        fun stopActive() {
            active?.stopScan()
        }
    }
}
