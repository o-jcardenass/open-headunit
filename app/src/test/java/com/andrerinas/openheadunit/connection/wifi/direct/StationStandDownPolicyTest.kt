package com.andrerinas.openheadunit.connection.wifi.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StationStandDownPolicyTest {

    // --- isAvailable: the guard lives in the device's framework, not in our target SDK ---

    @Test
    fun `below Q the platform honours it with no permission`() {
        assertTrue(StationStandDownPolicy.isAvailable(27, canDrawOverlays = false))
        assertTrue(StationStandDownPolicy.isAvailable(28, canDrawOverlays = false))
    }

    @Test
    fun `from Q to Android 14 the overlay permission is what gets past the guard`() {
        for (sdk in 29..34) {
            assertFalse("api $sdk", StationStandDownPolicy.isAvailable(sdk, canDrawOverlays = false))
            assertTrue("api $sdk", StationStandDownPolicy.isAvailable(sdk, canDrawOverlays = true))
        }
    }

    @Test
    fun `from Android 15 the bypass is gone and nothing works`() {
        assertFalse(StationStandDownPolicy.isAvailable(35, canDrawOverlays = true))
        assertFalse(StationStandDownPolicy.isAvailable(36, canDrawOverlays = true))
    }

    // --- shouldStandDown ---

    private fun decide(
        mode: StationStandDownMode = StationStandDownMode.AUTO,
        sdkInt: Int = 27,
        canDrawOverlays: Boolean = false,
        associated: Boolean = true,
        networkId: Int = 3,
        supports5Ghz: Boolean? = true,
        stationFrequencyMhz: Int = 2437,
        groupBand: P2pBandPreference = P2pBandPreference.AUTO,
    ) = StationStandDownPolicy.shouldStandDown(
        mode, sdkInt, canDrawOverlays, associated, networkId, supports5Ghz, stationFrequencyMhz,
        groupBand
    )

    @Test
    fun `auto stands down a 5 GHz radio whose station sits on 2_4 GHz`() {
        assertTrue(decide(supports5Ghz = true, stationFrequencyMhz = 2437))
        assertTrue(decide(supports5Ghz = true, stationFrequencyMhz = 2462))
    }

    @Test
    fun `auto leaves a 5 GHz station when the group is being asked for on 2_4 GHz`() {
        // Measured on the rig: under AUTO that split never finished joining, under ALWAYS the same
        // setup connected in under a minute and ran stable.
        assertTrue(
            decide(
                supports5Ghz = true, stationFrequencyMhz = 5745,
                groupBand = P2pBandPreference.FORCE_2_4GHZ
            )
        )
        assertFalse(
            decide(
                supports5Ghz = true, stationFrequencyMhz = 5745,
                groupBand = P2pBandPreference.AUTO
            )
        )
        assertFalse(
            decide(
                supports5Ghz = true, stationFrequencyMhz = 5745,
                groupBand = P2pBandPreference.FORCE_5GHZ
            )
        )
    }

    @Test
    fun `auto stands down a known 2_4 GHz-only station on legacy Android`() {
        assertTrue(decide(sdkInt = 25, supports5Ghz = false, stationFrequencyMhz = 2412))
        assertTrue(decide(sdkInt = 24, supports5Ghz = false, stationFrequencyMhz = 2412))
        assertFalse(decide(sdkInt = 26, supports5Ghz = false, stationFrequencyMhz = 2412))
    }

    @Test
    fun `a 2_4 GHz group on a radio with no 5 GHz band still keeps the station, which would only scan`() {
        assertFalse(
            decide(
                supports5Ghz = false, stationFrequencyMhz = 2437,
                groupBand = P2pBandPreference.FORCE_2_4GHZ
            )
        )
    }

    @Test
    fun `auto keeps the station joined on a radio with no 5 GHz band, which only scans if it leaves`() {
        assertFalse(decide(supports5Ghz = false, stationFrequencyMhz = 2437))
        assertFalse(decide(supports5Ghz = false, stationFrequencyMhz = 0))
    }

    @Test
    fun `auto keeps a station that is already on 5 GHz, the state measured to run clean`() {
        assertFalse(decide(supports5Ghz = true, stationFrequencyMhz = 5500))
        assertFalse(decide(supports5Ghz = null, stationFrequencyMhz = 5745))
    }

    @Test
    fun `auto treats an unknown band and an unreadable frequency as a unit that can gain a band`() {
        assertTrue(decide(supports5Ghz = null, stationFrequencyMhz = 0))
        assertTrue(decide(supports5Ghz = true, stationFrequencyMhz = 0))
    }

    @Test
    fun `always stands down whatever the band says`() {
        assertTrue(decide(mode = StationStandDownMode.ALWAYS, supports5Ghz = false, stationFrequencyMhz = 2437))
        assertTrue(decide(mode = StationStandDownMode.ALWAYS, supports5Ghz = true, stationFrequencyMhz = 5500))
    }

    @Test
    fun `never keeps the station joined whatever the band says`() {
        assertFalse(decide(mode = StationStandDownMode.NEVER, supports5Ghz = true, stationFrequencyMhz = 2437))
        assertFalse(decide(mode = StationStandDownMode.NEVER, supports5Ghz = null, stationFrequencyMhz = 0))
    }

    @Test
    fun `never when nothing is joined`() {
        for (mode in StationStandDownMode.values()) {
            assertFalse(mode.name, decide(mode = mode, associated = false, canDrawOverlays = true))
        }
    }

    @Test
    fun `never on a hidden network id, which is what a redacted read looks like`() {
        for (mode in StationStandDownMode.values()) {
            assertFalse(mode.name, decide(mode = mode, networkId = -1, canDrawOverlays = true))
        }
    }

    @Test
    fun `never where the platform would refuse the call`() {
        for (mode in StationStandDownMode.values()) {
            assertFalse(mode.name, decide(mode = mode, sdkInt = 35, canDrawOverlays = true))
        }
    }

    @Test
    fun `the platform gate is the whole of it once a 2_4 GHz network is joined`() {
        for (sdk in 21..36) {
            for (overlay in listOf(false, true)) {
                assertEquals(
                    "api $sdk overlay=$overlay",
                    StationStandDownPolicy.isAvailable(sdk, overlay),
                    decide(sdkInt = sdk, canDrawOverlays = overlay)
                )
            }
        }
    }

    @Test
    fun `the 5 GHz band starts above 4000 MHz`() {
        assertFalse(StationStandDownPolicy.isFiveGhz(2484))
        assertFalse(StationStandDownPolicy.isFiveGhz(0))
        assertTrue(StationStandDownPolicy.isFiveGhz(5170))
        assertTrue(StationStandDownPolicy.isFiveGhz(5825))
    }

    // --- describeSkipped: exactly the complement of the mode's own decision ---

    @Test
    fun `a reason is given exactly when the mode leaves the station joined`() {
        for (sdkInt in listOf(25, 26, 27)) {
            for (mode in StationStandDownMode.values()) {
                for (band in listOf(null, false, true)) {
                    for (freq in listOf(0, 2437, 5500)) {
                        for (group in P2pBandPreference.values()) {
                            val stands = decide(
                                mode = mode, sdkInt = sdkInt, supports5Ghz = band,
                                stationFrequencyMhz = freq, groupBand = group
                            )
                            val why = StationStandDownPolicy.describeSkipped(
                                mode, sdkInt, band, freq, group
                            )
                            assertEquals(
                                "$mode api=$sdkInt band=$band freq=$freq group=$group",
                                stands,
                                why == null
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `the reasons name what decided`() {
        assertTrue(
            StationStandDownPolicy.describeSkipped(
                StationStandDownMode.AUTO, 27, false, 2437, P2pBandPreference.AUTO
            )!!.contains("no 5 GHz band")
        )
        assertTrue(
            StationStandDownPolicy.describeSkipped(
                StationStandDownMode.AUTO, 27, true, 5500, P2pBandPreference.AUTO
            )!!.contains("5500 MHz")
        )
        assertTrue(
            StationStandDownPolicy.describeSkipped(
                StationStandDownMode.NEVER, 27, true, 2437, P2pBandPreference.AUTO
            )!!.contains("setting")
        )
    }

    // --- describeUnavailable: exactly the complement of isAvailable ---

    @Test
    fun `says nothing when it will work`() {
        assertNull(StationStandDownPolicy.describeUnavailable(27, canDrawOverlays = false))
        assertNull(StationStandDownPolicy.describeUnavailable(30, canDrawOverlays = true))
    }

    @Test
    fun `names the overlay permission where that is the missing piece`() {
        val why = StationStandDownPolicy.describeUnavailable(30, canDrawOverlays = false)
        assertNotNull(why)
        assertTrue(why!!.contains("display over other apps"))
    }

    @Test
    fun `says there is no route at all from Android 15`() {
        val why = StationStandDownPolicy.describeUnavailable(35, canDrawOverlays = true)
        assertNotNull(why)
        assertFalse(why!!.contains("display over other apps"))
    }

    @Test
    fun `an explanation is offered for every state that is not available`() {
        for (sdk in 21..36) {
            for (overlay in listOf(false, true)) {
                val available = StationStandDownPolicy.isAvailable(sdk, overlay)
                val why = StationStandDownPolicy.describeUnavailable(sdk, overlay)
                assertEquals("api $sdk overlay=$overlay", available, why == null)
            }
        }
    }

    // --- standDownTarget: which network to leave when the station is not yet COMPLETED ---

    @Test
    fun `a station rejoining after a restore is stood down`() {
        assertEquals(
            StationStandDownPolicy.Target(3, StationStandDownPolicy.Station.AFTER_RESTORE),
            StationStandDownPolicy.standDownTarget("SCANNING", -1, 3, 800)
        )
    }

    @Test
    fun `a joining station names its own network`() {
        for (s in listOf("AUTHENTICATING", "ASSOCIATING", "ASSOCIATED", "FOUR_WAY_HANDSHAKE", "GROUP_HANDSHAKE")) {
            assertEquals(
                StationStandDownPolicy.Target(3, StationStandDownPolicy.Station.JOINING),
                StationStandDownPolicy.standDownTarget(s, 3, -1, null)
            )
        }
        assertEquals(
            StationStandDownPolicy.Target(3, StationStandDownPolicy.Station.JOINED),
            StationStandDownPolicy.standDownTarget("COMPLETED", 3, -1, null)
        )
    }

    @Test
    fun `an old restore or none leaves an idle station alone`() {
        assertNull(StationStandDownPolicy.standDownTarget("SCANNING", -1, 3, 30_000))
        assertNull(StationStandDownPolicy.standDownTarget("SCANNING", -1, 3, -5))
        assertNull(StationStandDownPolicy.standDownTarget("DISCONNECTED", -1, -1, null))
    }

    // --- shouldRestore: a record with no restore is the one harmful outcome ---

    @Test
    fun `the restore selects the network below Lollipop`() {
        assertTrue(StationStandDownPolicy.restoreSelects(17))
        assertTrue(StationStandDownPolicy.restoreSelects(19))
        assertFalse(StationStandDownPolicy.restoreSelects(21))
    }

    @Test
    fun `the other saved networks that were enabled are enabled again`() {
        assertEquals(listOf(5, 8), StationStandDownPolicy.othersToEnable(listOf(3, 5, 8), 3))
        assertTrue(StationStandDownPolicy.othersToEnable(listOf(3), 3).isEmpty())
    }

    @Test
    fun `restores whenever a record is standing`() {
        assertTrue(StationStandDownPolicy.shouldRestore(0))
        assertTrue(StationStandDownPolicy.shouldRestore(7))
    }

    @Test
    fun `nothing to restore when no record is standing`() {
        assertFalse(StationStandDownPolicy.shouldRestore(-1))
    }

    @Test
    fun `a record another group still holds is kept`() {
        assertFalse(StationStandDownPolicy.shouldRestore(3, setOf(StationStandDownPolicy.Holder.NATIVE_AA)))
        assertFalse(StationStandDownPolicy.shouldRestore(3, setOf(StationStandDownPolicy.Holder.CARPLAY)))
    }

    @Test
    fun `the last holder out restores`() {
        assertTrue(StationStandDownPolicy.shouldRestore(3, emptySet()))
        assertFalse(StationStandDownPolicy.shouldRestore(-1, emptySet()))
    }

    // --- holder book: who keeps the station off, and which start took the hold ---

    private val native = StationStandDownPolicy.Holder.NATIVE_AA
    private val carPlay = StationStandDownPolicy.Holder.CARPLAY

    @Test
    fun `a hold adds its holder before any decision is read`() {
        val book = StationHoldBook()
        book.hold(carPlay, 1)
        assertEquals(setOf(carPlay), book.holders)
        assertFalse(StationStandDownPolicy.shouldRestore(3, book.holders))
    }

    @Test
    fun `releasing one of two holders keeps the stand-down`() {
        val book = StationHoldBook()
        book.hold(native, 0)
        book.hold(carPlay, 1)
        assertTrue(book.release(native, 0))
        assertFalse(StationStandDownPolicy.shouldRestore(3, book.holders))
    }

    @Test
    fun `releasing the last holder restores`() {
        val book = StationHoldBook()
        book.hold(native, 0)
        book.hold(carPlay, 1)
        book.release(native, 0)
        book.release(carPlay, 1)
        assertTrue(StationStandDownPolicy.shouldRestore(3, book.holders))
    }

    @Test
    fun `clear drops every holder`() {
        val book = StationHoldBook()
        book.hold(native, 0)
        book.hold(carPlay, 1)
        book.clear()
        assertTrue(book.holders.isEmpty())
    }

    @Test
    fun `a release from an older start frees nothing`() {
        val book = StationHoldBook()
        book.hold(carPlay, 1)
        book.hold(carPlay, 2)
        assertFalse(book.release(carPlay, 1))
        assertEquals(setOf(carPlay), book.holders)
        assertTrue(book.release(carPlay, 2))
        assertTrue(book.holders.isEmpty())
    }

    @Test
    fun `a second host joins a standing stand-down without a new outcome`() {
        assertTrue(StationStandDownPolicy.joinsStandingStandDown(setOf(native), 3))
        assertFalse(StationStandDownPolicy.joinsStandingStandDown(emptySet(), 3))
        assertFalse(StationStandDownPolicy.joinsStandingStandDown(setOf(native), -1))
    }

    @Test
    fun `a release with no hold left still lets the record be restored`() {
        val book = StationHoldBook()
        assertTrue(book.release(carPlay, 5))
        assertTrue(StationStandDownPolicy.shouldRestore(3, book.holders))
    }

    @Test
    fun `a new service restores an orphan but not a record a live holder owns`() {
        assertTrue(StationStandDownPolicy.restoresAtServiceStart(3, emptySet()))
        assertFalse(StationStandDownPolicy.restoresAtServiceStart(3, setOf(carPlay)))
        assertFalse(StationStandDownPolicy.restoresAtServiceStart(-1, emptySet()))
    }
}
