package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsProfilePolicyTest {

    @Test fun `outside keys never enter a profile`() {
        val outside = listOf(
            "native-phones", "native-phones-only", "allow-devices", "connection-modes", "primary-connection",
            "auto-start-self-mode", "auto-start-on-usb", "auto-start-on-boot", "auto-start-bt-macs",
            "auto-start-bt-name", "usb-connect-on-plug-in", "listen-for-usb-devices", "usb-blacklist",
            "auto-disconnect-bt-macs", "auto-disconnect-bt-delay-seconds", "vehicle-car-bt-macs",
            Settings.KEY_LOG_LEVEL, Settings.KEY_LOG_SOURCE, Settings.KEY_LOG_LOCATION, "debug-video-fault-injection",
            "app-language", Settings.KEY_ALLOW_EXTERNAL_CONFIGURATION, "bt-address", "bluetooth-manager-service-name",
            "device-specific-head-unit-model", "enable-car-launcher", "wifi-scan-enabled", "carplay-network-ssid",
        ) + SettingsBackupManager.resetOnlyKeys
        assertEquals(emptyList<String>(), outside.filter(SettingsProfilePolicy::holds))
        assertFalse(SettingsProfilePolicy.holds("wifi-direct-advertised-name"))
    }

    @Test fun `the wireless keys are profile keys`() {
        assertEquals(
            emptySet<String>(),
            SettingsProfilePolicy.wirelessKeys.filterNot(SettingsProfilePolicy::holds).toSet()
        )
    }
}
