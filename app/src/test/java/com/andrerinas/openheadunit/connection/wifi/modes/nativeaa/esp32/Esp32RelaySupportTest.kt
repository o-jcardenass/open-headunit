package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The store and the session's answer on a unit below 23. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [23])
class Esp32RelaySupportTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun theStoreHasNoLinkUntilOneIsWritten() {
        val store = Esp32RelayStore(context)
        assertNull(store.storedLink)
        assertEquals(Esp32LinkPolicy.Link.LE, store.link)
        store.link = Esp32LinkPolicy.Link.SPP_OPEN
        assertEquals(Esp32LinkPolicy.Link.SPP_OPEN, Esp32RelayStore(context).storedLink)
        store.clear()
        assertEquals(Esp32LinkPolicy.Link.SPP_OPEN, store.link)
    }

    @Test
    @Config(sdk = [23])
    fun theDefaultIsSupportedAt23() {
        assertTrue(Esp32RelaySession.isSupported(context))
    }

    @Test
    fun eachStoredLinkBuildsItsOwnClient() {
        assertTrue(Esp32RelayTransports.create(context, Esp32LinkPolicy.Link.LE) is Esp32RelayClient)
        assertTrue(Esp32RelayTransports.create(context, Esp32LinkPolicy.Link.SPP) is Esp32RelaySppClient)
        assertFalse(Esp32RelayTransports.create(context, Esp32LinkPolicy.Link.SPP_OPEN) is Esp32RelayClient)
    }
}
