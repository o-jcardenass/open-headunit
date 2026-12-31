package com.andrerinas.openheadunit.utils

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.connection.wifi.direct.WifiDirectManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [30])
@ConscryptMode(ConscryptMode.Mode.OFF)
class SettingsProfileStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val base = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)
    private val store = SettingsProfileStore(context, base)
    private val settings = Settings(context)

    private fun use(id: String?) = store.update {
        val list = it.profiles.ifEmpty { listOf(SettingsProfile("m", "Motorcycle"), SettingsProfile("c", "Car")) }
        SettingsProfiles(list, id, id)
    }
    private fun entries(id: String = "m") = store.read().profiles.first { it.id == id }.values

    @Test fun `without a profile every typed read and write is the base file's own`() {
        settings.fpsLimit = 30
        settings.videoCodec = "H.265"
        settings.hotspotSsid = "Car"
        assertEquals(mapOf("fps-limit" to 30, "video-codec" to "H.265", "hotspot-ssid" to "Car"), base.all)
        assertEquals(emptyMap<String, Any>(), context.getSharedPreferences("settings_profiles", 0).all)
        SettingsBackupManager.backupKeys.forEach { (key, type) ->
            val prefs = store.preferences()
            when (type) {
                SettingsBackupManager.ValueType.BOOLEAN -> prefs.edit().putBoolean(key, true).commit()
                SettingsBackupManager.ValueType.INT -> prefs.edit().putInt(key, 7).commit()
                SettingsBackupManager.ValueType.LONG -> prefs.edit().putLong(key, 7L).commit()
                SettingsBackupManager.ValueType.STRING -> prefs.edit().putString(key, "v").commit()
                SettingsBackupManager.ValueType.STRING_SET -> prefs.edit().putStringSet(key, mutableSetOf("v")).commit()
            }
        }
        assertEquals(SettingsBackupManager.backupKeys.keys, base.all.keys)
        assertEquals(base.all, store.preferences().all)
    }

    @Test fun `a new profile reads as the base`() {
        settings.fpsLimit = 30
        use("m")
        assertEquals(30, settings.fpsLimit)
        assertEquals(base.all, store.preferences().all)
    }

    @Test fun `a change under a profile leaves the base alone`() {
        settings.fpsLimit = 30
        val before = base.all.toMap()
        use("m")
        settings.fpsLimit = 60
        settings.wifiConnectionMode = WifiLauncherMode.MANUAL
        assertEquals(before, base.all)
        assertEquals(WifiLauncherMode.MANUAL, settings.wifiConnectionMode)
        assertEquals(60, Settings(context).fpsLimit)
        use(null)
        assertEquals(30, settings.fpsLimit)
        assertEquals(WifiLauncherMode.NATIVE, settings.wifiConnectionMode)
    }

    @Test fun `every profile key round trips under a profile and leaves the base empty`() {
        use("m")
        val prefs = store.preferences()
        val keys = SettingsBackupManager.backupKeys.filterKeys(SettingsProfilePolicy::holds)
        val editor = prefs.edit()
        val want = keys.mapValues { (key, type) ->
            when (type) {
                SettingsBackupManager.ValueType.BOOLEAN -> true.also { editor.putBoolean(key, it) }
                SettingsBackupManager.ValueType.INT -> 7.also { editor.putInt(key, it) }
                SettingsBackupManager.ValueType.LONG -> 7L.also { editor.putLong(key, it) }
                SettingsBackupManager.ValueType.STRING -> "v".also { editor.putString(key, it) }
                SettingsBackupManager.ValueType.STRING_SET -> setOf("v").also { editor.putStringSet(key, it.toMutableSet()) }
            }
        }
        editor.commit()
        assertEquals(emptyMap<String, Any>(), base.all)
        // A second store parses the JSON again, as the next process start does.
        assertEquals(want, SettingsProfileStore(context, base).preferences().all)
    }

    @Test fun `a value equal to the base leaves no entry`() {
        settings.fpsLimit = 30
        use("m")
        settings.fpsLimit = 60
        settings.fpsLimit = 30
        assertEquals(emptyMap<String, Any?>(), entries())
    }

    @Test fun `an untouched key follows the base`() {
        use("m")
        settings.fpsLimit = 45
        use(null)
        settings.fpsLimit = 30
        settings.videoCodec = "H.264"
        use("m")
        assertEquals(45, settings.fpsLimit)
        assertEquals("H.264", settings.videoCodec)
    }

    @Test fun `outside keys write the base under a profile`() {
        use("m")
        settings.connectionModes = setOf(Settings.ConnectionMode.WIFI)
        assertTrue(base.contains("connection-modes"))
        assertEquals(emptyMap<String, Any?>(), entries())
    }

    @Test fun `a credential pair is never split`() {
        settings.hotspotSsid = "Car"
        settings.hotspotPassword = "car-secret"
        settings.wifiDirectGroupIdentity = StoredP2pIdentity("DIRECT-aa", "base-pass")
        use("m")
        settings.hotspotSsid = "Moto"
        assertEquals("car-secret", entries()["hotspot-password"])
        settings.hotspotPassword = "moto-secret"
        settings.hotspotSsid = "Car"
        assertEquals(setOf("hotspot-ssid", "hotspot-password"), entries().keys)
        settings.hotspotPassword = "car-secret"
        assertEquals(emptyMap<String, Any?>(), entries())
        settings.wifiDirectGroupIdentity = StoredP2pIdentity("DIRECT-bb", "own-pass")
        assertEquals(SettingsProfilePolicy.wifiDirectPair, entries().keys)
        settings.wifiDirectGroupIdentity = null
        assertEquals(emptyMap<String, Any?>(), entries())
        assertEquals(StoredP2pIdentity("DIRECT-aa", "base-pass"), settings.wifiDirectGroupIdentity)

        // A base with no password: the name still takes its own "unset" password with it.
        base.edit().remove("hotspot-password").commit()
        settings.hotspotSsid = "Moto"
        assertEquals(setOf("hotspot-ssid", "hotspot-password"), entries().keys)
        use(null)
        settings.hotspotPassword = "later-secret"
        use("m")
        assertEquals("Moto", settings.hotspotSsid)
        assertEquals("", settings.hotspotPassword)
        settings.hotspotSsid = "Moto 2"
        assertEquals(null, entries()["hotspot-password"])
    }

    @Test fun `the pair that chooseNativeGroupIdentity draws under a profile goes to the base`() {
        use("m")
        val drawn = chooseIdentity()
        assertEquals(drawn, base.getString("wifi-direct-group-name", null))
        assertEquals(emptyMap<String, Any?>(), entries())
        use("c")
        assertEquals("one pair for every profile that holds none", drawn, chooseIdentity())
        settings.wifiDirectGroupIdentity = StoredP2pIdentity("DIRECT-bb-own", "own-pass-1")
        assertEquals("DIRECT-bb-own", chooseIdentity())
        assertEquals(drawn, base.getString("wifi-direct-group-name", null))
    }

    @Test fun `a getter migration under a profile goes to the base`() {
        base.edit().putBoolean("native-aa-wireless", true).putBoolean("p2p-legacy-5ghz", true).commit()
        use("m")
        assertEquals(WifiLauncherMode.NATIVE, settings.wifiConnectionMode)
        assertEquals(1, settings.wifiDirectBand)
        assertEquals(3, base.getInt("wifi-connection-mode", -1))
        assertEquals(emptyMap<String, Any?>(), entries())
    }

    @Test fun `a switch and a profile write tell the listeners the changed keys`() {
        use("m")
        settings.fpsLimit = 45
        val seen = mutableListOf<String?>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> seen += key }
        store.preferences().registerOnSharedPreferenceChangeListener(listener)
        settings.videoCodec = "H.265"
        assertEquals(listOf<String?>("video-codec"), seen)
        seen.clear()
        use(null)
        assertEquals(setOf<String?>("video-codec", "fps-limit"), seen.toSet())
        seen.clear()
        use("c")
        assertEquals("two empty selections differ in nothing", emptyList<String?>(), seen)
    }

    @Test fun `two profiles never share a name`() {
        settings.addProfiles(listOf(SettingsProfile("a", "Car"), SettingsProfile("b", " car "), SettingsProfile("a", "Car 2")))
        val list = store.read().profiles
        assertEquals(listOf("Car", "car 2", "Car 2 2"), list.map { it.name })
        assertEquals("a taken id gets a new one", 3, list.map { it.id }.toSet().size)
        store.update { it.rename("b", "CAR").rename("a", "Car") }
        assertEquals(listOf("Car", "CAR 2", "Car 2 2"), store.read().profiles.map { it.name })
        store.update { it.rename("a", "  ") }
        assertEquals("Car", store.read().profiles[0].name)
        store.update { it.move("b", 0) }
        assertEquals("b", store.read().profiles[0].id)
        store.update { SettingsProfiles(it.profiles, "b", "b").delete("b") }
        assertEquals(SettingsProfiles(store.read().profiles), store.read())
        assertEquals(2, store.read().profiles.size)
    }

    @Test fun `an old mode key does not migrate over an added profile`() {
        base.edit().putBoolean("native-aa-wireless", true).commit()
        settings.addProfiles(listOf(SettingsProfile("h", "Helper", mapOf("wifi-connection-mode" to 2))))
        store.update { it.copy(active = "h", wirelessActive = "h") }
        assertEquals(WifiLauncherMode.HELPER, settings.wifiConnectionMode)
        assertEquals(3, base.getInt("wifi-connection-mode", -1))
    }

    @Test fun `a listener hears a write of another thread on the main thread`() {
        use("m")
        val seen = mutableListOf<Pair<String?, Thread>>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> seen += key to Thread.currentThread() }
        store.preferences().registerOnSharedPreferenceChangeListener(listener)
        kotlin.concurrent.thread { settings.videoCodec = "H.265" }.join()
        assertEquals(emptyList<Pair<String?, Thread>>(), seen)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf<Pair<String?, Thread>>("video-codec" to Looper.getMainLooper().thread), seen)
        store.preferences().unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun chooseIdentity(): String {
        val app = mock(App::class.java)
        val component = mock(AppComponent::class.java)
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        `when`(component.settings).thenReturn(settings)
        val wrapped = mock(Context::class.java)
        `when`(wrapped.applicationContext).thenReturn(app)
        `when`(wrapped.contentResolver).thenReturn(context.contentResolver)
        `when`(wrapped.getSystemService(Context.WIFI_P2P_SERVICE)).thenReturn(mock(WifiP2pManager::class.java))
        val manager = WifiDirectManager(wrapped)
        val named = WifiDirectManager::class.java.getDeclaredMethod("chooseNativeGroupIdentity")
            .apply { isAccessible = true }.invoke(manager)!!
        return named.javaClass.getMethod("getNetworkName").invoke(named) as String
    }

    @Test fun `a user write while the wireless owner lags follows the active profile`() {
        settings.hotspotSsid = "Car"
        settings.hotspotPassword = "car-secret"
        use("m")
        settings.hotspotSsid = "Moto"
        settings.hotspotPassword = "moto-secret"
        val held = entries()

        // The switch to the base moved the other settings and holds the wireless ones.
        store.update { it.copy(active = null) }
        settings.hotspotSsid = "Typed"
        assertEquals("Typed", base.getString("hotspot-ssid", null))
        assertEquals(held, entries())
        assertEquals("a read still follows the owner", "Moto", settings.hotspotSsid)

        store.update { it.copy(active = "c") }
        val seen = mutableListOf<String?>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> seen += key }
        store.preferences().registerOnSharedPreferenceChangeListener(listener)
        settings.hotspotPassword = "other-secret"
        assertEquals(mapOf("hotspot-ssid" to "Typed", "hotspot-password" to "other-secret"), entries("c"))
        assertEquals(held, entries())
        assertEquals("the value in effect did not change", emptyList<String?>(), seen)
        settings.hotspotPassword = "car-secret"
        assertEquals(emptyMap<String, Any?>(), entries("c"))
        store.preferences().unregisterOnSharedPreferenceChangeListener(listener)

        // A write of the app follows the profile in effect.
        store.preferences(appWrite = true).edit().putString("hotspot-ssid", "Drawn").commit()
        assertEquals("Drawn", entries()["hotspot-ssid"])
    }
}
