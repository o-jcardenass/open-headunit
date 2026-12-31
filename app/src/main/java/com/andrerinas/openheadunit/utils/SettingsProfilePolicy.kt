package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal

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
        "wifi-5ghz-channel", "hotspot-band", "hotspot-interface", "external-bt-zbt-transport",
        "external-bt-blink-transport", "external-bt-zj-socket-transport", "external-bt-suding-transport",
        "native-aa-ignore-external-bt", "native-aa-enable-bluetooth", "auto-enable-hotspot",
        "insecure-aa-rfcomm-listener"
    )

    /** Read once by a session, so a change needs a new one. */
    val sessionKeys = setOf(
        "dpi-floor-override", "dpi-portrait-override", "hide-battery-level", "hide-phone-signal", "hide-clock",
        "hide-exit-button", "narrow-band-profile-cap", "use-aaudio-output", "bt-announce", "resolutionId",
        "video-fit-mode", "gps-navigation", "dpi-pixel-density", "carplay-dpi", "dpi-auto-layout",
        "pixel-aspect-ratio-e4", "inset-left", "inset-top", "inset-right", "inset-bottom",
        "force-software-decoding", "software-video-decoder", "right-hand-drive", "vehicle-display-name",
        "vehicle-make", "vehicle-model", "vehicle-year", "vehicle-id", "vehicle-type", "head-unit-make",
        "head-unit-model", "video-codec", "gal-compatibility-mode", "fps-limit", "enable-audio-sink",
        "maps-audio-only", "static-audio-focus", "playback-focus-mode", "separate-audio-streams",
        "media-audio-stream", "guidance-audio-stream", "system-audio-stream", "audio-routing",
        "use-head-unit-microphone", "audio-latency-multiplier", "audio-matching-mode", "audio-queue-capacity",
        "use-aac-audio", "attach_hw_dsp_equalizer", "use-native-ssl", "aux-network-picture-width",
        "aux-network-picture-height", "enable-rotary", "use-libusb"
    )

    /** Every other profile key. Written out, so a new backup key fails a test until someone sorts it. */
    val liveKeys = setOf(
        "advanced-settings-active", "settings-rail-collapsed", "ui-scale-exit-dialog-percent",
        "auto-resume-playback-on-reconnect", "raise-projection-during-call", "car-signal-invert",
        "auto-restart-wifi-p2p-stuck", "left-two-finger-gesture", "right-two-finger-gesture",
        "long-press-two-finger-gesture", "left-tap-two-finger-gesture", "right-tap-two-finger-gesture",
        "down-two-finger-gesture", "gesture-action-left", "gesture-action-right", "gesture-action-down",
        "gesture-action-left-tap", "gesture-action-right-tap", "gesture-action-long-press", "gesture-edge-zone",
        "dim-opacity-percent", "night-overlay-text-size", "night-overlay-show-clock",
        "night-overlay-show-navigation", "night-overlay-show-track", "night-overlay-background",
        "keep-dummy-vpn-during-session", "keep-calls-on-phone", "stand-down-station-mode",
        "custom-self-mode-button-color", "custom-usb-button-color", "custom-wifi-button-color",
        "home-button-scale-percent", "home-favorite-apps", "show-home-favorite-apps", "show-home-widgets",
        "home-surface-opacity-percent", "show-home-clock", "show-home-speed", "use-fixed-sun-location",
        "fixed-sun-latitude", "fixed-sun-longitude", "hide-map-internet-notice", "geofence-locations",
        "location-outside-night", "native-driver-selection-mode", "native-driver-selection-timeout",
        "auto-kill-oem-apps", "network-addresses", "stretch_to_fill", "enable-floating-button",
        "floating-button-connection-status-mode", "floating-button-x-percent", "floating-button-y-percent",
        "floating-button-opacity-percent", "floating-button-disconnected-opacity-percent",
        "floating-button-size-dp", "aa-exit-action", "exit-stops-everything", "hud_mirroring",
        "ui-scale-home-percent", "ui-scale-settings-percent", "mic-sample-rate",
        "show-navigation-notifications", "sync-media-session-aa-metadata", "night-mode",
        "night-mode-threshold-lux", "light-sensor-hysteresis-percent", "light-sensor-switch-delay-sec",
        "night-mode-threshold-brightness", "key-codes", "key-bindings", "view-mode", "screen-orientation",
        "display-size-preset", "margin-left", "margin-top", "margin-right", "margin-bottom", "fullscreen-mode",
        "auto-connect-last-session", "auto-connect-single-usb", "media-key-routing", "volume-keys-to-phone",
        "speed-volume-mode", "mic-preferred-device", "mic-input-source", "mic-echo-canceler",
        "mic-noise-suppressor", "mic-auto-gain-control", "auto-connect-delay-seconds",
        "auto-request-usb-permission", "usb-wireless-dongle", "carplay-box-enabled", "carplay-native-enabled",
        "carplay-wireless-link", "reopen-on-reconnection", "auto-connect-priority-order",
        "external-power-disconnect", "external-power-disconnect-delay-seconds", "external-power-screen-off",
        "media-volume-offset", "assistant-volume-offset", "navigation-volume-offset", "night-mode-manual-start",
        "night-mode-manual-end", "app-theme-threshold-lux", "app-theme-threshold-brightness",
        "app-theme-manual-start", "app-theme-manual-end", "show-fps-counter", "overlay-position",
        "overlay-x-percent", "overlay-y-percent", "overlay-fields", "overlay-order", "overlay-text-size-sp",
        "monochrome-icons",
        "auto-monochrome-buttons-at-night", "home-background-night-mode", "use-extreme-dark-mode",
        "use-gradient-background", "aa-monochrome-enabled", "aa-desaturation-level", "app-theme",
        "kill-on-disconnect", "show-over-lock-screen", "night-overlay-while-locked", "locked-gestures",
        "relock-idle-seconds", "headunit-server-network", "headunit-server-auto-wifi-scan",
        "wait-for-wifi-before-wifi-direct", "wait-for-wifi-timeout", "loading-screen-show-text",
        "loading-screen-keep-aspect-ratio", "loading-screen-loop-video", "loading-screen-scale-percent",
        "show-toast-messages"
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

    /** Who asks for the switch. */
    enum class Cause {
        /** A pick in Settings. */
        PICK,
        /** An automation command. */
        COMMAND,
        /** A trigger device connected. */
        CONNECT,
        /** A trigger device disconnected. */
        DISCONNECT,
        /** The 30 minute memory ended. */
        MEMORY;

        val byHand get() = this == PICK || this == COMMAND
    }

    /** How far the projection session is. CONNECTED is before SSL, LIVE is after it. */
    enum class Phase { NONE, CONNECTING, CONNECTED, LIVE }

    /**
     * Whether the whole switch waits: for the settings screen, or for the end of a session it must not cut.
     * Only the [first] try of a pick runs under that screen: a later one would change values it has loaded.
     */
    fun waits(cause: Cause, phase: Phase, carPlayLive: Boolean, screenHolds: Boolean, first: Boolean = true): Boolean =
        (cause != Cause.PICK || !first) && screenHolds ||
            (cause == Cause.DISCONNECT || cause == Cause.MEMORY) && (phase != Phase.NONE || carPlayLive)

    /** A screen with unsaved values must not have the values changed under it. */
    fun asksFirst(cause: Cause, unsaved: Boolean): Boolean = cause == Cause.PICK && unsaved

    /** What a switch does to the wireless stack. */
    enum class WirelessStep {
        /** Keep the old wireless values, the launcher and the session, and ask again later. */
        HOLD,
        /** Stop the launcher and move the owner: the new values start nothing. */
        STOP,
        /** Move the owner and ask for a bring-up that is refused, so the refusal records a debt. */
        OWE,
        /** Move the owner only: the next bring-up reads it. */
        MOVE,
        /** Stop the launcher and start it on the new values. */
        REARM
    }

    /**
     * Asked before anything is stopped: a stop before a refused bring-up ends a session with nothing
     * to bring it back.
     *
     * @param startsNothing the new mode is Manual, or WiFi is not a chosen connection mode.
     */
    fun wirelessStep(
        connecting: Boolean,
        startsNothing: Boolean,
        wirelessSessionLive: Boolean,
        launcherStarted: Boolean,
        refusal: BringUpRefusal?,
    ): WirelessStep = when {
        connecting -> WirelessStep.HOLD
        startsNothing -> if (wirelessSessionLive) WirelessStep.HOLD else WirelessStep.STOP
        refusal == null -> WirelessStep.REARM
        launcherStarted || wirelessSessionLive -> WirelessStep.HOLD
        refusal == BringUpRefusal.SCREEN_DARK || refusal == BringUpRefusal.ARBITER -> WirelessStep.OWE
        else -> WirelessStep.MOVE
    }

    enum class Restart { NONE, NOW, AT_SSL }

    /** [wirelessRestarts] is a wireless change that a session over a wireless network must follow. */
    fun restart(sessionKeyChanged: Boolean, wirelessRestarts: Boolean, phase: Phase): Restart = when {
        !sessionKeyChanged && !wirelessRestarts -> Restart.NONE
        phase == Phase.LIVE -> Restart.NOW
        // Not announced yet in CONNECTING, so only a later phase has read the old values.
        phase == Phase.CONNECTED -> Restart.AT_SSL
        else -> Restart.NONE
    }

    /** A USB or Self Mode session is not over a network that a wireless key can move. */
    fun wirelessRestarts(wirelessMoved: Boolean, wirelessSession: Boolean, launcherStarted: Boolean): Boolean =
        wirelessMoved && wirelessSession && launcherStarted

    fun sessionKeyChanged(changed: Set<String>, vehicleTypeChangesSession: Boolean): Boolean =
        changed.any { it in sessionKeys && (it != "vehicle-type" || vehicleTypeChangesSession) }

    /** How a restarted session is brought back. MODE is the ordinary start of the active wireless mode. */
    enum class Route { SELF, SERVER, USB, NEARBY, MODE }

    /** [freshRoute] follows a wireless change: the route of the ended session is no longer there. */
    fun restartRoute(
        freshRoute: Boolean,
        wasSelfMode: Boolean,
        hasEndpoint: Boolean,
        lastWasUsb: Boolean,
        lastWasNearby: Boolean,
    ): Route = when {
        freshRoute -> Route.MODE
        wasSelfMode -> Route.SELF
        hasEndpoint -> Route.SERVER
        lastWasUsb -> Route.USB
        lastWasNearby -> Route.NEARBY
        else -> Route.MODE
    }

    /** The phone stored an endpoint on the old network, and only the user can clear it. */
    fun asksToForget(changed: Set<String>, endpointStored: Boolean): Boolean =
        endpointStored && changed.any { it in networkKeys }
}
