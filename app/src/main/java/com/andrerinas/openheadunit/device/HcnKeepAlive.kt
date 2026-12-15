package com.andrerinas.openheadunit.device

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.utils.AppLog

/** Android side of [HcnKeepAlivePolicy]: reads and clears the device owner state. */
object HcnKeepAlive {
    private const val TAG = "HcnKeepAlive"

    fun isSourceServicePresent(): Boolean = try {
        Class.forName(HcnKeepAlivePolicy.SOURCE_SERVICE_CLASS, false, ClassLoader.getSystemClassLoader())
        true
    } catch (_: Throwable) {
        false
    }

    fun isDeviceOwner(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR2) return false
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.isDeviceOwnerApp(context.packageName)
        } catch (e: Exception) {
            AppLog.w("$TAG: could not read the device owner state: ${e.message}")
            false
        }
    }

    fun release(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            @Suppress("DEPRECATION")
            dpm.clearDeviceOwnerApp(context.packageName)
            AppLog.i("$TAG: device owner released")
            true
        } catch (e: SecurityException) {
            AppLog.w("$TAG: could not release the device owner: ${e.message}")
            false
        }
    }
}

/** Log-only: puts the keep-alive state in a reporter's log when the service starts. */
internal class HcnKeepAliveHack(private val appContext: Context) : DeviceHack {
    override val id = ID

    override fun start() {
        AppLog.i("HcnKeepAlive: device owner=${HcnKeepAlive.isDeviceOwner(appContext)}, " +
            "SourceService=${HcnKeepAlive.isSourceServicePresent()}")
    }

    override fun stop() {}

    companion object {
        const val ID = "hcn.keep_alive"
    }
}
