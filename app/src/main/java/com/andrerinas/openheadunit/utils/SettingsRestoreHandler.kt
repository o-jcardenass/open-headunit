package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.WirelessRearmPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelaySession
import com.andrerinas.openheadunit.main.QuickSettingsFragment
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Cause
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Phase
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Restart
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.WirelessStep

/** Applies restored preferences independently of the screen that imported them. */
object SettingsRestoreHandler {
    data class Snapshot(
        val wireless: WirelessRearmPolicy.Config,
        val appearance: Appearance
    )

    data class Appearance(
        val appLanguage: String,
        val uiScaleSettingsPercent: Int,
        val appTheme: Settings.AppTheme,
        val useExtremeDarkMode: Boolean,
        val useGradientBackground: Boolean,
        val screenOrientation: Settings.ScreenOrientation,
        val hudMirroring: Boolean
    )

    fun capture(context: Context, settings: Settings): Snapshot = Snapshot(
        WirelessRearmPolicy.capture(settings, Esp32RelaySession.hasSavedEsp32Relay(context)),
        appearance(settings)
    )

    private fun appearance(settings: Settings) = Appearance(
        settings.appLanguage,
        settings.uiScaleSettingsPercent,
        settings.appTheme,
        settings.useExtremeDarkMode,
        settings.useGradientBackground,
        settings.screenOrientation,
        settings.hudMirroring
    )

    fun requiresRecreation(before: Snapshot, settings: Settings): Boolean =
        before.appearance != appearance(settings)

    /**
     * @param held the wireless values did not move, so ask again.
     * @param restart [Restart.AT_SSL] is still owed; [Restart.NOW] was done here.
     */
    data class ProfileSwitch(
        val recreate: Boolean = false,
        val held: Boolean = false,
        val restart: Restart = Restart.NONE,
        val freshRoute: Boolean = false,
    )

    /**
     * Moves the active profile to [profileId] (null is the base) and applies what changed, in one
     * main-thread turn. The wireless gate comes first, and the rearm comes before the restart.
     * [first] is false when a held part is asked again.
     */
    @MainThread
    fun applyProfileSwitch(
        context: Context,
        settings: Settings,
        profileId: String?,
        cause: Cause,
        target: ProfileSwitchTarget,
        first: Boolean = true,
    ): ProfileSwitch {
        val store = settings.profileStore ?: return ProfileSwitch()
        val state = store.read()
        val want = profileId?.takeIf { id -> state.profiles.any { it.id == id } }
        val wireless = store.changedKeys(state, state.copy(active = want, wirelessActive = want))
            .filter { it in SettingsProfilePolicy.wirelessKeys }.toSet()
        val phase = target.phase
        var step: WirelessStep? = null
        var refusal: BringUpRefusal? = null
        if (wireless.isNotEmpty()) {
            if (first && cause.byHand) target.liftStops()
            val wanted = state.copy(active = want, wirelessActive = want)
            val mode = WifiLauncherMode.byIdOrDefault(
                store.valueUnder(wanted, "wifi-connection-mode") as? Int ?: WifiLauncherMode.DEFAULT.id
            )
            refusal = target.bringUpRefusal(mode)
            // Only a fresh pick by hand may bring back what a user exit or a service stop takes down.
            // A launcher that the exit keeps must still follow, once the teardown cannot stop it.
            val stoodDown = phase == Phase.NONE && target.stoodDown && !(first && cause.byHand)
            step = when {
                stoodDown && !target.launcherStarted -> WirelessStep.MOVE
                stoodDown && target.exitTeardownOwed -> WirelessStep.HOLD
                else -> SettingsProfilePolicy.wirelessStep(
                    connecting = phase == Phase.CONNECTING || phase == Phase.CONNECTED ||
                        phase == Phase.NONE && target.attemptInFlight,
                    startsNothing = mode == WifiLauncherMode.MANUAL || !settings.showsWifi(),
                    wirelessSessionLive = phase == Phase.LIVE && target.wirelessSession,
                    launcherStarted = target.launcherStarted,
                    refusal = refusal,
                )
            }
        }
        val held = step == WirelessStep.HOLD
        val moved = !held && wireless.isNotEmpty()
        val after = state.copy(active = want, wirelessActive = if (held) state.wirelessActive else want)
        val changed = store.changedKeys(state, after)
        val appearanceBefore = appearance(settings)
        store.update { it.copy(active = want, wirelessActive = if (held) it.wirelessActive else want) }

        if (changed.isNotEmpty()) {
            AppThemeManager.reapply(context, settings)
            context.sendBroadcast(Intent(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE).setPackage(context.packageName))
            target.updateFloatingButton()
        }
        if (CARPLAY_KEYS.any { it in changed }) {
            target.startCarPlayWireless(
                if (cause.byHand) StartTrigger.USER else StartTrigger.SEARCH, "carplay-wireless-link" in changed
            )
        }
        if (moved) askToForget(context, settings, wireless)
        // The rearm and the restart are one turn: a rearm alone ends the session as a lost link.
        return target.holdSessionEnd {
            when (step) {
                WirelessStep.REARM -> { target.stopWireless(); target.rearmWireless() }
                WirelessStep.OWE -> target.rearmWireless()
                WirelessStep.STOP -> target.stopWireless()
                WirelessStep.MOVE -> if (refusal == BringUpRefusal.SETTINGS_SCREEN) target.holdRearmForSettings()
                WirelessStep.HOLD, null -> {}
            }

            val wirelessRestarts =
                SettingsProfilePolicy.wirelessRestarts(moved, target.wirelessSession, target.launcherStarted)
            val sessionChanged = SettingsProfilePolicy.sessionKeyChanged(
                changed, "vehicle-type" in changed && CarLink.sessionNeedsRestart(context, settings)
            )
            val restart = SettingsProfilePolicy.restart(sessionChanged, wirelessRestarts, phase)
            if (restart == Restart.NONE && changed.isNotEmpty()) {
                if ("view-mode" in changed) {
                    LocalBroadcastManager.getInstance(context).sendBroadcast(
                        Intent(QuickSettingsFragment.ACTION_SETTINGS_CHANGED)
                            .putExtra(QuickSettingsFragment.EXTRA_NEEDS_VIEW_RECREATE, true)
                    )
                }
                if (!sessionChanged) target.applyAudio()
            }
            if (restart == Restart.NOW) target.restartSession(wirelessRestarts)
            ProfileSwitch(appearanceBefore != appearance(settings), held, restart, wirelessRestarts)
        }
    }

    /**
     * The pick at service start, before anything is built: it moves both owners and applies what
     * needs no service. It never stops, arms or restarts.
     */
    @MainThread
    fun applyStartPick(context: Context, settings: Settings, profileId: String?) {
        val store = settings.profileStore ?: return
        val state = store.read()
        val after = state.copy(active = profileId, wirelessActive = profileId)
        val changed = store.changedKeys(state, after)
        store.update { it.copy(active = profileId, wirelessActive = profileId) }
        if (changed.isEmpty()) return
        AppThemeManager.reapply(context, settings)
        context.sendBroadcast(Intent(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE).setPackage(context.packageName))
        askToForget(context, settings, changed.filter { it in SettingsProfilePolicy.wirelessKeys }.toSet())
    }

    private fun askToForget(context: Context, settings: Settings, wireless: Set<String>) {
        val endpointStored = settings.wifiDirectAdvertisedEndpoint != null || settings.softApAdvertisedEndpoint != null
        if (SettingsProfilePolicy.asksToForget(wireless, endpointStored)) {
            ConnectionIssues.raiseOnce(context, ConnectionIssue.PHONE_HOLDS_STALE_ENDPOINT)
        }
    }

    private val CARPLAY_KEYS = listOf("carplay-native-enabled", "carplay-wireless-link")

    /** Returns whether the settings screen needs recreating; navigation belongs to the caller. */
    @MainThread
    fun apply(context: Context, settings: Settings, before: Snapshot, changedKeys: Set<String>): Boolean {
        val recreate = requiresRecreation(before, settings)
        val after = WirelessRearmPolicy.capture(settings, Esp32RelaySession.hasSavedEsp32Relay(context))
        if (WirelessRearmPolicy.requiresRearm(before.wireless, after)) {
            AapService.applyWirelessSettings(context,
                startWireless = settings.wifiConnectionMode != WifiLauncherMode.MANUAL && settings.showsWifi())
        }
        context.sendBroadcast(Intent(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE).setPackage(context.packageName))
        if (SettingsBackupManager.requiresProjectionRestart(changedKeys) && App.provide(context).commManager.isConnected) {
            ToastUtils.showToast(context, context.getString(R.string.stopping_service), Toast.LENGTH_SHORT, force = true)
            ContextCompat.startForegroundService(context,
                Intent(context, AapService::class.java).setAction(AapService.ACTION_STOP_SERVICE))
        }
        val linkChanged = changedKeys.any { it == "carplay-wireless-link" || it.startsWith("carplay-network-") }
        AapService.instance?.startCarPlayWireless(StartTrigger.USER, linkChanged)
        AppThemeManager.reapply(context, settings)
        return recreate
    }
}
