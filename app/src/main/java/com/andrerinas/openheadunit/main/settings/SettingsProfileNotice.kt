package com.andrerinas.openheadunit.main.settings

import com.andrerinas.openheadunit.utils.SettingsProfiles

/** What the settings header says about the profile in use. */
object SettingsProfileNotice {
    /** Null on the base, which gets no header. */
    fun activeName(state: SettingsProfiles): String? = state.profiles.firstOrNull { it.id == state.active }?.name
}
