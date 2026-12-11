package com.andrerinas.openheadunit.app

import com.andrerinas.openheadunit.app.SystemDeathPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemDeathPolicyTest {

    private companion object {
        const val K1 = "2f1c0d5e-0000-4000-8000-000000000001"
        const val K2 = "9a7b3c4d-0000-4000-8000-000000000002"
    }

    @Test
    fun `a framework restart under a live mark is a system death`() {
        // #453 mtk6771: LOCKED_BOOT_COMPLETED about 12 s after the death, kernel clock still running.
        assertEquals(Verdict.SYSTEM_DEATH, SystemDeathPolicy.verdict(true, 4, 5, 600_000, 612_000, K1, K1))
    }

    @Test
    fun `a power cut inside a session is a cold boot, not a death`() {
        assertEquals(Verdict.COLD_BOOT, SystemDeathPolicy.verdict(true, 4, 5, 600_000, 25_000, K1, K2))
        // The clock alone vetoes it even when the kernel id cannot be read.
        assertEquals(Verdict.COLD_BOOT, SystemDeathPolicy.verdict(true, 4, 5, 600_000, 25_000, null, null))
    }

    @Test
    fun `a power cut after an early Type 3 is a cold boot, not a death`() {
        // Type 3 at 30 s of uptime, the next start at 60 s: the clock reads past the mark.
        assertEquals(Verdict.COLD_BOOT, SystemDeathPolicy.verdict(true, 4, 5, 30_000, 60_000, K1, K2))
    }

    @Test
    fun `an unread kernel id is a miss, never a death`() {
        assertEquals(Verdict.NO_KERNEL_ID, SystemDeathPolicy.verdict(true, 4, 5, 30_000, 60_000, null, K1))
        assertEquals(Verdict.NO_KERNEL_ID, SystemDeathPolicy.verdict(true, 4, 5, 30_000, 60_000, K1, null))
        assertEquals(Verdict.NO_KERNEL_ID, SystemDeathPolicy.verdict(true, 4, 5, 30_000, 60_000, null, null))
    }

    @Test
    fun `a restart with no boot broadcast logs only`() {
        // ACC sleep, a process kill, or a unit that sends no LOCKED_BOOT_COMPLETED (O1).
        assertEquals(Verdict.NO_RESTART_SIGNAL, SystemDeathPolicy.verdict(true, 4, 4, 600_000, 900_000, K1, K1))
    }

    @Test
    fun `a counter that went back is no restart signal`() {
        assertEquals(Verdict.NO_RESTART_SIGNAL, SystemDeathPolicy.verdict(true, 4, 0, 600_000, 900_000, K1, K1))
    }

    @Test
    fun `no mark is no verdict, whatever the counters read`() {
        assertEquals(Verdict.NO_MARK, SystemDeathPolicy.verdict(false, 4, 9, 600_000, 25_000, K1, K2))
    }

    @Test
    fun `only a death verdict comes from a rising clock, a new boot and the same kernel`() {
        val clocks = listOf(0L, 600_000L, 600_001L, 900_000L)
        val kernels = listOf(K1, K2, null)
        for (boots in 0..6) for (now in clocks) for (kernelAtMark in kernels) for (kernelNow in kernels) {
            val v = SystemDeathPolicy.verdict(true, 4, boots, 600_000, now, kernelAtMark, kernelNow)
            val sameKernel = kernelAtMark != null && kernelAtMark == kernelNow
            assertEquals(boots > 4 && now > 600_000 && sameKernel, v == Verdict.SYSTEM_DEATH)
        }
    }

    @Test
    fun `only the locked boot broadcast counts as a boot`() {
        assertTrue(SystemDeathPolicy.countsAsBoot("android.intent.action.LOCKED_BOOT_COMPLETED"))
        assertFalse(SystemDeathPolicy.countsAsBoot("android.intent.action.BOOT_COMPLETED"))
        assertFalse(SystemDeathPolicy.countsAsBoot("android.intent.action.USER_UNLOCKED"))
        assertFalse(SystemDeathPolicy.countsAsBoot("com.fyt.boot.ACCON"))
        assertFalse(SystemDeathPolicy.countsAsBoot("android.intent.action.QUICKBOOT_POWERON"))
        assertFalse(SystemDeathPolicy.countsAsBoot(null))
    }
}
