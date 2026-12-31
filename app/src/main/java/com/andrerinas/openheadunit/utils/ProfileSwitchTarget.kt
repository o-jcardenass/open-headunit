package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode

/** What a profile switch reads from and asks of the running service. All on the main thread. */
interface ProfileSwitchTarget {
    val phase: SettingsProfilePolicy.Phase
    /** The session is over a wireless network: not USB, not Self Mode. */
    val wirelessSession: Boolean
    val attemptInFlight: Boolean
    val carPlayLive: Boolean
    val launcherStarted: Boolean
    /** The settings screen is in front, or holds unsaved values. */
    val settingsScreenHolds: Boolean
    /** The user ended the session, or the service stops. */
    val stoodDown: Boolean
    /** The cleanup of a user exit, or the end of the service, can still stop the launcher. */
    val exitTeardownOwed: Boolean

    val bluetoothOn: Boolean
    /** Null where the platform or a missing permission hides it. */
    fun linkState(mac: String): Boolean?

    fun bringUpRefusal(mode: WifiLauncherMode): BringUpRefusal?
    /** A pick by hand lifts the stop from the status pill and the boot-loop pause. */
    fun liftStops()
    fun stopWireless()
    fun rearmWireless()
    /** Runs [turn] with the session's own end held back, so a restart in it names that end. */
    fun <T> holdSessionEnd(turn: () -> T): T
    fun restartSession(freshRoute: Boolean)
    fun holdRearmForSettings()
    fun applyAudio()
    fun updateFloatingButton()
    fun startCarPlayWireless(trigger: StartTrigger, linkChanged: Boolean)
}
