package com.andrerinas.openheadunit.connection.wifi.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StationStandDownSettlePolicyTest {

    @Test
    fun `still associated inside the ceiling waits`() {
        assertEquals(
            StationStandDownSettlePolicy.Step.WAIT,
            StationStandDownSettlePolicy.step(stillAssociated = true, waitedMs = 0)
        )
    }

    @Test
    fun `having left creates immediately`() {
        assertEquals(
            StationStandDownSettlePolicy.Step.CREATE,
            StationStandDownSettlePolicy.step(stillAssociated = false, waitedMs = 0)
        )
    }

    @Test
    fun `the ceiling creates even while still associated`() {
        assertEquals(
            StationStandDownSettlePolicy.Step.CREATE,
            StationStandDownSettlePolicy.step(
                stillAssociated = true,
                waitedMs = StationStandDownSettlePolicy.CEILING_MS
            )
        )
    }

    @Test
    fun `an unreadable station does not hold the group up`() {
        assertEquals(
            StationStandDownSettlePolicy.Step.CREATE,
            StationStandDownSettlePolicy.step(stillAssociated = null, waitedMs = 0)
        )
    }

    @Test
    fun `the ceiling is the verify delay it replaces`() {
        assertEquals(StationStandDown.VERIFY_DELAY_MS, StationStandDownSettlePolicy.CEILING_MS)
    }

    @Test
    fun `awaitLeft creates as soon as the station is gone`() {
        val reads = ArrayDeque(listOf<Boolean?>(true, true, false))
        var clock = 0L
        var sleeps = 0
        val waited = StationStandDownSettlePolicy.awaitLeft({ reads.removeFirst() }, { clock }) {
            sleeps++
            clock += 100
        }
        assertEquals(200L, waited)
        assertEquals(2, sleeps)
    }

    @Test
    fun `awaitLeft stops at the ceiling on elapsed time, not on poll count`() {
        var clock = 0L
        var sleeps = 0
        val waited = StationStandDownSettlePolicy.awaitLeft({ true }, { clock }) {
            sleeps++
            clock += 1000
        }
        assertEquals(2, sleeps)
        assertEquals(2000L, waited)
    }

    @Test
    fun `an unreadable station never holds the group`() {
        var sleeps = 0
        val waited = StationStandDownSettlePolicy.awaitLeft({ null }, { 0L }) { sleeps++ }
        assertEquals(0, sleeps)
        assertEquals(0L, waited)
    }

    @Test
    fun `the others are enabled again at the join or at the ceiling`() {
        assertTrue(StationStandDownSettlePolicy.enablesOthers(true, 0))
        assertFalse(StationStandDownSettlePolicy.enablesOthers(false, 29_999))
        assertTrue(StationStandDownSettlePolicy.enablesOthers(null, 30_000))
    }
}
