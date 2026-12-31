package com.andrerinas.openheadunit.connection.wifi.modes

import android.app.Application
import android.content.Context
import android.os.PowerManager
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.ConnectionArbiter
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.WirelessSleepHold
import com.andrerinas.openheadunit.utils.ProfileSwitchTarget
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SettingsProfile
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy
import com.andrerinas.openheadunit.utils.SettingsRestoreHandler
import org.mockito.kotlin.whenever
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherStopSequence
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy.CloseReason
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApCredentialsProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.annotation.ConscryptMode

/** Drives the real stop entries: a stop that skips the provider leaks the hotspot reservation. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class WifiLauncherNativeStopTest {

    private val manager = WifiLauncherManager(mock<AapService>())
    private val provider = mock<SoftApCredentialsProvider>()
    private val launcher = WifiLauncherNative(manager, NativeStrategy.HOTSPOT).also {
        set(WifiLauncherNative::class.java, "softApCredentialsProvider", it, provider)
        set(WifiLauncherManager::class.java, "active", manager, it)
    }

    private fun set(type: Class<*>, field: String, target: Any, value: Any) =
        type.getDeclaredField(field).apply { isAccessible = true }.set(target, value)

    @Test
    fun `a before-hotspot-disable stop stops the provider`() = stopsTheProvider(WifiLauncherStopSequence.BEFORE_HOTSPOT_DISABLE)

    @Test
    fun `a last stop stops the provider`() = stopsTheProvider(WifiLauncherStopSequence.LAST)

    @Test
    fun `an any stop stops the provider`() = stopsTheProvider(WifiLauncherStopSequence.ANY)

    private fun stopsTheProvider(seq: WifiLauncherStopSequence) {
        launcher.stop(seq)
        verify(provider).stop(any())
    }

    @Test
    fun `a last stop with no note is a session end`() {
        launcher.stop(WifiLauncherStopSequence.LAST)
        verify(provider).stop(CloseReason.SESSION_END)
    }

    @Test
    fun `a last stop after a user exit note is a user exit`() {
        launcher.noteUserExit()
        launcher.stop(WifiLauncherStopSequence.LAST)
        verify(provider).stop(CloseReason.USER_EXIT)
        verify(provider, never()).stop(CloseReason.SESSION_END)
    }

    @Test
    fun `an any stop with no note is a launcher replaced`() {
        launcher.stop(WifiLauncherStopSequence.ANY)
        verify(provider).stop(CloseReason.LAUNCHER_REPLACED)
    }

    @Test
    fun `the status pill Cancel closes the hotspot as a user exit`() {
        manager.stopForUser()
        verify(provider).stop(CloseReason.USER_EXIT)
    }

    /** The real settings and launcher manager behind a mock service, with the screen as told. */
    private class Rig(screenOn: Boolean) {
        private val application = RuntimeEnvironment.getApplication()
        val settings = Settings(application)
        val service = mock<AapService>()
        val manager = WifiLauncherManager(service)
        var rearms = 0

        init {
            val app = mock<App>()
            val component = mock<AppComponent>()
            App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                .set(app, lazyOf(component))
            whenever(component.settings).thenReturn(settings)
            whenever(component.commManager).thenReturn(mock<CommManager>())
            whenever(service.applicationContext).thenReturn(app)
            val power = mock<PowerManager>()
            whenever(power.isInteractive).thenReturn(screenOn)
            whenever(service.getSystemService(Context.POWER_SERVICE)).thenReturn(power)
        }

        val target = object : ProfileSwitchTarget {
            override val phase = SettingsProfilePolicy.Phase.NONE
            override val wirelessSession = false
            override val attemptInFlight = false
            override val carPlayLive = false
            override val launcherStarted get() = manager.activeIsStarted
            override val settingsScreenHolds = false
            override val stoodDown = false
            override val exitTeardownOwed = false
            override val bluetoothOn = false
            override fun linkState(mac: String): Boolean? = null
            override fun bringUpRefusal(mode: WifiLauncherMode) = manager.bringUpRefusal(mode, userRequested = false)
            override fun liftStops() {}
            override fun stopWireless() = manager.stop()
            override fun rearmWireless() { rearms++; manager.setActiveFromSettings(force = true) }
            override fun restartSession(freshRoute: Boolean) {}
            override fun <T> holdSessionEnd(turn: () -> T): T = turn()
            override fun holdRearmForSettings() {}
            override fun applyAudio() {}
            override fun updateFloatingButton() {}
            override fun startCarPlayWireless(trigger: StartTrigger, linkChanged: Boolean) {}
        }

        /** From the Manual profile back to the base, which is Native AA. */
        fun switchFromManualToNative() {
            settings.addProfiles(listOf(SettingsProfile("m", "Manual", mapOf("wifi-connection-mode" to 0))))
            settings.profileStore!!.update { it.copy(active = "m", wirelessActive = "m") }
            SettingsRestoreHandler.applyProfileSwitch(
                application, settings, null, SettingsProfilePolicy.Cause.CONNECT, target
            )
        }
    }

    @Before
    fun clearHolds() {
        WirelessSleepHold.clear()
        ConnectionArbiter.reset()
    }

    @After
    fun releaseArbiter() {
        ConnectionArbiter.actions = null
        ConnectionArbiter.reset()
        WirelessSleepHold.clear()
    }

    @Test
    fun `a switch in the dark from manual to native arms once at the wake`() {
        val rig = Rig(screenOn = false)
        rig.switchFromManualToNative()

        assertEquals(1, rig.rearms)
        assertFalse(rig.manager.activeIsStarted)
        // What the wake replays: one forced bring-up.
        assertEquals(true, WirelessSleepHold.take())
        assertNull(WirelessSleepHold.take())
    }

    @Test
    fun `a switch refused by another attempt is given back when it ends`() {
        val givenBack = mutableListOf<Boolean>()
        ConnectionArbiter.actions = mock<ConnectionArbiter.Actions>().also {
            whenever(it.giveBack(any(), any())).thenAnswer { call -> givenBack += call.getArgument<Boolean>(0) }
        }
        val claim = ConnectionArbiter.claim(
            ConnectionPriorityPolicy.Tier.USER, ConnectionPriorityPolicy.Owner.MANUAL, "a connect by hand"
        )
        Rig(screenOn = true).switchFromManualToNative()
        assertEquals(emptyList<Boolean>(), givenBack)

        ConnectionArbiter.release(claim, sessionFormed = false)
        assertEquals(listOf(true), givenBack)
    }

    @Test
    fun `asking for a refusal stops and holds nothing`() {
        val rig = Rig(screenOn = false)

        assertEquals(BringUpRefusal.SCREEN_DARK, rig.manager.bringUpRefusal(WifiLauncherMode.NATIVE, false))
        assertNull(WirelessSleepHold.take())
        assertFalse(rig.manager.isActive)
    }
}
