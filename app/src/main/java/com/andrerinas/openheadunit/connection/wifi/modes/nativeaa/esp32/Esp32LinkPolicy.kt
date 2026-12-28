package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/** Decisions about the links to the relay board. */
object Esp32LinkPolicy {
    enum class Link(val id: String, val minSdk: Int) {
        LE("le", 18),
        SPP("spp", 16),
        SPP_OPEN("spp_open", 16),
    }

    /** Where the relay is offered when nothing has chosen a link. */
    private const val DEFAULT_LE_MIN_SDK = 23

    const val OPEN_TIMEOUT_MS = 20_000L
    /** A first SPP connect waits for the pairing prompt. */
    const val OPEN_BONDING_TIMEOUT_MS = 60_000L

    fun parse(id: String?): Link? = Link.values().firstOrNull { it.id == id }

    /** [stored] is null until something writes a link, so the default `le` keeps the old floor. */
    fun offered(sdk: Int, stored: Link?): Boolean = sdk >= (stored?.minSdk ?: DEFAULT_LE_MIN_SDK)

    /** How much longer a connect that has run for [waitedMs] may run. 0 closes it. */
    fun openExtensionMs(waitedMs: Long, bonding: Boolean): Long =
        if (bonding) (OPEN_BONDING_TIMEOUT_MS - waitedMs).coerceAtLeast(0L) else 0L
}
