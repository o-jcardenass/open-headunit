package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * One probe run on a plain thread. It drives the app's link classes and posts every call to the
 * main thread, where their callbacks arrive too.
 */
class Esp32LinkProbe(
    private val args: Esp32LinkProbeArgs,
    private val createLink: () -> Esp32RelayTransport?,
    /** Starts an LE scan for the relay and returns its cancel. */
    private val scan: (onFound: (String) -> Unit) -> (() -> Unit),
    private val bondState: (String?) -> String,
    private val sdk: Int,
    private val log: (String) -> Unit,
) {
    private sealed class Event(val attempt: Int) {
        class Opened(attempt: Int, val result: Result<Unit>) : Event(attempt)
        class Frame(attempt: Int, val type: Int) : Event(attempt)
        class Lost(attempt: Int, val reason: String) : Event(attempt)
        class Found(attempt: Int, val address: String) : Event(attempt)
        object Stop : Event(0)
    }

    private class Stopped : Exception()
    private class StepFailed(val step: String, val reason: String, var afterMs: Long = 0) : Exception(reason)

    private class Up(
        val link: Esp32RelayTransport,
        val address: String,
        val scanMs: Long,
        val openMs: Long,
        val helloMs: Long,
        val statusMs: Long,
    )

    private val main = Handler(Looper.getMainLooper())
    private val events = LinkedBlockingQueue<Event>()
    private val stats = Esp32ProbeStats()
    private var attempt = 0
    private var live: Esp32RelayTransport? = null
    private var ok = 0
    private var failed = 0

    fun stop() = events.put(Event.Stop)

    /** Blocks until the run ends. */
    fun run() {
        line(
            "start mode=${args.mode.id} link=${args.link.id} address=${args.address ?: "none"} " +
                "scan=${if (args.scan) 1 else 0} cycles=${args.cycles} seconds=${args.seconds} sdk=$sdk " +
                "bond=${bondState(args.address)}"
        )
        val result = try {
            val passed = if (args.mode == Esp32LinkProbeArgs.Mode.CONNECT) connectCycles() else hold()
            if (passed) "ok" else "failed"
        } catch (_: Stopped) {
            "stopped"
        } catch (e: Exception) {
            line("error reason=${e.javaClass.simpleName}: ${e.message}")
            "failed"
        } finally {
            drop()
        }
        line(
            "end mode=${args.mode.id} link=${args.link.id} ok=$ok failed=$failed sent=${stats.sent} " +
                "answered=${stats.answered} rtt_p50_ms=${stats.rttP50Ms} rtt_max_ms=${stats.rttMaxMs} result=$result"
        )
    }

    private fun connectCycles(): Boolean {
        for (n in 1..args.cycles) {
            try {
                val up = openLink()
                stats.onSent(0)
                stats.onReply(up.statusMs)
                ok++
                line(
                    "cycle n=$n ok=1 scan_ms=${up.scanMs} open_ms=${up.openMs} hello_ms=${up.helloMs} " +
                        "status_ms=${up.statusMs} mtu=${up.link.mtu} bond=${bondState(up.address)}"
                )
            } catch (e: StepFailed) {
                failed++
                cycleFailed(n, e)
            }
            drop()
            if (n < args.cycles) pause(CYCLE_PAUSE_MS)
        }
        return failed == 0
    }

    /** `hold` ends at the first loss; `recover` reopens until the time is over. */
    private fun hold(): Boolean {
        val recover = args.mode == Esp32LinkProbeArgs.Mode.RECOVER
        val end = now() + args.seconds * 1000L
        var lostAt = 0L
        var attempts = 0
        var nextBeat = now() + BEAT_MS
        while (now() < end) {
            val up = try {
                attempts++
                openLink()
            } catch (e: StepFailed) {
                failed++
                cycleFailed(attempts, e)
                drop()
                if (!recover) return false
                pause(RETRY_PAUSE_MS)
                continue
            }
            ok++
            val upAt = now()
            line("up n=$ok outage_ms=${if (lostAt == 0L) 0L else upAt - lostAt}")
            var reason: String? = null
            while (reason == null && now() < end) {
                val tick = now() + TICK_MS
                stats.onSent(now())
                main.post { up.link.send(Esp32RelayProtocol.CMD_GET_STATUS) }
                while (reason == null) {
                    val event = next(minOf(tick, end)) ?: break
                    if (event is Event.Lost) reason = event.reason
                    if (event is Event.Frame && event.type == Esp32RelayProtocol.EVT_STATUS) stats.onReply(now())
                }
                if (now() >= nextBeat) {
                    nextBeat += BEAT_MS
                    line("beat sent=${stats.sent} answered=${stats.answered} rtt_max_ms=${stats.rttMaxMs}")
                }
            }
            drop()
            if (reason == null) return recover || stats.answered > 0
            lostAt = now()
            stats.onLinkGone()
            line("lost n=$ok held_ms=${lostAt - upAt} reason=$reason")
            if (!recover) return false
            pause(RETRY_PAUSE_MS)
        }
        return false
    }

    /** Scan if asked, open, HELLO, GET_STATUS. */
    private fun openLink(): Up {
        val id = ++attempt
        var address = args.address
        var scanMs = 0L
        if (args.scan) {
            val from = now()
            var cancel: () -> Unit = {}
            main.post { cancel = scan { events.put(Event.Found(id, it)) } }
            val found = try {
                step("scan", from) { await(from + SCAN_TIMEOUT_MS) { (it as? Event.Found)?.address } }
            } finally {
                main.post { cancel() }
            }
            scanMs = now() - from
            if (address == null) address = found
        }
        val target = address ?: throw StepFailed("scan", "no address")

        val link = createLink() ?: throw StepFailed("open", "link unsupported on sdk $sdk")
        live = link
        link.onFrame = { events.put(Event.Frame(id, it.type)) }
        link.onLinkLost = { events.put(Event.Lost(id, "link lost")) }
        link.onTransportError = { events.put(Event.Lost(id, it)) }

        val openFrom = now()
        main.post { guarded(id) { link.open(target) { events.put(Event.Opened(id, it)) } } }
        try {
            var opened = awaitOpen(openFrom + Esp32LinkPolicy.OPEN_TIMEOUT_MS)
            if (opened == null) {
                val more = Esp32LinkPolicy.openExtensionMs(now() - openFrom, bondState(target) == "bonding")
                if (more > 0) opened = awaitOpen(now() + more)
            }
            val result = opened ?: throw StepFailed(link.stage, "timeout")
            result.exceptionOrNull()?.let { throw StepFailed(link.stage, it.message ?: it.javaClass.simpleName) }
        } catch (e: StepFailed) {
            e.afterMs = now() - openFrom
            throw e
        }
        val openMs = now() - openFrom
        val helloMs = exchange("hello", link, Esp32RelayProtocol.CMD_HELLO, Esp32RelayProtocol.EVT_HELLO_ACK)
        val statusMs = exchange("status", link, Esp32RelayProtocol.CMD_GET_STATUS, Esp32RelayProtocol.EVT_STATUS)
        return Up(link, target, scanMs, openMs, helloMs, statusMs)
    }

    /** The result of the open, or null at [deadline]. A link lost before it is the failure. */
    private fun awaitOpen(deadline: Long): Result<Unit>? = try {
        await(deadline) { (it as? Event.Opened)?.result }
    } catch (e: StepFailed) {
        throw StepFailed(live?.stage ?: "open", e.reason)
    }

    private fun exchange(name: String, link: Esp32RelayTransport, command: Int, reply: Int): Long {
        val from = now()
        val id = attempt
        main.post { guarded(id) { link.send(command) } }
        step(name, from) {
            await(from + REPLY_TIMEOUT_MS) { event -> (event as? Event.Frame)?.takeIf { it.type == reply } }
        }
        return now() - from
    }

    /** Names the step on whatever ends it: a null result is a timeout. */
    private fun <T : Any> step(name: String, from: Long, block: () -> T?): T = try {
        block() ?: throw StepFailed(name, "timeout")
    } catch (e: StepFailed) {
        throw StepFailed(name, e.reason, now() - from)
    }

    /** A throw on the main thread, a missing permission for one, ends the step and not the app. */
    private fun guarded(id: Int, call: () -> Unit) {
        try {
            call()
        } catch (e: Exception) {
            events.put(Event.Lost(id, "${e.javaClass.simpleName}: ${e.message}"))
        }
    }

    /** The next event of this attempt, or null at [deadline]. */
    private fun next(deadline: Long): Event? {
        while (true) {
            val left = deadline - now()
            if (left <= 0) return null
            val event = events.poll(left, TimeUnit.MILLISECONDS) ?: continue
            if (event === Event.Stop) throw Stopped()
            if (event.attempt == attempt) return event
        }
    }

    private fun <T : Any> await(deadline: Long, match: (Event) -> T?): T? {
        while (true) {
            val event = next(deadline) ?: return null
            match(event)?.let { return it }
            if (event is Event.Lost) throw StepFailed("open", event.reason)
        }
    }

    private fun pause(ms: Long) {
        // A new number, so nothing from the closed link is read.
        attempt++
        next(now() + ms)
    }

    /** Closing the socket or gatt is what ends a connect that hangs. */
    private fun drop() {
        val link = live ?: return
        live = null
        main.post { link.close() }
    }

    private fun cycleFailed(n: Int, e: StepFailed) =
        line("cycle n=$n ok=0 step=${e.step} after_ms=${e.afterMs} reason=${e.reason}")

    private fun line(text: String) = log("RELAYPROBE: $text")

    private fun now() = SystemClock.elapsedRealtime()

    private companion object {
        const val SCAN_TIMEOUT_MS = 15_000L
        const val REPLY_TIMEOUT_MS = 5_000L
        const val CYCLE_PAUSE_MS = 2_000L
        const val RETRY_PAUSE_MS = 1_000L
        const val TICK_MS = 1_000L
        const val BEAT_MS = 30_000L
    }
}
