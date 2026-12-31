package com.andrerinas.openheadunit.main.settings

import com.andrerinas.openheadunit.utils.SettingsProfile
import com.andrerinas.openheadunit.utils.SettingsProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsProfileNoticeTest {
    private val profiles = listOf(SettingsProfile("c", "Car"), SettingsProfile("m", "Motorcycle"))

    @Test fun `the header names the active profile`() {
        assertEquals("Motorcycle", SettingsProfileNotice.activeName(SettingsProfiles(profiles, "m", "m")))
        assertNull(SettingsProfileNotice.activeName(SettingsProfiles(profiles)))
        // Held during a connect: the screen edits the profile that the other settings follow.
        assertEquals("Car", SettingsProfileNotice.activeName(SettingsProfiles(profiles, "c", "m")))
    }
}
