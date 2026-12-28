package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Esp32AdvertisedNameTest {
    private fun field(type: Int, text: String) =
        byteArrayOf((text.length + 1).toByte(), type.toByte()) + text.toByteArray()

    @Test
    fun theCompleteNameWinsOverTheShortOne() {
        val record = byteArrayOf(2, 1, 6) + field(0x08, "Open") + field(0x09, "OpenHU-BT-Relay-Setup")
        assertEquals("OpenHU-BT-Relay-Setup", Esp32AdvertisedName.parse(record.copyOf(62)))
    }

    @Test
    fun theShortNameServesWhenThereIsNoCompleteOne() {
        assertEquals("Open", Esp32AdvertisedName.parse(field(0x08, "Open")))
    }

    @Test
    fun aTruncatedOrEmptyRecordHasNoName() {
        assertNull(Esp32AdvertisedName.parse(byteArrayOf(30, 9, 'O'.code.toByte())))
        assertNull(Esp32AdvertisedName.parse(ByteArray(62)))
        assertNull(Esp32AdvertisedName.parse(null))
    }
}
