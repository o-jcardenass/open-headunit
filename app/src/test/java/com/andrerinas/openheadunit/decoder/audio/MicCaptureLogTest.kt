package com.andrerinas.openheadunit.decoder.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/** The once-per-capture lines, the loud threshold and what a closed capture may still say. */
class MicCaptureLogTest {
    private var now = 1000L
    private val lines = mutableListOf<String>()
    private fun log(routed: Int = 7) = MicCaptureLog({ now }, { routed }, { lines.add(it) })
    private fun MicCaptureLog.p(text: String) = "MicRecorder: [DEBUG-1492] cap=$cap $text"

    @Test fun `first sound and loud are said once each, loud from the threshold`() {
        val log = log()
        log.started(comm = -1, mode = 3)
        now += 10; log.read(0)
        now += 10; log.read(MicCaptureLog.LOUD_PEAK - 1)
        now += 10; log.read(MicCaptureLog.LOUD_PEAK - 1)
        now += 10; log.read(MicCaptureLog.LOUD_PEAK)
        now += 10; log.read(20000)
        assertEquals(listOf(
            log.p("start routed=7 comm=-1 mode=3"),
            log.p("first sound after 20ms peak=499 routed=7"),
            log.p("loud after 40ms peak=500 routed=7"),
        ), lines)
    }

    @Test fun `a change before start reads zero, after it reads the time since start`() {
        val log = log()
        log.routeChanged(15)
        log.started(comm = 7, mode = 3)
        now += 1500
        log.routeChanged(7); log.commChanged(-1)
        assertEquals(listOf(
            log.p("route after 0ms routed=15"),
            log.p("start routed=7 comm=7 mode=3"),
            log.p("route after 1500ms routed=7"),
            log.p("comm after 1500ms device=-1"),
        ), lines)
    }

    @Test fun `end is said once, removes the listeners and silences the old capture`() {
        val old = log()
        var removed = 0
        old.onClose { removed++ }
        old.onClose { error("removal failed") }
        old.onClose { removed++ }
        old.started(comm = -1, mode = 0)
        now += 100
        old.ended(bytes = 64, peak = 3, error = 0)
        old.ended(bytes = 64, peak = 3, error = -6)
        old.routeChanged(7); old.commChanged(7); old.read(900); old.close()
        assertEquals(2, removed)
        assertEquals(old.p("end after 100ms bytes=64 peak=3 routed=7 error=0"), lines.last())
        assertEquals(2, lines.size)
        assertEquals(old.cap + 1, log().cap)
    }
}
