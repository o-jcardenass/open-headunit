package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/** The extras of one probe start. */
data class Esp32LinkProbeArgs(
    val mode: Mode,
    val link: Esp32LinkPolicy.Link,
    /** Null only for `le` with a scan: the first relay that advertises its name. */
    val address: String?,
    val scan: Boolean,
    val cycles: Int,
    val seconds: Int,
) {
    enum class Mode(val id: String) { CONNECT("connect"), HOLD("hold"), RECOVER("recover"), SAVE("save"), STOP("stop") }

    companion object {
        private val MAC = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

        /** @throws IllegalArgumentException with the reason to log */
        fun parse(extra: (String) -> String?): Esp32LinkProbeArgs {
            val mode = Mode.values().firstOrNull { it.id == extra("mode") }
                ?: throw IllegalArgumentException("unknown mode")
            val link = Esp32LinkPolicy.parse(extra("link"))
                ?: if (mode == Mode.STOP) Esp32LinkPolicy.Link.LE else throw IllegalArgumentException("unknown link")
            val address = extra("address")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            if (address != null && !MAC.matches(address)) throw IllegalArgumentException("bad address")
            val scan = extra("scan") == "1"
            val byName = scan && link == Esp32LinkPolicy.Link.LE && mode != Mode.SAVE
            if (address == null && mode != Mode.STOP && !byName) throw IllegalArgumentException("address missing")
            fun count(name: String, default: Int): Int {
                val text = extra(name) ?: return default
                return text.toIntOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("bad $name")
            }
            return Esp32LinkProbeArgs(mode, link, address, scan, count("cycles", 10), count("seconds", 600))
        }
    }
}

/** GET_STATUS replies, matched oldest first. */
class Esp32ProbeStats {
    var sent = 0
        private set
    var answered = 0
        private set
    private val waiting = ArrayList<Long>()
    private val rtts = ArrayList<Long>()

    val rttMaxMs: Long get() = rtts.maxOrNull() ?: 0L
    val rttP50Ms: Long get() = if (rtts.isEmpty()) 0L else rtts.sorted()[(rtts.size - 1) / 2]

    fun onSent(now: Long) {
        sent++
        waiting.add(now)
    }

    fun onReply(now: Long) {
        // A request this old is lost; matching it would shift every later round trip.
        while (waiting.isNotEmpty() && now - waiting[0] > REPLY_LIMIT_MS) waiting.removeAt(0)
        if (waiting.isEmpty()) return
        rtts.add(now - waiting.removeAt(0))
        answered++
    }

    /** The link that carried the open requests is gone. */
    fun onLinkGone() = waiting.clear()

    private companion object {
        const val REPLY_LIMIT_MS = 5_000L
    }
}
