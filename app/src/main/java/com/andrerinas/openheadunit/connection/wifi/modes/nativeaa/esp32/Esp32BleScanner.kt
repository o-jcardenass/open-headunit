package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/** The one LE scan in progress, so a connect can stop it. */
object Esp32BleScanner {
    @Volatile
    var stop: (() -> Unit)? = null

    fun stopActive() {
        stop?.invoke()
    }
}
