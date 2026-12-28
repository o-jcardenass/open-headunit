package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice

/** The name of an advertiser, from its raw record first and the stack's cache second. */
object Esp32AdvertisedName {
    @SuppressLint("MissingPermission")
    fun of(record: ByteArray?, device: BluetoothDevice): String? = parse(record) ?: try {
        device.name?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: SecurityException) {
        null
    }

    /** Complete Local Name (0x09), then Shortened Local Name (0x08), from the raw advertisement. */
    fun parse(bytes: ByteArray?): String? {
        if (bytes == null) return null
        var index = 0
        var shortened: String? = null
        while (index < bytes.size) {
            val length = bytes[index].toInt() and 0xFF
            if (length == 0 || index + length >= bytes.size) break
            val type = bytes[index + 1].toInt() and 0xFF
            if ((type == 0x09 || type == 0x08) && length > 1) {
                val name = String(bytes, index + 2, length - 1, Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
                if (type == 0x09 && name.isNotEmpty()) return name
                if (name.isNotEmpty()) shortened = name
            }
            index += length + 1
        }
        return shortened
    }
}
