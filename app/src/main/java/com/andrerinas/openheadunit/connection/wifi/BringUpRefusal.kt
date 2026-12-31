package com.andrerinas.openheadunit.connection.wifi

/** Why a wireless bring-up would be turned away now. */
enum class BringUpRefusal {
    BOOT_LOOP,
    WIRED_SESSION,
    WIFI_NOT_CHOSEN,
    SETTINGS_SCREEN,
    USER_STOP,
    SCREEN_DARK,
    ARBITER
}
