package com.andrerinas.openheadunit.utils

import android.content.Context
import android.os.Build
import java.io.File

/** Tells one boot from the next, for a time stored against `elapsedRealtime`. */
object BootMark {

    /** New on every kernel boot, and unchanged when only the Android framework restarts. */
    private val kernelId: String? by lazy {
        try {
            File("/proc/sys/kernel/random/boot_id").readText().trim().ifEmpty { null }
        } catch (e: Exception) {
            AppLog.d("BootMark: no kernel boot id: ${e.message}")
            null
        }
    }

    /** The kernel id, else the boot count (API 24), else null. */
    fun current(context: Context): String? = kernelId ?: bootCount(context)

    private fun bootCount(context: Context): String? = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) null else try {
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT)
            .toString()
    } catch (e: Exception) {
        null
    }
}
