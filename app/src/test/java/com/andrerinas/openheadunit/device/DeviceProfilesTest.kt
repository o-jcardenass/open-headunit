package com.andrerinas.openheadunit.device

import android.content.Context
import android.content.SharedPreferences
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class DeviceProfilesTest {
    @Test
    fun `workarounds default to disabled and unknown model runs nothing`() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)
        assertEquals("none", DeviceProfiles.selected(settings).id)
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.modelKey = "adayo_haval"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.modelKey = "unknown-model"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
    }

    @Test
    fun `legacy Adayo preferences remain readable and independently switchable`() {
        val store = mutableMapOf<String, Any>(
            "device-specific-head-unit-model" to "adayo_haval",
            "device-specific-pause-projection-on-reverse" to true
        )
        val settings = settings(store)
        val profile = DeviceProfiles.selected(settings)
        val hack = profile.hacks.single()
        assertEquals("adayo_haval", profile.id)
        assertTrue(settings.isEnabled(hack))
        assertEquals(DeviceHackScope.PROJECTION_SESSION, DeviceProfiles.enabledHacks(mock(), settings).single().scope)
        assertEquals(listOf(hack.id), DeviceProfiles.enabledHacks(mock(), settings).map { it.id })
        settings.modelKey = "none"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.modelKey = "adayo_haval"
        assertTrue(settings.isEnabled(hack))
        settings.setEnabled(hack, false)
        assertFalse(store["device-specific-pause-projection-on-reverse"] as Boolean)
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
    }

    @Test
    fun `Lynk and Co wifi fix is off by default and does not wait for a projection`() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)
        settings.modelKey = "lynk_co"
        val profile = DeviceProfiles.selected(settings)
        assertEquals("lynk_co", profile.id)
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())

        val hack = profile.hacks.single()
        assertEquals("lynk_co.wifi_ipcp_service", hack.id)
        assertTrue(hack.isAvailable())
        settings.setEnabled(hack, true)
        val spec = DeviceProfiles.enabledHacks(mock(), settings).single()
        assertEquals(DeviceHackScope.SERVICE, spec.scope)
        assertTrue(store["device-specific-lynk-co-wifi-ipcp"] as Boolean)
    }

    @Test
    fun `HCN keep-alive follows the device owner state and not a preference`() {
        val store = mutableMapOf<String, Any>("device-specific-hcn-keep-alive" to true)
        val settings = settings(store)
        settings.modelKey = "hcn"
        val hack = DeviceProfiles.selected(settings).hacks.single()
        assertEquals("hcn.keep_alive", hack.id)
        assertEquals(DeviceHackScope.SERVICE, hack.scope)
        assertTrue(hack.externalState != null)
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, hack))
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
    }

    @Test
    fun `external state wins over the preference in both directions`() {
        val settings = settings(mutableMapOf())
        val on = hackWith(externalState = { true })
        val off = hackWith(externalState = { false })
        val plain = hackWith(externalState = null)
        assertTrue(DeviceProfiles.isEnabled(mock(), settings, on))
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, off))
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, plain))
        settings.setEnabled(plain, true)
        assertTrue(DeviceProfiles.isEnabled(mock(), settings, plain))
        settings.setEnabled(off, true)
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, off))
    }

    private fun hackWith(externalState: ((Context) -> Boolean)?) = DeviceHackDefinition(
        id = "t", titleResId = 0, descriptionResId = 0, preferenceKey = "t-pref",
        checkingResId = 0, unavailableResId = 0, isAvailable = { true },
        scope = DeviceHackScope.SERVICE, externalState = externalState,
        create = { _, _ -> throw UnsupportedOperationException() }
    )

    @Test
    fun `registry has unique stable model hack and preference identifiers`() {
        val profiles = DeviceProfiles.all
        assertEquals(profiles.size, profiles.map { it.id }.distinct().size)
        val hacks = profiles.flatMap { it.hacks }
        assertEquals(hacks.size, hacks.map { it.id }.distinct().size)
        assertEquals(hacks.size, hacks.map { it.preferenceKey }.distinct().size)
    }

    private fun settings(store: MutableMap<String, Any>): DeviceSpecificHeadUnitSettings {
        val preferences = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()
        whenever(preferences.getString(any(), anyOrNull())).thenAnswer {
            store[it.arguments[0]] as String? ?: it.arguments[1]
        }
        whenever(preferences.getBoolean(any(), any())).thenAnswer {
            store[it.arguments[0]] as Boolean? ?: it.arguments[1]
        }
        whenever(preferences.edit()).thenReturn(editor)
        whenever(editor.putString(any(), any())).thenAnswer {
            store[it.arguments[0] as String] = it.arguments[1] as String
            editor
        }
        whenever(editor.putBoolean(any(), any())).thenAnswer {
            store[it.arguments[0] as String] = it.arguments[1] as Boolean
            editor
        }
        val context = mock<Context>()
        whenever(context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE))
            .thenReturn(preferences)
        return DeviceSpecificHeadUnitSettings(context)
    }
}
