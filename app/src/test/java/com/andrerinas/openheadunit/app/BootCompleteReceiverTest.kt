package com.andrerinas.openheadunit.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The receiver with the user still locked, as a framework restart leaves it at LOCKED_BOOT_COMPLETED. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class BootCompleteReceiverTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun lockTheUser() {
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences("settings_device_protected", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(false)
    }

    private fun receive(action: String) = BootCompleteReceiver().onReceive(context, Intent(action))

    @Test
    fun `a locked boot counts one Android boot before the locked return`() {
        receive(Intent.ACTION_LOCKED_BOOT_COMPLETED)
        assertEquals(1, Settings.getAndroidBoots(context))
        assertNull(shadowOf(context as Application).nextStartedService)
    }

    @Test
    fun `the other boot actions count nothing`() {
        receive(Intent.ACTION_BOOT_COMPLETED)
        receive(Intent.ACTION_USER_UNLOCKED)
        receive("com.fyt.boot.ACCON")
        receive("android.intent.action.QUICKBOOT_POWERON")
        assertEquals(0, Settings.getAndroidBoots(context))
    }
}
