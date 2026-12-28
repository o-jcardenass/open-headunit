package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32LinkPolicy.Link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Esp32LinkPolicyTest {
    @Test
    fun theContractLinkIdsParse() {
        assertEquals(Link.LE, Esp32LinkPolicy.parse("le"))
        assertEquals(Link.SPP, Esp32LinkPolicy.parse("spp"))
        assertEquals(Link.SPP_OPEN, Esp32LinkPolicy.parse("spp_open"))
        assertNull(Esp32LinkPolicy.parse("LE"))
        assertNull(Esp32LinkPolicy.parse(null))
    }

    @Test
    fun withNoStoredLinkTheRelayStaysHiddenBelow23() {
        for (sdk in 16..22) assertFalse("$sdk", Esp32LinkPolicy.offered(sdk, null))
        assertTrue(Esp32LinkPolicy.offered(23, null))
    }

    @Test
    fun aStoredLinkIsOfferedFromItsOwnFloor() {
        assertFalse(Esp32LinkPolicy.offered(17, Link.LE))
        assertTrue(Esp32LinkPolicy.offered(18, Link.LE))
        assertTrue(Esp32LinkPolicy.offered(16, Link.SPP))
        assertTrue(Esp32LinkPolicy.offered(16, Link.SPP_OPEN))
    }

    @Test
    fun onlyABondInProgressExtendsAConnect() {
        assertEquals(0L, Esp32LinkPolicy.openExtensionMs(20_000L, bonding = false))
        assertEquals(40_000L, Esp32LinkPolicy.openExtensionMs(20_000L, bonding = true))
        assertEquals(0L, Esp32LinkPolicy.openExtensionMs(60_000L, bonding = true))
    }
}
