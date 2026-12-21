package com.andrerinas.openheadunit.connection.carplaynative.wireless

import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Interface
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Pick
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Refusal
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.direct.StationStandDownPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.helper.HelperStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayWirelessLinkPolicyTest {

    private val wlan = Interface("wlan0", "192.168.1.50")
    private val ap = Interface("ap0", "192.168.43.1")
    private val rmnet = Interface("rmnet0", "10.20.30.40")

    private fun use(pick: Pick) = pick as Pick.Use
    private fun refusal(pick: Pick) = (pick as Pick.Refuse).refusal

    @Test
    fun `no password is refused, because iOS fails on an open network`() {
        assertEquals(Refusal.NO_PASSWORD, refusal(CarPlayWirelessLinkPolicy.pick("Home", "", "Home", "192.168.1.50", listOf(wlan))))
    }

    @Test
    fun `a blank name takes the joined network on the station interface`() {
        val pick = use(CarPlayWirelessLinkPolicy.pick("", "secret12", "Home", "192.168.1.50", listOf(wlan)))
        assertEquals("wlan0", pick.interfaceName)
        assertEquals("192.168.1.50", pick.ipv4)
        assertEquals("Home", pick.ssid)
        assertEquals("secret12", pick.passphrase)
        assertTrue(pick.station)
        assertEquals(Refusal.NO_SSID, refusal(CarPlayWirelessLinkPolicy.pick("", "secret12", null, "192.168.1.50", listOf(wlan))))
    }

    @Test
    fun `with station and hotspot both up the SSID decides the interface`() {
        assertEquals("wlan0", use(CarPlayWirelessLinkPolicy.pick("Home", "secret12", "Home", "192.168.1.50", listOf(ap, wlan))).interfaceName)
        val hotspot = use(CarPlayWirelessLinkPolicy.pick("CarHotspot", "secret12", "Home", "192.168.1.50", listOf(ap, wlan)))
        assertEquals("ap0", hotspot.interfaceName)
        assertEquals("192.168.43.1", hotspot.ipv4)
        assertFalse(hotspot.station)
    }

    @Test
    fun `an unknown joined SSID trusts the user's name on the station`() {
        assertEquals("wlan0", use(CarPlayWirelessLinkPolicy.pick("Home", "secret12", null, "192.168.1.50", listOf(wlan))).interfaceName)
    }

    @Test
    fun `an older unit's hotspot on wlan1 is the hotspot, not the station`() {
        val wlan1 = Interface("wlan1", "192.168.43.1")
        val alone = use(CarPlayWirelessLinkPolicy.pick("AndroidAP", "secret12", null, null, listOf(wlan1)))
        assertEquals("wlan1", alone.interfaceName)
        assertFalse(alone.station)
        val beside = use(CarPlayWirelessLinkPolicy.pick("AndroidAP", "secret12", "Home", "192.168.1.50", listOf(wlan, wlan1)))
        assertEquals("wlan1", beside.interfaceName)
        assertFalse(beside.station)
        assertEquals("wlan0", use(CarPlayWirelessLinkPolicy.pick("Home", "secret12", "Home", "192.168.1.50", listOf(wlan1, wlan))).interfaceName)
    }

    @Test
    fun `Android's station address int reads as dotted text, and 0 as none`() {
        assertEquals("192.168.1.50", CarPlayWirelessLinkPolicy.ipv4Text(0x3201a8c0))
        assertNull(CarPlayWirelessLinkPolicy.ipv4Text(0))
    }

    @Test
    fun `a name that matches nothing is refused`() {
        assertEquals(Refusal.NOT_ON_NETWORK, refusal(CarPlayWirelessLinkPolicy.pick("Office", "secret12", "Home", "192.168.1.50", listOf(wlan))))
    }

    @Test
    fun `a mobile or wired address never goes out`() {
        assertEquals(Refusal.NO_ADDRESS, refusal(CarPlayWirelessLinkPolicy.pick("Home", "secret12", null, null, listOf(rmnet))))
        assertEquals(Refusal.NO_ADDRESS, refusal(CarPlayWirelessLinkPolicy.pick("", "secret12", "Home", null, listOf(rmnet))))
    }

    @Test
    fun `the iPhone's own hotspot is refused with a reason`() {
        val onIphone = Interface("wlan0", "172.20.10.3")
        assertEquals(Refusal.IPHONE_HOTSPOT, refusal(CarPlayWirelessLinkPolicy.pick("", "secret12", "Ana's iPhone", "172.20.10.3", listOf(onIphone))))
        assertFalse(CarPlayWirelessLinkPolicy.isIphoneHotspot("172.20.10.16"))
        assertFalse(CarPlayWirelessLinkPolicy.isIphoneHotspot("172.20.100.3"))
    }

    @Test
    fun `Android's unknown SSID reads as none`() {
        assertNull(CarPlayWirelessLinkPolicy.stationSsid("<unknown ssid>"))
        assertNull(CarPlayWirelessLinkPolicy.stationSsid("\"\""))
        assertEquals("Home", CarPlayWirelessLinkPolicy.stationSsid("\"Home\""))
    }

    @Test
    fun `only the named link restarts on a WiFi join, and only when it is not listening`() {
        assertTrue(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.WIFI_DIRECT, connected = true, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = true, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = false, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = false, stoppedByUser = false, carPlayWanted = false))
    }

    @Test
    fun `a listener the user closed is not brought back by a WiFi join`() {
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = false, stoppedByUser = true, carPlayWanted = true))
    }

    @Test
    fun `the named link never asks the WiFi Direct resolver, and WiFi Direct never asks the named one`() {
        val named = CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.NAMED_NETWORK, { error("WiFi Direct resolver") }) { "named" }
        assertEquals("named", named)
        val direct = CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.WIFI_DIRECT, { "p2p" }) { error("named resolver") }
        assertEquals("p2p", direct)
    }

    @Test
    fun `only the WiFi Direct link leaves the house network`() {
        assertEquals(
            StationStandDownPolicy.Holder.CARPLAY,
            CarPlayWirelessLinkPolicy.standDownHolder(CarPlayWirelessLink.WIFI_DIRECT, androidAutoNeedsStation = false)
        )
        assertNull(CarPlayWirelessLinkPolicy.standDownHolder(CarPlayWirelessLink.NAMED_NETWORK, androidAutoNeedsStation = false))
    }

    @Test
    fun `CarPlay does not leave the house network while Android Auto needs it`() {
        assertNull(CarPlayWirelessLinkPolicy.standDownHolder(CarPlayWirelessLink.WIFI_DIRECT, androidAutoNeedsStation = true))
    }

    @Test
    fun `Headunit Server, Manual and the Helper on the house or phone network need the station`() {
        val need = { mode: WifiLauncherMode, h: HelperStrategy -> CarPlayWirelessLinkPolicy.androidAutoNeedsStation(true, mode, h) }
        assertTrue(need(WifiLauncherMode.AUTO, HelperStrategy.WIFI_DIRECT))
        assertTrue(need(WifiLauncherMode.MANUAL, HelperStrategy.WIFI_DIRECT))
        assertTrue(need(WifiLauncherMode.HELPER, HelperStrategy.COMMON_WIFI))
        assertTrue(need(WifiLauncherMode.HELPER, HelperStrategy.PHONE_HOTSPOT))
        assertTrue(need(WifiLauncherMode.HELPER, HelperStrategy.NEARBY_DEVICES))
    }

    @Test
    fun `Native AA, a hosting Helper and CarPlay alone leave the station free`() {
        val need = { shows: Boolean, mode: WifiLauncherMode, h: HelperStrategy ->
            CarPlayWirelessLinkPolicy.androidAutoNeedsStation(shows, mode, h)
        }
        assertFalse(need(true, WifiLauncherMode.NATIVE, HelperStrategy.COMMON_WIFI))
        assertFalse(need(true, WifiLauncherMode.HELPER, HelperStrategy.WIFI_DIRECT))
        assertFalse(need(true, WifiLauncherMode.HELPER, HelperStrategy.HEADUNIT_HOTSPOT))
        assertFalse(need(false, WifiLauncherMode.AUTO, HelperStrategy.COMMON_WIFI))
    }

    @Test
    fun `a hold is given back only when one is held and Android Auto needs the station`() {
        assertTrue(CarPlayWirelessLinkPolicy.releasesHold(4L, androidAutoNeedsStation = true))
        assertFalse(CarPlayWirelessLinkPolicy.releasesHold(4L, androidAutoNeedsStation = false))
        assertFalse(CarPlayWirelessLinkPolicy.releasesHold(0L, androidAutoNeedsStation = true))
    }

    private fun removal(reads: List<Boolean?>, stepMs: Long): Triple<CarPlayWirelessLinkPolicy.Removal, Int, Int> {
        var removes = 0
        var i = 0
        var t = 0L
        var sleeps = 0
        val r = CarPlayWirelessLinkPolicy.removeUntilGone(
            remove = { removes++ },
            ourGroupUp = { reads.getOrElse(i++) { reads.last() } },
            now = { t },
            sleep = { t += stepMs; sleeps++ },
        )
        return Triple(r, removes, sleeps)
    }

    @Test
    fun `a failed removal is not counted as gone`() {
        val (r, removes, _) = removal(listOf(true, false, false), 500)
        assertEquals(CarPlayWirelessLinkPolicy.Removal.GONE, r)
        assertEquals(2, removes)
    }

    @Test
    fun `no group at the first read is gone after two clean reads`() {
        val (r, removes, _) = removal(listOf(false, false), 500)
        assertEquals(CarPlayWirelessLinkPolicy.Removal.GONE, r)
        assertEquals(1, removes)
    }

    @Test
    fun `a group still up gives up at the bound on elapsed time`() {
        val (r, _, sleeps) = removal(listOf(true), 1_000)
        assertEquals(CarPlayWirelessLinkPolicy.Removal.BOUND, r)
        assertEquals(10, sleeps)
    }

    @Test
    fun `an unanswered read never counts as gone`() {
        val (r, _, _) = removal(listOf(null), 500)
        assertEquals(CarPlayWirelessLinkPolicy.Removal.BOUND, r)
    }

    @Test
    fun `only the latest start or stop acts`() {
        assertEquals(CarPlayWirelessLinkPolicy.Turn.NONE, CarPlayWirelessLinkPolicy.turn(3, 4, true, 5))
        assertEquals(CarPlayWirelessLinkPolicy.Turn.NONE, CarPlayWirelessLinkPolicy.turn(3, 4, false, 0))
        assertEquals(CarPlayWirelessLinkPolicy.Turn.TEAR_DOWN, CarPlayWirelessLinkPolicy.turn(4, 4, false, 0))
    }

    @Test
    fun `a start that stands down again keeps the stopped start's hold`() {
        assertEquals(CarPlayWirelessLinkPolicy.Turn.HAND_OVER, CarPlayWirelessLinkPolicy.turn(4, 4, true, 5))
        assertEquals(CarPlayWirelessLinkPolicy.Turn.TEAR_DOWN, CarPlayWirelessLinkPolicy.turn(4, 4, true, 0))
    }

    @Test
    fun `an unknown stored id falls back to WiFi Direct`() {
        assertEquals(CarPlayWirelessLink.WIFI_DIRECT, CarPlayWirelessLink.byIdOrDefault(-1))
        assertEquals(CarPlayWirelessLink.NAMED_NETWORK, CarPlayWirelessLink.byIdOrDefault(1))
    }
}
