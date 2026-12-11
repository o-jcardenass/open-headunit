package com.andrerinas.openheadunit.app

import android.content.Context
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import java.io.File

/**
 * Writes the crash mark at a WiFi Direct Type 3 and reads it at the next service start. The kernel
 * boot id survives a framework restart and changes at a cold boot, which the clock cannot tell.
 */
object SystemDeathMark {

    fun kernelBootId(): String? = try {
        File("/proc/sys/kernel/random/boot_id").readText().trim().ifEmpty { null }
    } catch (e: Exception) {
        null
    }

    fun set(context: Context, elapsedMs: Long, kernelBootId: String?) {
        val boots = Settings.getAndroidBoots(context)
        Settings.setCrashMark(context, boots, elapsedMs, kernelBootId)
        AppLog.i("NativeAA: crash mark set boots=$boots elapsedMs=$elapsedMs kernel=${kernelBootId?.take(8)}")
    }

    /** Clears the mark and, on a death, sets the wireless pause with its cause bit. */
    fun readAtStart(context: Context, elapsedNowMs: Long, kernelNow: String?): SystemDeathPolicy.Verdict {
        val bootsAtMark = Settings.getCrashMarkBoots(context)
        val elapsedAtMark = Settings.getCrashMarkElapsedMs(context)
        val kernelAtMark = Settings.getCrashMarkKernelBootId(context)
        val bootsNow = Settings.getAndroidBoots(context)
        val verdict = SystemDeathPolicy.verdict(
            bootsAtMark >= 0, bootsAtMark, bootsNow, elapsedAtMark, elapsedNowMs, kernelAtMark, kernelNow,
        )
        if (verdict == SystemDeathPolicy.Verdict.NO_MARK) return verdict
        val line = "AapService: crash mark verdict=$verdict boots=$bootsAtMark->$bootsNow " +
            "elapsedMs=$elapsedAtMark->$elapsedNowMs kernel=${kernelAtMark?.take(8)}->${kernelNow?.take(8)}"
        Settings.clearCrashMark(context)
        if (verdict != SystemDeathPolicy.Verdict.SYSTEM_DEATH) {
            AppLog.i(line)
            return verdict
        }
        AppLog.w(line)
        Settings.setWirelessPausedByBootLoop(context, true)
        Settings.setPauseFromSystemDeath(context, true)
        return verdict
    }
}
