package com.andrerinas.openheadunit.main

import android.Manifest
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.automation.AutomationCommandPolicy
import com.andrerinas.openheadunit.automation.AutomationEffectRunner
import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelayStore
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SettingsProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

/** A rotation or theme change rebuilds settings on the real activity; the open screens must survive. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsRebuildTest {

    // App.onCreate needs a native library directory the JVM lacks, so attach one without it.
    @Before fun installApp() {
        val base = RuntimeEnvironment.getApplication().baseContext
        val app = Instrumentation.newApplication(App::class.java, base)
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(base, "mPackageInfo"), "mApplication", app)
        WifiScanControl.initialize(app)
    }

    private fun open(destination: Int = 0): ActivityController<SettingsActivity> {
        val intent = Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
        if (destination != 0) intent.putExtra(SettingsActivity.EXTRA_DESTINATION, destination)
        return Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().also { idle() }
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun host(c: ActivityController<SettingsActivity>) =
        c.get().supportFragmentManager.findFragmentById(R.id.settings_nav_host) as NavHostFragment

    private fun nav(c: ActivityController<SettingsActivity>): NavController = host(c).navController

    private fun rebuild(c: ActivityController<SettingsActivity>) {
        c.recreate()
        idle()
    }

    private fun screen(c: ActivityController<SettingsActivity>) =
        host(c).childFragmentManager.fragments.single()

    private fun field(target: Any, name: String) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }

    @Test fun `a rebuild keeps the sub-screen, its arguments, its state and its parent`() {
        val c = open(R.id.performanceOverlaySettingsFragment)
        screen(c).let { field(it, "pendingShow").setBoolean(it, true) }
        nav(c).navigate(R.id.overlayPositionFragment, Bundle().apply {
            putString(OverlayPositionFragment.ARG_ORDER, "CPU,FPS")
        })
        idle()
        screen(c).let { field(it, "pendingX").setInt(it, 37) }

        rebuild(c)
        rebuild(c)

        assertEquals(R.id.overlayPositionFragment, nav(c).currentDestination?.id)
        val position = screen(c)
        assertEquals("CPU,FPS", position.arguments?.getString(OverlayPositionFragment.ARG_ORDER))
        assertEquals(37, field(position, "pendingX").getInt(position))

        assertTrue(nav(c).navigateUp())
        idle()
        assertEquals(R.id.performanceOverlaySettingsFragment, nav(c).currentDestination?.id)
        val parent = screen(c)
        assertTrue(field(parent, "pendingShow").getBoolean(parent))
    }

    @Test fun `after a rebuild the settings list is still the root`() {
        val c = open(R.id.darkModeFragment)
        rebuild(c)
        assertEquals(R.id.darkModeFragment, nav(c).currentDestination?.id)
        assertTrue(nav(c).navigateUp())
        idle()
        rebuild(c)

        // The requested screen was left, so the intent extra must not open it again.
        assertEquals(R.id.settingsFragment, nav(c).currentDestination?.id)
        assertEquals(R.id.settingsFragment, nav(c).graph.startDestination)
        assertFalse(nav(c).navigateUp())
        assertFalse(c.get().isFinishing)
        c.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertTrue(c.get().isFinishing)
    }

    private fun answer(button: Int) {
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(button).performClick()
        idle()
    }

    private fun edited(c: ActivityController<SettingsActivity>): SettingsFragment {
        val list = screen(c) as SettingsFragment
        val fps = App.provide(c.get()).settings.fpsLimit
        ReflectionHelpers.setField(
            ReflectionHelpers.getField<Any>(list, "pending"), "fpsLimit", if (fps == 30) 60 else 30
        )
        ReflectionHelpers.callInstanceMethod<Unit>(list, "checkChanges")
        assertTrue(list.holdsUnsavedSettings)
        return list
    }

    @Test fun `discard before the profiles leaves no unsaved change, and cancel keeps it`() {
        val c = open()
        val list = edited(c)

        ReflectionHelpers.callInstanceMethod<Unit>(list, "openProfiles")
        idle()
        answer(DialogInterface.BUTTON_NEUTRAL)
        assertTrue(list.holdsUnsavedSettings)

        ReflectionHelpers.callInstanceMethod<Unit>(list, "openProfiles")
        idle()
        answer(DialogInterface.BUTTON_NEGATIVE)
        assertFalse(list.holdsUnsavedSettings)
    }

    @Test fun `discard before a page that saves at once leaves no unsaved change`() {
        val c = open()
        val list = edited(c)
        var opened = false

        ReflectionHelpers.callInstanceMethod<Unit>(
            list, "confirmDiscardThen", ReflectionHelpers.ClassParameter.from(Function0::class.java, { opened = true })
        )
        idle()
        answer(DialogInterface.BUTTON_POSITIVE)
        assertTrue(opened)
        assertFalse(list.holdsUnsavedSettings)
    }

    @Test fun `a command with no service puts no value of an open list in the profile`() {
        val c = open()
        val settings = App.provide(c.get()).settings
        settings.addProfiles(listOf(SettingsProfile("m", "Motorcycle", mapOf("video-codec" to "H.265"))))
        val store = settings.profileStore!!
        fun command(): String {
            val reply = JSONObject()
            AutomationEffectRunner.setProfile(
                c.get(), settings, AutomationCommandPolicy.Effect.SetProfile("Motorcycle", false), reply
            )
            return reply.getString("profile")
        }
        assertEquals("pending", command())

        // Out of sight, the unsaved edit alone holds the switch.
        val list = edited(c)
        c.pause().stop()
        assertFalse(SettingsActivity.isVisible)
        assertEquals("pending", command())
        assertNull(store.read().active)

        c.restart().resume()
        ReflectionHelpers.callInstanceMethod<Unit>(list, "saveSettings")
        idle()
        assertEquals(mapOf<String, Any?>("video-codec" to "H.265"), store.read().profiles.single().values)

        c.pause().stop()
        assertEquals("applied", command())
        assertEquals("m", store.read().active)
    }

    @Test fun `the trigger picker asks for the Bluetooth permission and shows no empty list`() {
        val c = open(R.id.settingsProfilesFragment)
        App.provide(c.get()).settings.addProfiles(listOf(SettingsProfile("m", "Motorcycle")))
        ReflectionHelpers.callInstanceMethod<Unit>(
            screen(c), "showTriggerPicker", ReflectionHelpers.ClassParameter.from(String::class.java, "m")
        )
        idle()

        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT),
            shadowOf(c.get()).lastRequestedPermission?.requestedPermissions?.toList()
        )
        assertNull(ShadowDialog.getLatestDialog())
    }

    @Test fun `the WiFi Direct pair row says what a reset gives under a profile`() {
        val c = open()
        val list = screen(c) as SettingsFragment
        fun note(): String? {
            val items = mutableListOf<SettingItem>()
            ReflectionHelpers.callInstanceMethod<Unit>(
                list, "addWifiDirectIdentityEditRow",
                ReflectionHelpers.ClassParameter.from(MutableList::class.java, items)
            )
            return (items.single() as SettingItem.SettingEntry).descriptionResId?.let(c.get()::getString)
        }
        assertNull(note())

        val settings = App.provide(c.get()).settings
        settings.addProfiles(listOf(SettingsProfile("m", "Motorcycle")))
        settings.profileStore!!.update { it.copy(active = "m", wirelessActive = "m") }
        assertEquals("In a profile, \"Pick new ones for me\" gives back the pair of the base settings.", note())
    }

    private fun leaveAndReturn(c: ActivityController<SettingsActivity>) {
        nav(c).navigate(R.id.micSettingsFragment)
        idle()
        assertTrue(nav(c).navigateUp())
        idle()
    }

    @Test fun `a rebuilt list counts only the edits that it still holds`() {
        val c = open()
        val list = edited(c)
        leaveAndReturn(c)
        assertFalse(list.holdsUnsavedSettings)

        // The relay switch is not part of the reloaded copy, so that edit is still pending.
        ReflectionHelpers.setField(list, "pendingEsp32RelayEnabled", !Esp32RelayStore(c.get()).enabled)
        leaveAndReturn(c)
        assertTrue(list.holdsUnsavedSettings)
    }

    private val basePairs = mapOf<String, Any>(
        "hotspot-ssid" to "Car", "hotspot-password" to "car-secret",
        "wifi-direct-group-name" to "DIRECT-aa", "wifi-direct-group-passphrase" to "base-pass",
        "wifi-direct-identity-user-set" to false,
    )
    private val profilePairs = mapOf<String, Any>(
        "hotspot-ssid" to "Moto", "hotspot-password" to "moto-secret",
        "wifi-direct-group-name" to "DIRECT-mm", "wifi-direct-group-passphrase" to "moto-pass",
        "wifi-direct-identity-user-set" to true,
    )

    /** Types a new hotspot name and a new WiFi Direct pair, saves, and compares with what the screen showed. */
    private fun savedPairsStayWhole(active: String?, wireless: String?) {
        val settings = App.provide(RuntimeEnvironment.getApplication().baseContext.applicationContext).settings
        val base = settings.profileStore!!
        settings.hotspotSsid = "Car"
        settings.hotspotPassword = "car-secret"
        settings.wifiDirectGroupIdentity = StoredP2pIdentity("DIRECT-aa", "base-pass")
        settings.addProfiles(listOf(SettingsProfile("m", "Motorcycle", profilePairs)))
        base.update { it.copy(active = active, wirelessActive = wireless) }
        val onAir = settings.hotspotSsid

        val c = open()
        val list = screen(c) as SettingsFragment
        val pending = ReflectionHelpers.getField<Any>(list, "pending")
        val shownPassword = ReflectionHelpers.getField<String>(pending, "hotspotPassword")
        ReflectionHelpers.setField(pending, "hotspotSsid", "Typed")
        val typed = StoredP2pIdentity("DIRECT-tt", "typed-pass")
        ReflectionHelpers.setField(pending, "wifiDirectGroupIdentity", typed)
        ReflectionHelpers.setField(pending, "wifiDirectIdentityUserSet", true)
        ReflectionHelpers.callInstanceMethod<Unit>(list, "saveSettings")
        idle()

        val file = c.get().getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE).all
        val profile = base.read().profiles.single().values
        fun stored(key: String) = if (active != null && key in profile) profile[key] else file[key]
        assertEquals("Typed", stored("hotspot-ssid"))
        assertEquals(shownPassword, stored("hotspot-password"))
        assertEquals(typed.networkName, stored("wifi-direct-group-name"))
        assertEquals(typed.passphrase, stored("wifi-direct-group-passphrase"))
        assertEquals(true, stored("wifi-direct-identity-user-set"))
        // The service goes on with the owner of the wireless settings.
        assertEquals(onAir, settings.hotspotSsid)
    }

    @Test fun `a save on the base keeps each pair whole while a profile owns the wireless settings`() =
        savedPairsStayWhole(active = null, wireless = "m")

    @Test fun `a save in a profile keeps each pair whole while the base owns the wireless settings`() =
        savedPairsStayWhole(active = "m", wireless = null)
}
