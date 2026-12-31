package com.andrerinas.openheadunit.utils

import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Restart
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Phase
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Cause
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import android.os.Looper
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import com.andrerinas.openheadunit.aap.AapService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class SettingsRestoreHandlerTest {
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        val broadcasts = mutableListOf<Intent>()
        val services = mutableListOf<Intent>()

        override fun sendBroadcast(intent: Intent) {
            broadcasts.add(intent)
        }

        override fun startService(service: Intent): ComponentName {
            services.add(service)
            return ComponentName(this, AapService::class.java)
        }
    }
    private val settings = Settings(context)
    private val prefs = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)

    @Test fun `unchanged import updates theme and night mode without rearming wireless`() {
        val before = SettingsRestoreHandler.capture(context, settings)
        val themeVersion = AppThemeManager.themeVersion.value
        assertFalse(SettingsRestoreHandler.apply(context, settings, before, emptySet()))
        assertTrue(context.services.isEmpty())
        assertEquals(listOf(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE), context.broadcasts.map { it.action })
        assertEquals(context.packageName, context.broadcasts.single().`package`)
        assertNotEquals(themeVersion, AppThemeManager.themeVersion.value)
    }

    @Test fun `wireless changes use the same service handoff as settings imports`() {
        settings.connectionModes = setOf(Settings.ConnectionMode.WIFI)
        val before = SettingsRestoreHandler.capture(context, settings)
        settings.externalBtZbtTransport = !settings.externalBtZbtTransport
        assertFalse(SettingsRestoreHandler.apply(context, settings, before, setOf("external-bt-zbt-transport")))
        assertEquals(listOf(AapService.ACTION_START_WIRELESS), context.services.map { it.action })
        assertTrue(context.services.single().getBooleanExtra(AapService.EXTRA_SETTINGS_REARM, false))
    }

    @Test fun `restoring automatic Bluetooth startup rearms the wireless launcher`() {
        settings.connectionModes = setOf(Settings.ConnectionMode.WIFI)
        settings.nativeAaEnableBluetooth = false
        val before = SettingsRestoreHandler.capture(context, settings)
        assertFalse(before.wireless.nativeAaEnableBluetooth)
        settings.nativeAaEnableBluetooth = true
        assertTrue(SettingsRestoreHandler.capture(context, settings).wireless.nativeAaEnableBluetooth)
        assertFalse(SettingsRestoreHandler.apply(context, settings, before, setOf("native-aa-enable-bluetooth")))
        assertEquals(listOf(AapService.ACTION_START_WIRELESS), context.services.map { it.action })
        assertTrue(context.services.single().getBooleanExtra(AapService.EXTRA_SETTINGS_REARM, false))
    }

    @Test fun `restoring the system hotspot choice rearms the wireless launcher`() {
        settings.connectionModes = setOf(Settings.ConnectionMode.WIFI)
        val before = SettingsRestoreHandler.capture(context, settings)
        settings.useSystemHotspot = true
        assertFalse(SettingsRestoreHandler.apply(context, settings, before, setOf("use-system-hotspot")))
        assertEquals(listOf(AapService.ACTION_START_WIRELESS), context.services.map { it.action })
    }

    @Test fun `removing wireless connection mode stops instead of starting the launcher`() {
        settings.connectionModes = setOf(Settings.ConnectionMode.WIFI)
        val before = SettingsRestoreHandler.capture(context, settings)
        settings.connectionModes = setOf(Settings.ConnectionMode.USB)
        SettingsRestoreHandler.apply(context, settings, before, setOf("connection-modes"))
        assertEquals(listOf(AapService.ACTION_STOP_WIRELESS), context.services.map { it.action })
    }

    @Test fun `all existing appearance triggers still require settings screen recreation`() {
        val changes = mapOf<String, Any>(
            "app-language" to "ru",
            "ui-scale-settings-percent" to 125,
            "app-theme" to Settings.AppTheme.DARK.value,
            "use-extreme-dark-mode" to true,
            "use-gradient-background" to !settings.useGradientBackground,
            Settings.KEY_SCREEN_ORIENTATION to 1,
            "hud_mirroring" to true
        )
        for ((key, value) in changes) {
            prefs.edit().clear().commit()
            val before = SettingsRestoreHandler.capture(context, settings)
            val editor = prefs.edit()
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Boolean -> editor.putBoolean(key, value)
            }
            editor.commit()
            assertTrue(key, SettingsRestoreHandler.requiresRecreation(before, settings))
        }
    }

    /** The service half of a switch: it refuses when told, and records each call in order. */
    private class FakeTarget : ProfileSwitchTarget {
        val calls = mutableListOf<String>()
        override var phase = Phase.NONE
        override var wirelessSession = false
        override var attemptInFlight = false
        override var carPlayLive = false
        override var launcherStarted = false
        override var settingsScreenHolds = false
        override var stoodDown = false
        override var exitTeardownOwed = false
        override var bluetoothOn = true
        override fun linkState(mac: String): Boolean? = null
        var refusal: BringUpRefusal? = null
        var floatingButtonUpdates = 0

        fun liveWireless() { phase = Phase.LIVE; wirelessSession = true; launcherStarted = true }

        override fun bringUpRefusal(mode: WifiLauncherMode) = refusal
        override fun liftStops() { calls += "lift" }
        var holding = false
        val heldCalls = mutableListOf<String>()
        private fun noteHeld(call: String) { if (holding) heldCalls += call }
        override fun <T> holdSessionEnd(turn: () -> T): T {
            holding = true
            return try { turn() } finally { holding = false }
        }
        override fun stopWireless() { noteHeld("stop"); calls += "stop"; launcherStarted = false }
        override fun rearmWireless() { noteHeld("rearm"); calls += "rearm"; launcherStarted = refusal == null }
        override fun restartSession(freshRoute: Boolean) { noteHeld("restart"); calls += "restart fresh=$freshRoute" }
        override fun holdRearmForSettings() { calls += "hold-rearm" }
        override fun applyAudio() { calls += "audio" }
        override fun updateFloatingButton() { floatingButtonUpdates++ }
        override fun startCarPlayWireless(trigger: StartTrigger, linkChanged: Boolean) {
            calls += "carplay $trigger link=$linkChanged"
        }
    }

    private val target = FakeTarget()

    private fun profile(vararg values: Pair<String, Any?>) =
        settings.addProfiles(listOf(SettingsProfile("p", "P", mapOf(*values))))

    private fun switch(cause: Cause = Cause.CONNECT, to: String? = "p") =
        SettingsRestoreHandler.applyProfileSwitch(context, settings, to, cause, target)

    @Test fun `a profile switch restarts and does not stop the service`() {
        profile("video-codec" to "H.265")
        target.liveWireless()
        assertEquals(Restart.NOW, switch().restart)
        assertEquals(listOf("restart fresh=false"), target.calls)
        assertEquals("H.265", settings.videoCodec)
        assertTrue(context.services.none { it.action == AapService.ACTION_STOP_SERVICE })
    }

    @Test fun `a profile switch forces the rearm before the restart, also for a pair alone`() {
        profile("hotspot-ssid" to "Moto", "hotspot-password" to "moto-secret")
        target.liveWireless()
        switch()
        assertEquals(listOf("stop", "rearm", "restart fresh=true"), target.calls)
        assertEquals("all in one hold of the session's end", listOf("stop", "rearm", "restart"), target.heldCalls)
        target.calls.clear()
        settings.profileStore!!.update { it.delete("p") }
        profile("wifi-direct-band" to 2)
        switch()
        assertEquals(listOf("stop", "rearm", "restart fresh=true"), target.calls)

        // With no session, also behind a cancelled driver selector: the launcher is still up.
        target.calls.clear()
        target.phase = Phase.NONE
        target.wirelessSession = false
        target.stoodDown = true
        settings.addProfiles(listOf(SettingsProfile("q", "Q", mapOf("hotspot-ssid" to "Moto", "hotspot-password" to "moto-secret"))))
        assertFalse(switch(to = "q").held)
        assertEquals(listOf("stop", "rearm"), target.calls.take(2))
    }

    @Test fun `a pick under the settings screen rearms at the close`() {
        profile("wifi-direct-band" to 2)
        target.refusal = BringUpRefusal.SETTINGS_SCREEN
        assertFalse(switch(Cause.PICK).held)
        assertEquals(listOf("lift", "hold-rearm", "audio"), target.calls)
        assertEquals(2, settings.wifiDirectBand)
    }

    @Test fun `a profile switch reapplies theme and night mode`() {
        profile("app-theme" to Settings.AppTheme.DARK.value)
        val themeVersion = AppThemeManager.themeVersion.value
        assertTrue(switch(Cause.PICK).recreate)
        assertNotEquals(themeVersion, AppThemeManager.themeVersion.value)
        assertEquals(listOf(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE), context.broadcasts.map { it.action })
        assertEquals(listOf("audio"), target.calls)
        assertEquals(1, target.floatingButtonUpdates)
    }

    @Test fun `an automatic switch keeps the user stop and the boot loop pause`() {
        profile("wifi-direct-band" to 2)
        target.refusal = BringUpRefusal.USER_STOP
        switch(Cause.CONNECT)
        switch(Cause.MEMORY, to = null)
        assertEquals("no lift, stop or rearm", listOf("audio", "audio"), target.calls)
        target.calls.clear()
        switch(Cause.COMMAND)
        assertEquals("lift", target.calls.first())
    }

    @Test fun `a refused rearm stops nothing and ends no session`() {
        profile("wifi-direct-band" to 2, "app-theme" to Settings.AppTheme.DARK.value)
        target.liveWireless()
        target.refusal = BringUpRefusal.SCREEN_DARK
        val switcher = SettingsProfileSwitcher(context, target) { settings }
        assertEquals(SettingsProfileSwitcher.Result.PENDING, switcher.switchTo("p", Cause.CONNECT))
        assertEquals("only the live part", listOf("audio"), target.calls)
        assertEquals(0, settings.wifiDirectBand)
        assertEquals(Settings.AppTheme.DARK, settings.appTheme)

        target.calls.clear()
        target.refusal = null
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertEquals(listOf("stop", "rearm", "restart fresh=true"), target.calls)
        assertEquals(2, settings.wifiDirectBand)
        switcher.close()
    }

    @Test fun `a restart owed before SSL runs when SSL succeeds`() {
        profile("video-codec" to "H.265")
        target.phase = Phase.CONNECTED
        val switcher = SettingsProfileSwitcher(context, target) { settings }
        switcher.switchTo("p", Cause.CONNECT)
        assertEquals(emptyList<String>(), target.calls)
        target.phase = Phase.LIVE
        switcher.recheck()
        switcher.recheck()
        assertEquals(listOf("restart fresh=false"), target.calls)
        switcher.close()
    }

    @Test fun `a held wireless change and an owed restart end in one restart on a fresh route`() {
        profile("video-codec" to "H.265", "wifi-direct-band" to 2)
        target.phase = Phase.CONNECTED
        val switcher = SettingsProfileSwitcher(context, target) { settings }
        switcher.switchTo("p", Cause.CONNECT)
        assertEquals(emptyList<String>(), target.calls)
        target.liveWireless()
        switcher.recheck()
        switcher.recheck()
        assertEquals(listOf("stop", "rearm", "restart fresh=true"), target.calls)
        switcher.close()
    }

    @Test fun `a switch that waited for the session end arms nothing after a user exit`() {
        profile("wifi-direct-band" to 2)
        target.liveWireless()
        val switcher = SettingsProfileSwitcher(context, target) { settings }
        switcher.switchTo("p", Cause.CONNECT)
        assertEquals(SettingsProfileSwitcher.Result.PENDING, switcher.switchTo(null, Cause.DISCONNECT))
        target.calls.clear()
        target.phase = Phase.NONE
        target.wirelessSession = false
        target.launcherStarted = false
        target.stoodDown = true
        switcher.recheck()
        assertEquals(listOf("audio"), target.calls)
        assertEquals(0, settings.wifiDirectBand)
        // A fresh pick by hand arms, as a Save does.
        target.calls.clear()
        switcher.switchTo("p", Cause.PICK)
        assertTrue(target.calls.toString(), "rearm" in target.calls)
        switcher.close()
    }

    @Test fun `a launcher that a user exit keeps follows a later switch`() {
        profile("wifi-direct-band" to 2)
        val switcher = SettingsProfileSwitcher(context, target) { settings }
        // A cancelled driver selector: no session ended, and the launcher stays up.
        target.stoodDown = true
        target.launcherStarted = true
        assertEquals(SettingsProfileSwitcher.Result.APPLIED, switcher.switchTo("p", Cause.CONNECT))
        assertEquals(listOf("stop", "rearm", "audio"), target.calls)

        // After an exit the rearm waits, because the teardown would act on the new launcher.
        target.calls.clear()
        target.exitTeardownOwed = true
        assertEquals(SettingsProfileSwitcher.Result.PENDING, switcher.switchTo(null, Cause.MEMORY))
        assertEquals(emptyList<String>(), target.calls)
        assertEquals("the launcher keeps its values", 2, settings.wifiDirectBand)
        target.exitTeardownOwed = false
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertEquals(listOf("stop", "rearm", "audio"), target.calls)
        assertEquals(0, settings.wifiDirectBand)

        // A teardown that stops the launcher leaves nothing to rearm.
        target.calls.clear()
        target.exitTeardownOwed = true
        switcher.switchTo("p", Cause.CONNECT)
        target.exitTeardownOwed = false
        target.launcherStarted = false
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertFalse(target.calls.toString(), "rearm" in target.calls)
        assertEquals(2, settings.wifiDirectBand)
        switcher.close()
    }

    @Test fun `a switch says when the screen must be built again`() {
        profile("hud_mirroring" to true)
        val switcher = SettingsProfileSwitcher(context, target) { settings }
        assertFalse(switcher.screenChanged)
        switcher.switchTo("p", Cause.PICK)
        assertTrue(switcher.screenChanged)
        switcher.close()
    }

    @Test fun `a switch asks for wireless CarPlay when its keys change`() {
        profile("carplay-wireless-link" to 1)
        switch(Cause.PICK)
        assertEquals(listOf("carplay USER link=true", "audio"), target.calls)
        target.calls.clear()
        switch(Cause.CONNECT, to = null)
        assertEquals(listOf("carplay SEARCH link=true", "audio"), target.calls)
        target.calls.clear()
        settings.profileStore!!.update { it.delete("p") }
        profile("show-home-clock" to true)
        switch()
        assertEquals(listOf("audio"), target.calls)
    }
}
