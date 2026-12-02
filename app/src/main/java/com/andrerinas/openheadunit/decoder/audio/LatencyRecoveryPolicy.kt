package com.andrerinas.openheadunit.decoder.audio

/** Repay lower targets and sustained backlog with small overlaps. A transient peak is not
 * stale PCM: only a full input/render window can authorize extra consumption. */
internal class LatencyRecoveryPolicy(private val sampleRate: Int, private val maxBudgetFrames: Int = sampleRate) {
    private var previousTarget = 0
    private var previousPacket = 0
    private var budget = 0
    private var debt = 0
    private var excess = 0
    private var windowStart = -1L
    private var windowInput = 0L
    private var windowCycles = 0
    private var lastObservation = -1L
    private var minimumDepth = Int.MAX_VALUE
    private var maximumDepth = 0
    private var allowance = 0
    private var nextCorrection = 0L
    // Back-to-back render calls can follow a multi-cycle device drain. Keep that
    // observed batching slack across two existing render windows, not for the session.
    private var renderSlack = 0
    private var previousRenderSlack = 0
    private var lastDepth = 0

    fun observe(nowMs: Long, target: Int, packetFrames: Int, slack: Int, depth: Int,
                inputFrames: Long, canRecover: Boolean = true) {
        // A stall reserve can hold the target near 2 s. A 1 s cap would trim that reserve as backlog.
        val newBudget = (target.toLong() + slack).coerceIn(0, maxBudgetFrames.toLong()).toInt()
        if (target > previousTarget) debt = 0
        else debt = (debt + previousTarget - target).coerceAtMost(sampleRate)
        if (target != previousTarget || packetFrames != previousPacket || newBudget != budget ||
            lastObservation < 0 || nowMs - lastObservation !in 0..499) resetWindow()
        if (lastObservation >= 0 && nowMs - lastObservation in 0..499) renderSlack = maxOf(renderSlack,
            ((nowMs - lastObservation) * sampleRate / 1000).toInt() - sampleRate / 100)
        previousTarget = target
        previousPacket = packetFrames
        budget = newBudget
        lastObservation = nowMs
        if (!canRecover) { debt = 0; resetWindow(); return }
        if (windowStart < 0) { windowStart = nowMs; windowInput = inputFrames }
        minimumDepth = minOf(minimumDepth, depth)
        maximumDepth = maxOf(maximumDepth, depth)
        windowCycles++
        val elapsed = nowMs - windowStart
        if (elapsed >= 500 && (windowCycles >= 50 || elapsed >= 1000)) {
            // Require both elapsed time and render progress, not exactly 50 calls in 500ms.
            // A slightly late renderer may finish the same observation window later.
            // Sparse playback still expires after one second without authorizing correction.
            if (inputFrames > windowInput && windowCycles >= 50) {
                allowance = (minimumDepth - reserve()).coerceAtLeast(0)
                // The budget describes a peak. Reconstruct at most one packet above the
                // observed trough, capped by the actual peak; an isolated decoder spike
                // must not be mistaken for persistent latency, nor leave a packet of debt.
                excess = (minOf(maximumDepth, minimumDepth + packetFrames) - budget).coerceAtLeast(0)
            } else {
                allowance = 0
                excess = 0
            }
            previousRenderSlack = renderSlack
            renderSlack = 0
            minimumDepth = depth
            maximumDepth = depth
            windowStart = nowMs
            windowInput = inputFrames
            windowCycles = 1
        }
    }

    /** A proposal only; settle it after the ring actually consumes these extra frames. */
    fun correction(nowMs: Long, depth: Int): Int {
        lastDepth = depth
        if (nowMs < nextCorrection) return 0
        // A lower target is not proof that this depth contains dispensable PCM.
        // Repay target debt only above the current target plus recent renderer slack;
        // the separately proven sustained-excess path and trough guard remain intact.
        val liveDebt = minOf(debt, (depth - previousTarget - maxOf(renderSlack, previousRenderSlack)).coerceAtLeast(0))
        return minOf(sampleRate / 1000, maxOf(liveDebt, excess), allowance,
            (depth - reserve()).coerceAtLeast(0))
    }

    fun consumed(nowMs: Long, frames: Int, pacingFrames: Int = frames) {
        if (frames <= 0) return
        debt = (debt - frames).coerceAtLeast(0)
        excess = (excess - frames).coerceAtLeast(0)
        allowance = (allowance - frames).coerceAtLeast(0)
        // Keep historical troughs in the same frame position as the current bank.
        if (minimumDepth != Int.MAX_VALUE) minimumDepth = (minimumDepth - frames).coerceAtLeast(0)
        maximumDepth = (maximumDepth - frames).coerceAtLeast(0)
        // A better waveform match can consume less than the 1ms proposal. Scale the wait
        // to actual consumption so repeated small matches still repay backlog. The ceiling is 1%,
        // or 3% while half a second or more above target: a burst after a long stall sits there.
        val waitPerFrame = if (lastDepth - previousTarget >= sampleRate / 2) 33_000L else 100_000L
        nextCorrection = nowMs + maxOf(1L,
            (maxOf(frames, pacingFrames) * waitPerFrame + sampleRate - 1) / sampleRate)
    }

    // Keep a render cycle plus 5ms beyond the expected trough of the packet sawtooth.
    private fun reserve() = maxOf(sampleRate / 100, previousTarget - previousPacket) + sampleRate / 200

    fun reset() {
        previousTarget = 0; previousPacket = 0; budget = 0
        debt = 0; nextCorrection = 0L; lastObservation = -1L; lastDepth = 0
        resetWindow()
    }

    private fun resetWindow() {
        renderSlack = 0; previousRenderSlack = 0
        allowance = 0; excess = 0; windowStart = -1L
        windowCycles = 0
        minimumDepth = Int.MAX_VALUE; maximumDepth = 0
    }
}
