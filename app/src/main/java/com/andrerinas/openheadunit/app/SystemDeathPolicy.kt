package com.andrerinas.openheadunit.app

/**
 * Reads the crash mark a WiFi Direct handoff left, at the next service start. On some units a
 * phone joining our group kills system_server; the verdict needs a later Android boot under the
 * same kernel boot id, so an unknown or changed kernel costs a missed death, never a false pause.
 */
object SystemDeathPolicy {

    enum class Verdict { NO_MARK, SYSTEM_DEATH, COLD_BOOT, NO_RESTART_SIGNAL, NO_KERNEL_ID }

    private const val LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED"

    /** Only this action is sent once per Android boot; ACC and quick-boot wakes are not boots. */
    fun countsAsBoot(action: String?): Boolean = action == LOCKED_BOOT_COMPLETED

    /** A cold boot can start late enough that the clock reads past the mark: the kernel id decides. */
    fun verdict(
        markPresent: Boolean,
        bootsAtMark: Int,
        bootsNow: Int,
        elapsedAtMarkMs: Long,
        elapsedNowMs: Long,
        kernelAtMark: String?,
        kernelNow: String?,
    ): Verdict = when {
        !markPresent -> Verdict.NO_MARK
        elapsedNowMs <= elapsedAtMarkMs -> Verdict.COLD_BOOT
        kernelAtMark != null && kernelNow != null && kernelAtMark != kernelNow -> Verdict.COLD_BOOT
        bootsNow <= bootsAtMark -> Verdict.NO_RESTART_SIGNAL
        kernelAtMark == null || kernelNow == null -> Verdict.NO_KERNEL_ID
        else -> Verdict.SYSTEM_DEATH
    }
}
