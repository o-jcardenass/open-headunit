package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/** Decisions about the links to the relay board. */
object Esp32LinkPolicy {
    const val OPEN_TIMEOUT_MS = 20_000L
    /** A first SPP connect waits for the pairing prompt. */
    const val OPEN_BONDING_TIMEOUT_MS = 60_000L

    /** How much longer a connect that has run for [waitedMs] may run. 0 closes it. */
    fun openExtensionMs(waitedMs: Long, bonding: Boolean): Long =
        if (bonding) (OPEN_BONDING_TIMEOUT_MS - waitedMs).coerceAtLeast(0L) else 0L
}
