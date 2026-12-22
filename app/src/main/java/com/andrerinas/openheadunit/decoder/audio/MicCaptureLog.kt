package com.andrerinas.openheadunit.decoder.audio

import java.util.concurrent.atomic.AtomicInteger

/** [DEBUG-1492] The log lines of one capture. It only reads; a failure here never reaches the capture. */
class MicCaptureLog(
    private val clock: () -> Long,
    private val routedType: () -> Int,
    private val sink: (String) -> Unit,
) {
    val cap = captures.incrementAndGet()

    private var startedAt: Long? = null
    private var soundLogged = false
    @Volatile private var loudLogged = false
    private var closed = false
    private val removals = mutableListOf<() -> Unit>()

    /** 0 for a change reported before startRecording() returned; -1 if the clock cannot be read. */
    private fun elapsed(): Long = startedAt?.let { since -> runCatching { clock() - since }.getOrDefault(-1L) } ?: 0L

    private fun line(text: () -> String) {
        runCatching { sink("MicRecorder: [DEBUG-1492] cap=$cap ${text()}") }
    }

    @Synchronized fun started(comm: Int, mode: Int) {
        if (closed) return
        runCatching { startedAt = clock() }
        line { "start routed=${routedType()} comm=$comm mode=$mode" }
    }

    @Synchronized fun routeChanged(routed: Int) {
        if (!closed) line { "route after ${elapsed()}ms routed=$routed" }
    }

    @Synchronized fun commChanged(device: Int) {
        if (!closed) line { "comm after ${elapsed()}ms device=$device" }
    }

    fun read(peak: Int) {
        if (loudLogged || peak <= 0) return
        synchronized(this) {
            if (closed || loudLogged) return
            if (!soundLogged) {
                soundLogged = true
                line { "first sound after ${elapsed()}ms peak=$peak routed=${routedType()}" }
            }
            if (peak >= LOUD_PEAK) {
                loudLogged = true
                line { "loud after ${elapsed()}ms peak=$peak routed=${routedType()}" }
            }
        }
    }

    /** Call before the record is released. */
    @Synchronized fun ended(bytes: Long, peak: Int, error: Int) {
        if (closed) return
        line { "end after ${elapsed()}ms bytes=$bytes peak=$peak routed=${routedType()} error=$error" }
        close()
    }

    @Synchronized fun onClose(remove: () -> Unit) { removals.add(remove) }

    /** Removes the listeners and silences any callback already posted. */
    @Synchronized fun close() {
        closed = true
        removals.forEach { runCatching(it) }
        removals.clear()
    }

    companion object {
        /** A peak this high is taken as real input, not the floor of a dead or idle route. */
        const val LOUD_PEAK = 500

        private val captures = AtomicInteger()
    }
}
