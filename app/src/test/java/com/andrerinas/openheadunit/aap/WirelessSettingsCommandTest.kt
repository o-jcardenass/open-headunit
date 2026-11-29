package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.installComponent
import com.andrerinas.openheadunit.setField
import android.os.SystemClock
import androidx.appcompat.app.AppCompatDelegate
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class WirelessSettingsCommandTest {
    private fun serviceWithoutHctOwner(): AapService {
        val service = mock(AapService::class.java, CALLS_REAL_METHODS)
        // Mockito bypasses the Service constructor. Preserve the real lazy-owner state so
        // settings cleanup exercises releaseParkedHct without creating an OEM connection.
        AapService::class.java.setField(service, "hctWppOwnerDelegate", lazy<com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctWppOwner> {
                error("Settings cleanup must not initialize an unused HCT owner")
            })
        return service
    }

    @Test fun `queued wireless refresh preserves the same Save but explicit stop revokes it`() {
        mockStatic(SystemClock::class.java).use {
        mockStatic(AppCompatDelegate::class.java).use {
            for (fromSave in listOf(true, false)) {
                val service = serviceWithoutHctOwner()
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                doReturn(app).`when`(service).applicationContext
                installComponent(app, component)
                val comm = mock(CommManager::class.java, CALLS_REAL_METHODS)
                `when`(component.commManager).thenReturn(comm)
                val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART)
                val state = MutableStateFlow<CommManager.ConnectionState>(saved)
                for ((name, value) in listOf("_connectionState" to state, "transportLifecycleLock" to Any())) {
                    CommManager::class.java.setField(comm, name, value)
                }
                val retry = Job()
                saved.trackSettingsLaunch(retry)
                val wireless = mock(WifiLauncherManager::class.java)
                AapService::class.java.setField(service, "wifiLauncherManager", wireless)
                service.stopWirelessForCommand(fromSettings = fromSave)
                assertSame(saved, state.value)
                assertEquals(fromSave, saved.acceptsSettingsRestart(state.value))
                assertEquals(!fromSave, retry.isCancelled)
                verify(wireless).stop()
                retry.cancel()
            }
        }
        }
    }
    @Test fun `wireless cleanup finishes before Save can publish a replacement Self listener`() {
        mockStatic(SystemClock::class.java).use {
        mockStatic(AppCompatDelegate::class.java).use {
            val service = serviceWithoutHctOwner()
            val app = mock(App::class.java)
            val component = mock(AppComponent::class.java)
            doReturn(app).`when`(service).applicationContext
            installComponent(app, component)
            val comm = mock(CommManager::class.java, CALLS_REAL_METHODS)
            `when`(component.commManager).thenReturn(comm)
            val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART)
            val state = MutableStateFlow<CommManager.ConnectionState>(saved)
            for ((name, value) in listOf("_connectionState" to state, "transportLifecycleLock" to Any())) {
                CommManager::class.java.setField(comm, name, value)
            }
            val manager = mock(WifiLauncherManager::class.java, CALLS_REAL_METHODS)
            val shared = com.andrerinas.openheadunit.connection.wifi.WifiLauncherSharedServices(service)
            WifiLauncherManager::class.java.setField(manager, "sharedServices", shared)
            AapService::class.java.setField(service, "wifiLauncherManager", manager)
            val instance = AapService::class.java.getDeclaredField("instance").apply { isAccessible = true }
            val previous = instance.get(null)
            val serverField = shared.javaClass.getDeclaredField("wirelessServer").apply { isAccessible = true }
            val oldServer = mock(com.andrerinas.openheadunit.connection.wifi.server.WirelessServer::class.java)
            val replacement = mock(com.andrerinas.openheadunit.connection.wifi.server.WirelessServer::class.java)
            serverField.set(shared, oldServer)
            val context = mock(android.content.Context::class.java)
            try {
                instance.set(null, service)
                AapService.applyWirelessSettings(context, startWireless = false)
                verify(oldServer).stopServer()
                assertNull(shared.wirelessServer)
                verify(context, never()).startService(org.mockito.kotlin.any())
                // This is the listener publication performed by the later Self retry. There is
                // no queued service command left to tear it down after this boundary.
                serverField.set(shared, replacement)
                assertTrue(saved.acceptsSettingsRestart(state.value))
                verifyNoInteractions(replacement)
                service.stopWirelessForCommand(fromSettings = false)
                verify(replacement).stopServer()
                assertNull(shared.wirelessServer)
                assertFalse(saved.acceptsSettingsRestart(state.value))
            } finally {
                instance.set(null, previous)
                com.andrerinas.openheadunit.connection.ConnectionStageTracker.clear()
            }
        }
        }
    }

}
