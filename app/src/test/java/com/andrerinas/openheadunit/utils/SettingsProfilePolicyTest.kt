package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertTrue
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.WirelessStep
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Route
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Restart
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Phase
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.By
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Cause
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Choice
import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal
import com.andrerinas.openheadunit.aap.AudioSessionConfig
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

    @Test fun `live settings switch without a restart`() {
        val changed = setOf("app-theme", "show-home-clock", "view-mode")
        assertFalse(SettingsProfilePolicy.sessionKeyChanged(changed, vehicleTypeChangesSession = false))
        assertEquals(Restart.NONE, SettingsProfilePolicy.restart(false, false, Phase.LIVE))
        // The vehicle type counts only when the announced type moves.
        assertFalse(SettingsProfilePolicy.sessionKeyChanged(setOf("vehicle-type"), false))
        assertTrue(SettingsProfilePolicy.sessionKeyChanged(setOf("vehicle-type"), true))
    }

    @Test fun `every profile key is in exactly one restart group`() {
        val groups = listOf(
            SettingsProfilePolicy.wirelessKeys, SettingsProfilePolicy.sessionKeys, SettingsProfilePolicy.liveKeys
        )
        val wrong = SettingsBackupManager.backupKeys.keys.filter { key ->
            groups.count { key in it } != if (SettingsProfilePolicy.holds(key)) 1 else 0
        }
        assertEquals(emptyList<String>(), wrong)
        assertEquals(emptyList<String>(), groups.flatten().filterNot(SettingsProfilePolicy::holds))
    }

    @Test fun `a change of each AudioSessionConfig field restarts the session`() {
        val keys = mapOf(
            "enabled" to "enable-audio-sink", "staticFocus" to "static-audio-focus",
            "focusMode" to "playback-focus-mode", "separateStreams" to "separate-audio-streams",
            "mediaStream" to "media-audio-stream", "guidanceStream" to "guidance-audio-stream",
            "systemStream" to "system-audio-stream", "aac" to "use-aac-audio",
            "attachHwDspEqualizer" to "attach_hw_dsp_equalizer", "matchingMode" to "audio-matching-mode",
            "mapsAudioOnly" to "maps-audio-only", "carAudioUsages" to "audio-routing",
        )
        val fields = AudioSessionConfig::class.java.declaredFields
            .filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(fields, keys.keys)
        assertEquals(emptyList<String>(), keys.values.filterNot { it in SettingsProfilePolicy.sessionKeys })
    }

    @Test fun `a wireless key does not restart a USB or Self Mode session`() {
        assertFalse(SettingsProfilePolicy.wirelessRestarts(true, wirelessSession = false, launcherStarted = true))
        assertTrue(SettingsProfilePolicy.wirelessRestarts(true, wirelessSession = true, launcherStarted = true))
        assertFalse(SettingsProfilePolicy.wirelessRestarts(true, wirelessSession = true, launcherStarted = false))
        assertFalse(SettingsProfilePolicy.wirelessRestarts(false, wirelessSession = true, launcherStarted = true))
    }

    @Test fun `a disconnect never restarts a session`() {
        for (cause in listOf(Cause.DISCONNECT, Cause.MEMORY)) {
            for (phase in listOf(Phase.CONNECTING, Phase.CONNECTED, Phase.LIVE)) {
                assertTrue("$cause $phase", SettingsProfilePolicy.waits(cause, phase, false, false))
            }
            assertFalse(SettingsProfilePolicy.waits(cause, Phase.NONE, false, false))
        }
        assertFalse(SettingsProfilePolicy.waits(Cause.CONNECT, Phase.LIVE, false, false))
        assertFalse(SettingsProfilePolicy.waits(Cause.PICK, Phase.LIVE, false, false))
    }

    @Test fun `a disconnect waits for a live CarPlay session`() {
        assertTrue(SettingsProfilePolicy.waits(Cause.DISCONNECT, Phase.NONE, carPlayLive = true, screenHolds = false))
        assertFalse(SettingsProfilePolicy.waits(Cause.CONNECT, Phase.NONE, carPlayLive = true, screenHolds = false))
    }

    @Test fun `wireless keys are held while a connection starts`() {
        assertEquals(WirelessStep.HOLD, step(connecting = true))
        assertEquals(Restart.NONE, SettingsProfilePolicy.restart(true, false, Phase.CONNECTING))
        assertEquals(Restart.AT_SSL, SettingsProfilePolicy.restart(true, false, Phase.CONNECTED))
        assertEquals(Restart.NOW, SettingsProfilePolicy.restart(true, false, Phase.LIVE))
        assertEquals(Restart.NONE, SettingsProfilePolicy.restart(true, false, Phase.NONE))
    }

    @Test fun `every switch from outside waits for the settings screen`() {
        for (cause in Cause.values()) {
            for (phase in Phase.values()) {
                if (cause == Cause.PICK) continue
                assertTrue("$cause $phase", SettingsProfilePolicy.waits(cause, phase, false, screenHolds = true))
            }
        }
        assertFalse(SettingsProfilePolicy.waits(Cause.PICK, Phase.NONE, false, screenHolds = true))
        assertTrue(SettingsProfilePolicy.waits(Cause.PICK, Phase.NONE, false, screenHolds = true, first = false))
    }

    @Test fun `a hand pick with unsaved values asks before it switches`() {
        assertTrue(SettingsProfilePolicy.asksFirst(Cause.PICK, unsaved = true))
        assertFalse(SettingsProfilePolicy.asksFirst(Cause.PICK, unsaved = false))
        assertFalse(SettingsProfilePolicy.asksFirst(Cause.CONNECT, unsaved = true))
    }

    @Test fun `a wireless change never redials the route of the ended session`() {
        for (self in listOf(false, true)) for (endpoint in listOf(false, true)) for (usb in listOf(false, true)) {
            assertEquals(Route.MODE, SettingsProfilePolicy.restartRoute(true, self, endpoint, usb, !usb))
        }
        assertEquals(Route.SELF, SettingsProfilePolicy.restartRoute(false, true, true, true, false))
        assertEquals(Route.SERVER, SettingsProfilePolicy.restartRoute(false, false, true, true, false))
        assertEquals(Route.USB, SettingsProfilePolicy.restartRoute(false, false, false, true, false))
        assertEquals(Route.NEARBY, SettingsProfilePolicy.restartRoute(false, false, false, false, true))
        assertEquals(Route.MODE, SettingsProfilePolicy.restartRoute(false, false, false, false, false))
    }

    @Test fun `a network or mode change with a stored endpoint asks the phone to forget`() {
        assertTrue(SettingsProfilePolicy.asksToForget(setOf("wifi-connection-mode"), endpointStored = true))
        assertTrue(SettingsProfilePolicy.asksToForget(setOf("static-bssid"), endpointStored = true))
        assertFalse(SettingsProfilePolicy.asksToForget(setOf("wifi-connection-mode"), endpointStored = false))
        assertFalse(SettingsProfilePolicy.asksToForget(setOf("wifi-direct-band", "hotspot-band"), endpointStored = true))
    }

    private fun step(
        connecting: Boolean = false, startsNothing: Boolean = false, live: Boolean = false,
        up: Boolean = false, refusal: BringUpRefusal? = null,
    ) = SettingsProfilePolicy.wirelessStep(connecting, startsNothing, live, up, refusal)

    @Test fun `each wireless step`() {
        assertEquals(WirelessStep.HOLD, step(connecting = true, startsNothing = true))
        // A Manual profile, or WiFi not chosen: a live wireless session is not ended for it.
        assertEquals(WirelessStep.HOLD, step(startsNothing = true, live = true, up = true))
        assertEquals(WirelessStep.STOP, step(startsNothing = true, up = true))
        for (refusal in BringUpRefusal.values()) {
            assertEquals(refusal.name, WirelessStep.HOLD, step(up = true, refusal = refusal))
            assertEquals(refusal.name, WirelessStep.HOLD, step(live = true, refusal = refusal))
        }
        for (refusal in BringUpRefusal.values()) {
            val debt = refusal == BringUpRefusal.SCREEN_DARK || refusal == BringUpRefusal.ARBITER
            assertEquals(refusal.name, if (debt) WirelessStep.OWE else WirelessStep.MOVE, step(refusal = refusal))
        }
        // The session the WiFi button started, with WiFi not a chosen mode.
        assertEquals(WirelessStep.HOLD, step(startsNothing = true, live = true))
        assertEquals(WirelessStep.REARM, step(live = true, up = true))
        assertEquals(WirelessStep.REARM, step())
    }

    private val moto = SettingsProfile("m", "Motorcycle", triggers = setOf("AA:00"))
    private val car = SettingsProfile("c", "Car", triggers = setOf("cc:00"))
    private val both = listOf(moto, car)
    private val minute = 60_000L

    private fun decide(
        selection: String? = null, connected: Set<String> = emptySet(), seen: Map<String, String> = emptyMap(),
        mark: String? = "boot", now: Long = 100 * minute,
    ) = SettingsProfilePolicy.decide(selection, both, connected, seen, mark, now)

    @Test fun `a picked base or profile beats every trigger until Automatic`() {
        val connected = setOf("AA:00", "CC:00")
        assertEquals(Choice(null, By.HAND), decide(SettingsProfilePolicy.BASE, connected))
        assertEquals(Choice("c", By.HAND), decide("c", connected))
        assertEquals(Choice("m", By.CONNECTED), decide(null, connected))
    }

    @Test fun `two connected triggers, the higher profile wins`() {
        assertEquals("m", decide(connected = setOf("CC:00", "aa:00")).profileId)
        assertEquals("c", SettingsProfilePolicy.decide(null, listOf(car, moto), setOf("CC:00", "AA:00"), emptyMap(), "boot", 0).profileId)
    }

    @Test fun `a connected device beats a remembered one`() {
        assertEquals(Choice("c", By.CONNECTED), decide(connected = setOf("CC:00"), seen = mapOf("m" to "boot|${100 * minute}")))
    }

    @Test fun `the last profile holds for thirty minutes and then the base applies`() {
        val seen = mapOf("m" to "boot|${50 * minute}", "c" to "boot|${80 * minute}")
        assertEquals(Choice("c", By.MEMORY, 10 * minute), decide(seen = seen))
        assertEquals(Choice("c", By.MEMORY, 1L), decide(seen = seen, now = 110 * minute - 1))
        assertEquals(Choice(null, By.NONE), decide(seen = seen, now = 110 * minute))
    }

    @Test fun `a seen time of another boot does not count, also with a larger clock`() {
        val seen = mapOf("m" to "earlier|${1 * minute}", "c" to "${1 * minute}")
        assertEquals(Choice(null, By.NONE), decide(seen = seen, now = 2 * minute))
        assertEquals(Choice(null, By.NONE), decide(seen = mapOf("m" to "boot|0"), mark = null, now = minute))
    }

    @Test fun `deleting the picked profile returns to Automatic`() {
        val state = SettingsProfiles(both, "c", "c", selection = "c")
        assertEquals(null, state.delete("c").selection)
        assertEquals("c", state.delete("m").selection)
        assertEquals(SettingsProfilePolicy.BASE, state.copy(selection = SettingsProfilePolicy.BASE).delete("c").selection)
    }

    @Test fun `the log line names the profile and the reason`() {
        assertEquals("SettingsProfile: active=Car by=connected", SettingsProfilePolicy.logLine("Car", By.CONNECTED))
        assertEquals("SettingsProfile: active=base by=none", SettingsProfilePolicy.logLine(null, By.NONE))
        assertEquals("SettingsProfile: active=Car by=memory", SettingsProfilePolicy.logLine("Car", By.MEMORY))
        assertEquals("SettingsProfile: active=base by=hand", SettingsProfilePolicy.logLine(null, By.HAND))
    }

    @Test fun `the live read beats a disconnect event and a null read is not a drop`() {
        assertEquals(null, SettingsProfilePolicy.linkAfterDisconnect(true, secondRead = false))
        assertEquals(true, SettingsProfilePolicy.linkAfterDisconnect(true, secondRead = true))
        assertEquals(false, SettingsProfilePolicy.linkAfterDisconnect(false, secondRead = false))
        // Unreadable: the disconnect event is the last word.
        assertEquals(false, SettingsProfilePolicy.linkAfterDisconnect(null, secondRead = false))
        assertTrue(SettingsProfilePolicy.linkOnRead(bluetoothOn = true, read = null, last = true))
        assertFalse(SettingsProfilePolicy.linkOnRead(bluetoothOn = true, read = false, last = true))
        assertFalse(SettingsProfilePolicy.linkOnRead(bluetoothOn = false, read = true, last = true))
    }

    @Test fun `a short drop of the active trigger changes nothing`() {
        val before = decide(connected = setOf("CC:00"))
        val dropped = decide(seen = mapOf("c" to "boot|${100 * minute}"))
        assertEquals(before.profileId, dropped.profileId)
        assertEquals(before, decide(connected = setOf("CC:00"), seen = mapOf("c" to "boot|${100 * minute}")))
    }

    @Test fun `a live session keeps the memory of a trigger and a hand pick earns none`() {
        assertTrue(SettingsProfilePolicy.refreshesSeen(null, By.CONNECTED, sessionLive = true))
        assertTrue(SettingsProfilePolicy.refreshesSeen(null, By.MEMORY, sessionLive = true))
        assertFalse(SettingsProfilePolicy.refreshesSeen(null, By.MEMORY, sessionLive = false))
        assertFalse(SettingsProfilePolicy.refreshesSeen("c", By.HAND, sessionLive = true))
        assertFalse(SettingsProfilePolicy.refreshesSeen(null, By.NONE, sessionLive = true))
    }

    @Test fun `external module evidence adds the picker notice`() {
        assertFalse(SettingsProfilePolicy.showsModuleNotice(null, null))
        assertTrue(SettingsProfilePolicy.showsModuleNotice("/dev/rf_serial exists", null))
        assertTrue(SettingsProfilePolicy.showsModuleNotice(null, "sys.fyt.bluetooth_type=2"))
    }
}
