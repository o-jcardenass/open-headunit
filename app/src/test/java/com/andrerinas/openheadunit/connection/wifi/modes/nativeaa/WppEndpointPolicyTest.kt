package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability
import com.andrerinas.openheadunit.utils.SettingsProfile
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WppEndpointPolicyTest {

    @Test
    fun `wifi direct withholds while its identity is unproven, even with the server listening`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, GroupIdentityStability.UNPROVEN, false)
        assertTrue(decision is WppEndpointDecision.Withhold)
    }

    @Test
    fun `wifi direct withholds on a unit that re-addresses the group every create`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, GroupIdentityStability.CHANGED, false)
        assertTrue(decision is WppEndpointDecision.Withhold)
        assertTrue((decision as WppEndpointDecision.Withhold).reason.contains("new address every time it comes up"))
    }

    @Test
    fun `wifi direct advertises once the identity has repeated`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, GroupIdentityStability.STABLE, false)
        assertEquals(WppEndpointDecision.Advertise(5299), decision)
    }

    @Test
    fun `a not-measured verdict on wifi direct is not a pass`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, GroupIdentityStability.NOT_MEASURED, false)
        assertTrue(decision is WppEndpointDecision.Withhold)
    }

    @Test
    fun `an access point on its own address advertises`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.HOTSPOT, 5299, GroupIdentityStability.STABLE, false)
        assertEquals(WppEndpointDecision.Advertise(5299), decision)
    }

    @Test
    fun `an access point that randomises its address is refused like a group that does`() {
        // Android has randomised soft AP addresses since 10, so the hotspot is no longer exempt.
        val decision = WppEndpointPolicy.decide(NativeStrategy.HOTSPOT, 5299, GroupIdentityStability.CHANGED, false)
        assertTrue(decision is WppEndpointDecision.Withhold)
        assertTrue((decision as WppEndpointDecision.Withhold).reason.contains("access point"))
    }

    @Test
    fun `hotspot withholds when nothing is listening`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.HOTSPOT, null, GroupIdentityStability.STABLE, false)
        assertTrue(decision is WppEndpointDecision.Withhold)
    }

    @Test
    fun `a stable wifi direct group with nothing listening still withholds`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, null, GroupIdentityStability.STABLE, false)
        assertTrue(decision is WppEndpointDecision.Withhold)
    }

    @Test
    fun `the refusals say different things and each says something`() {
        val unproven = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, GroupIdentityStability.UNPROVEN, false)
        val changed = WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, GroupIdentityStability.CHANGED, false)
        val notListening = WppEndpointPolicy.decide(NativeStrategy.HOTSPOT, null, GroupIdentityStability.STABLE, false)
        val reasons = listOf(unproven, changed, notListening).map { (it as WppEndpointDecision.Withhold).reason }
        assertTrue(reasons.all { it.isNotBlank() })
        assertEquals(3, reasons.toSet().size)
    }

    @Test
    fun `every identity refusal says how to clear an endpoint the phone already holds`() {
        // Measured: withholding stops us creating a record and does nothing to one Android Auto is
        // already carrying, which it dials until it is forgotten.
        for (identity in listOf(GroupIdentityStability.UNPROVEN, GroupIdentityStability.CHANGED)) {
            val reason = (WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, 5299, identity, false)
                as WppEndpointDecision.Withhold).reason
            assertTrue(identity.name, reason.contains("forget this head unit on the phone"))
        }
    }

    @Test
    fun `the credentials are kept only where our address will still be ours next time`() {
        assertTrue(WppEndpointPolicy.keepsNetwork(GroupIdentityStability.STABLE, false))
        for (identity in GroupIdentityStability.values().filter { it != GroupIdentityStability.STABLE }) {
            assertFalse(identity.name, WppEndpointPolicy.keepsNetwork(identity, false))
        }
    }

    @Test
    fun `keeping the network and advertising the endpoint answer the same question`() {
        // Field 5 and field 6 must never disagree: a phone told to keep a network it cannot find
        // again is the poisoning this whole policy exists to avoid.
        for (strategy in NativeStrategy.values()) {
            for (identity in GroupIdentityStability.values()) {
                for (varies in listOf(false, true)) {
                    val advertises =
                        WppEndpointPolicy.decide(strategy, 5299, identity, varies) is WppEndpointDecision.Advertise
                    assertEquals("$strategy/$identity/$varies", WppEndpointPolicy.keepsNetwork(identity, varies), advertises)
                }
            }
        }
    }

    @Test
    fun `a silent server withholds the endpoint without making the network unkeepable`() {
        // The two are deliberately not the same test: whether anything is listening says nothing
        // about whether our address is the same one next time.
        val identity = GroupIdentityStability.STABLE
        assertTrue(WppEndpointPolicy.decide(NativeStrategy.WIFI_DIRECT, null, identity, false) is WppEndpointDecision.Withhold)
        assertTrue(WppEndpointPolicy.keepsNetwork(identity, false))
    }

    @Test
    fun `a port the server reports is advertised verbatim, not the default`() {
        val decision = WppEndpointPolicy.decide(NativeStrategy.HOTSPOT, 41234, GroupIdentityStability.STABLE, false)
        assertEquals(41234, (decision as WppEndpointDecision.Advertise).port)
    }

    @Test
    fun `a profile that holds a mode, a transport or a pair withholds the endpoint`() {
        val keys = listOf(
            "wifi-connection-mode", "native-ap-transport", "use-system-hotspot", "hotspot-ssid", "hotspot-password",
            "wifi-direct-group-name", "wifi-direct-group-passphrase", "wifi-direct-identity-user-set",
            "wifi-direct-stable-identity", "static-bssid", "static-p2p-bssid", "hotspot-interface",
        )
        for (key in keys) {
            val varies = SettingsProfilePolicy.variesNetwork(listOf(SettingsProfile("p", "P", mapOf(key to null))))
            val decision = WppEndpointPolicy.decide(NativeStrategy.HOTSPOT, 5299, GroupIdentityStability.STABLE, varies)
            assertTrue(key, (decision as WppEndpointDecision.Withhold).reason.startsWith("a settings profile"))
        }
        // A band does not move what the phone stored.
        assertFalse(
            SettingsProfilePolicy.variesNetwork(
                listOf(SettingsProfile("p", "P", mapOf("wifi-direct-band" to 2, "hotspot-band" to 1, "fps-limit" to 30)))
            )
        )
    }
}
