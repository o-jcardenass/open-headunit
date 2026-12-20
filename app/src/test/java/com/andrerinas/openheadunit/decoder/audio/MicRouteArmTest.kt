package com.andrerinas.openheadunit.decoder.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which Bluetooth-mic actions each mic-input-source value performs. */
class MicRouteArmTest {
    private fun arm(v: Int) = MicRouteArm.setsMode(v) to MicRouteArm.setsRoute(v)

    @Test fun `plain sources do neither`() {
        for (v in listOf(0, 1, 2, 3)) assertEquals(false to false, arm(v))
    }

    @Test fun `existing Bluetooth values do both`() {
        assertEquals(true to true, arm(4))
        assertEquals(true to true, arm(MicRecorder.SOURCE_BLUETOOTH_SCO))
    }

    @Test fun `hidden arms do one each`() {
        assertEquals(false to true, arm(MicRouteArm.ROUTE_ONLY))
        assertEquals(true to false, arm(MicRouteArm.MODE_ONLY))
    }
}
