package com.andrerinas.openheadunit.utils

/** Which settings a profile can hold, and which of them only move together. */
object SettingsProfilePolicy {
    private val outsidePrefixes = listOf(
        "auto-start-", "auto-disconnect-bt-", "debug-", "log-", "device-specific-", "wifi-scan-", "native-phones"
    )
    private val outsideKeys = setOf(
        "allow-devices", "connection-modes", "primary-connection", "vehicle-car-bt-macs", "app-language",
        "bt-address", "bluetooth-manager-service-name", "enable-car-launcher", "listen-for-usb-devices",
        "usb-connect-on-plug-in", "usb-blacklist", "carplay-network-ssid", Settings.KEY_ALLOW_EXTERNAL_CONFIGURATION
    )
    val hotspotPair = setOf("hotspot-ssid", "hotspot-password")
    val wifiDirectPair =
        setOf("wifi-direct-group-name", "wifi-direct-group-passphrase", "wifi-direct-identity-user-set")
    val pairs = listOf(hotspotPair, wifiDirectPair)

    val wirelessKeys = hotspotPair + wifiDirectPair + setOf(
        "wifi-connection-mode", "helper-connection-strategy", "native-ap-transport", "use-system-hotspot",
        "static-bssid", "static-p2p-bssid", "wifi-direct-stable-identity", "wifi-direct-band",
        "wifi-5ghz-channel", "hotspot-band", "hotspot-interface"
    )

    /** A profile with one of these can change the name, address or IP that a phone stored. */
    val networkKeys = hotspotPair + wifiDirectPair + setOf(
        "wifi-connection-mode", "native-ap-transport", "use-system-hotspot", "wifi-direct-stable-identity",
        "static-bssid", "static-p2p-bssid", "hotspot-interface"
    )

    fun variesNetwork(profiles: List<SettingsProfile>): Boolean =
        profiles.any { p -> p.values.keys.any { it in networkKeys } }

    fun holds(key: String): Boolean = key in SettingsBackupManager.backupKeys &&
        key !in SettingsBackupManager.resetOnlyKeys && key !in outsideKeys && outsidePrefixes.none { key.startsWith(it) }
}
