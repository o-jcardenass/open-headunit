package com.andrerinas.openheadunit.utils

import android.app.Application
import android.content.Context
import com.andrerinas.openheadunit.app.SystemDeathMark
import com.andrerinas.openheadunit.app.SystemDeathPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SettingsCrashMarkTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private companion object {
        const val K1 = "2f1c0d5e-0000-4000-8000-000000000001"
        const val K2 = "9a7b3c4d-0000-4000-8000-000000000002"
    }

    @Test
    fun `a Type 3 mark that meets a framework restart pauses wireless once`() {
        SystemDeathMark.set(context, 30_000L, K1)
        Settings.countAndroidBoot(context)
        val verdict = SystemDeathMark.readAtStart(context, 60_000L, K1)
        assertEquals(SystemDeathPolicy.Verdict.SYSTEM_DEATH, verdict)
        assertTrue(Settings.isWirelessPausedByBootLoop(context))
        assertTrue(Settings.isPauseFromSystemDeath(context))
        assertFalse(Settings.clearCrashMark(context))
        // The mark is gone, so the next start reads no mark and sets nothing more.
        assertEquals(SystemDeathPolicy.Verdict.NO_MARK, SystemDeathMark.readAtStart(context, 90_000L, K1))
    }

    @Test
    fun `a Type 3 mark that meets a cold boot clears and pauses nothing`() {
        for (kernelNow in listOf(K2, null)) {
            SystemDeathMark.set(context, 30_000L, K1)
            Settings.countAndroidBoot(context)
            val verdict = SystemDeathMark.readAtStart(context, 60_000L, kernelNow)
            assertTrue(verdict != SystemDeathPolicy.Verdict.SYSTEM_DEATH)
            assertFalse(Settings.isWirelessPausedByBootLoop(context))
            assertFalse(Settings.isPauseFromSystemDeath(context))
            assertFalse(Settings.clearCrashMark(context))
        }
    }

    @Test
    fun `a mark reads back until a clean end clears it`() {
        Settings.setCrashMark(context, 4, 90_000L, K1)
        assertEquals(4, Settings.getCrashMarkBoots(context))
        assertEquals(90_000L, Settings.getCrashMarkElapsedMs(context))
        assertEquals(K1, Settings.getCrashMarkKernelBootId(context))
        assertTrue(Settings.clearCrashMark(context))
        assertEquals(-1, Settings.getCrashMarkBoots(context))
        assertEquals(0L, Settings.getCrashMarkElapsedMs(context))
        assertNull(Settings.getCrashMarkKernelBootId(context))
        assertFalse(Settings.clearCrashMark(context))
    }

    @Test
    fun `an absent mark reads as no mark`() {
        val boots = Settings.getCrashMarkBoots(context)
        val verdict = SystemDeathPolicy.verdict(
            markPresent = boots >= 0,
            bootsAtMark = boots,
            bootsNow = Settings.getAndroidBoots(context) + 3,
            elapsedAtMarkMs = Settings.getCrashMarkElapsedMs(context),
            elapsedNowMs = 1_000_000L,
            kernelAtMark = Settings.getCrashMarkKernelBootId(context),
            kernelNow = K1,
        )
        assertEquals(SystemDeathPolicy.Verdict.NO_MARK, verdict)
    }

    @Test
    fun `clearing the boot-loop state clears the system death cause too`() {
        Settings.setWirelessPausedByBootLoop(context, true)
        Settings.setPauseFromSystemDeath(context, true)
        Settings.clearBootLoopState(context)
        assertFalse(Settings.isWirelessPausedByBootLoop(context))
        assertFalse(Settings.isPauseFromSystemDeath(context))
        // A cause bit alone, with no pause flag and no strikes, still needs the clear.
        Settings.setPauseFromSystemDeath(context, true)
        Settings.clearBootLoopState(context)
        assertFalse(Settings.isPauseFromSystemDeath(context))
    }
}
