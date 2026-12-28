package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.utils.AppLog

/** Wires a probe start to the unit: the store, the radio and the one running probe. */
object Esp32LinkProbeRig {
    private val lock = Any()
    private var running: Esp32LinkProbe? = null

    fun handle(context: Context, extra: (String) -> String?) {
        val args = try {
            Esp32LinkProbeArgs.parse(extra)
        } catch (e: IllegalArgumentException) {
            AppLog.i("RELAYPROBE: refused reason=${e.message}")
            return
        }
        when (args.mode) {
            Esp32LinkProbeArgs.Mode.STOP -> synchronized(lock) { running }?.stop()
            Esp32LinkProbeArgs.Mode.SAVE -> save(context, args)
            else -> start(context, args)
        }
    }

    private fun save(context: Context, args: Esp32LinkProbeArgs) {
        val store = Esp32RelayStore(context)
        store.deviceAddress = args.address
        store.deviceName = null
        store.link = args.link
        store.enabled = true
        AppLog.i("RELAYPROBE: saved link=${args.link.id} address=${args.address}")
    }

    private fun start(context: Context, args: Esp32LinkProbeArgs) {
        val scanner = Esp32BleScanner()
        val probe = Esp32LinkProbe(
            args = args,
            createLink = { Esp32RelayTransports.create(context, args.link) },
            scan = { onFound ->
                scanner.scan(
                    onDevice = { device, name ->
                        if (matches(args, device.address, name)) onFound(device.address)
                    },
                    onFinished = {},
                    windowMs = SCAN_WINDOW_MS,
                )
                scanner::stopScan
            },
            bondState = ::bondState,
            sdk = Build.VERSION.SDK_INT,
            log = { AppLog.i(it) },
        )
        synchronized(lock) {
            if (running != null) {
                AppLog.i("RELAYPROBE: refused reason=a probe is running, send mode=stop first")
                return
            }
            running = probe
        }
        Thread({
            try {
                probe.run()
            } finally {
                synchronized(lock) { running = null }
            }
        }, "Esp32LinkProbe").start()
    }

    /** `le` with an address wants that one. A Classic link also takes the name: its LE address may differ. */
    fun matches(args: Esp32LinkProbeArgs, address: String, name: String?): Boolean {
        val same = args.address.equals(address, ignoreCase = true)
        val named = Esp32RelayProtocol.isEsp32RelayBleName(name)
        return when {
            args.address == null -> named
            args.link == Esp32LinkPolicy.Link.LE -> same
            else -> same || named
        }
    }

    @SuppressLint("MissingPermission")
    private fun bondState(address: String?): String = try {
        when (address?.let { BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(it)?.bondState }) {
            BluetoothDevice.BOND_BONDING -> "bonding"
            BluetoothDevice.BOND_BONDED -> "bonded"
            else -> "none"
        }
    } catch (_: SecurityException) {
        "none"
    }

    private const val SCAN_WINDOW_MS = 15_000L
}
