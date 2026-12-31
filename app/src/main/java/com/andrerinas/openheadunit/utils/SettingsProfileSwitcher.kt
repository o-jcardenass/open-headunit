package com.andrerinas.openheadunit.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.MainThread
import com.andrerinas.openheadunit.main.SettingsActivity
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.By
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Cause
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Phase
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Restart
import java.util.Locale

/**
 * The only caller that changes the active profile while the service runs. Hears the trigger devices,
 * and keeps what a switch or the 30 minute memory still owes: [recheck] asks again.
 */
class SettingsProfileSwitcher(
    private val context: Context,
    private val target: ProfileSwitchTarget,
    private val settings: () -> Settings,
) {
    enum class Result { APPLIED, PENDING }

    private class Request(val profileId: String?, val cause: Cause, val by: By, var first: Boolean = true)

    private var wanted: Request? = null
    /** A restart that waits for SSL; the value says whether it takes a fresh route. */
    private var owedRestart: Boolean? = null
    private var saidHeld = false
    /** A switch changed what a screen reads only when it is built. */
    var screenChanged = false
        private set
    /** What the last events and reads say about each trigger device. */
    private val links = HashMap<String, Boolean>()
    private val secondReads = HashMap<String, Runnable>()
    private var by = By.NONE
    /** On `elapsedRealtime`, so a sleep counts; [recheck] reads it again at wake. */
    private var memoryEndsAt: Long? = null
    private var seenNotedAt = 0L
    private var wasLive = false
    private val handler = Handler(Looper.getMainLooper())
    private val again = Runnable { recheck() }

    /** [profileId] null is the base. */
    @MainThread
    fun switchTo(profileId: String?, cause: Cause, by: By = By.HAND): Result {
        wanted = Request(profileId, cause, by)
        saidHeld = false
        return run()
    }

    /** A pick by hand. [selection] is null for Automatic, else the base or a profile's id. */
    @MainThread
    fun pick(selection: String?, cause: Cause): Result {
        val store = settings().profileStore ?: return Result.APPLIED
        store.update { it.copy(selection = selection) }
        screenChanged = false
        val choice = readAndDecide(store)
        // One line for each pick: a change logs its own.
        if (choice.profileId == store.read().active) {
            AppLog.i(SettingsProfilePolicy.logLine(nameOf(store, choice.profileId), choice.by))
        }
        return switchTo(choice.profileId, cause, choice.by)
    }

    /** False keeps the profile: the connection still uses its wireless settings, so the user asks again later. */
    @MainThread
    fun delete(id: String): Boolean {
        val store = settings().profileStore ?: return true
        val state = store.read()
        screenChanged = false
        // Leave the profile with all the steps of a switch while it is still on the list.
        if (state.active == id || state.wirelessActive == id) {
            // A refusal changes nothing: a switch from here would leave a connected trigger's profile.
            if (target.phase != Phase.NONE || target.attemptInFlight || target.carPlayLive) return false
            val choice = readAndDecide(store, state.delete(id))
            store.update { it.copy(selection = it.selection.takeIf { picked -> picked != id }) }
            switchTo(choice.profileId, Cause.PICK, choice.by)
            if (store.read().wirelessActive == id) return false
        }
        store.update { it.delete(id) }
        listChanged()
        return true
    }

    /** The profile list or its triggers changed. From any thread. */
    fun listChanged() {
        handler.post {
            val store = settings().profileStore ?: return@post
            val choice = readAndDecide(store)
            val state = store.read()
            if (choice.profileId != state.active || choice.profileId != state.wirelessActive) {
                switchTo(choice.profileId, Cause.COMMAND, choice.by)
            } else {
                // A switch that still waits is for an older list. COMMAND here could lift a user stop.
                wanted = null
                saidHeld = false
            }
        }
    }

    private fun readAndDecide(
        store: SettingsProfileStore, state: SettingsProfiles = store.read()
    ): SettingsProfilePolicy.Choice {
        readLinks(state)
        return decide(store, state).also(::note)
    }

    /** At service start, before the wireless configuration is built. */
    @MainThread
    fun startPick() {
        val settings = settings()
        val store = settings.profileStore ?: return
        readLinks(store.read())
        val choice = decide(store)
        if (target.settingsScreenHolds) {
            waitForScreen(store, choice)
            return
        }
        SettingsRestoreHandler.applyStartPick(context, settings, choice.profileId)
        note(choice)
        AppLog.i(SettingsProfilePolicy.logLine(nameOf(store, choice.profileId), choice.by))
        run()
    }

    /** A start under the settings screen changes no value that the screen has loaded. */
    private fun waitForScreen(store: SettingsProfileStore, choice: SettingsProfilePolicy.Choice) {
        note(choice)
        logKept(store, choice)
        // Not a cause by hand, which would lift a user stop at a service start.
        val cause = if (choice.by == By.NONE || choice.by == By.MEMORY) Cause.DISCONNECT else Cause.CONNECT
        switchTo(choice.profileId, cause, choice.by)
    }

    /** A Bluetooth link came or went. */
    @MainThread
    fun onLink(mac: String?, connected: Boolean) {
        val store = settings().profileStore ?: return
        if (mac == null || store.read().profiles.none { it.isTriggeredBy(mac) }) return
        val key = mac.uppercase(Locale.US)
        secondReads.remove(key)?.let(handler::removeCallbacks)
        noteSeen(store, store.read().profiles.filter { it.isTriggeredBy(mac) }.map { it.id })
        if (connected) {
            links[key] = true
            refresh(Cause.CONNECT)
        } else {
            readAfterDisconnect(key, second = false)
        }
    }

    private fun readAfterDisconnect(mac: String, second: Boolean) {
        val link = SettingsProfilePolicy.linkAfterDisconnect(target.linkState(mac), second)
        if (link == null) {
            val again = Runnable { secondReads.remove(mac); readAfterDisconnect(mac, second = true) }
            secondReads[mac] = again
            handler.postDelayed(again, RECHECK_MS)
            return
        }
        links[mac] = link
        refresh(Cause.DISCONNECT)
    }

    private fun readLinks(state: SettingsProfiles) {
        state.profiles.flatMap { it.triggers }.map { it.uppercase(Locale.US) }.forEach { mac ->
            links[mac] = SettingsProfilePolicy.linkOnRead(target.bluetoothOn, target.linkState(mac), links[mac] == true)
        }
    }

    private fun decide(
        store: SettingsProfileStore, state: SettingsProfiles = store.read()
    ): SettingsProfilePolicy.Choice {
        val connected = if (target.bluetoothOn) links.filterValues { it }.keys else emptySet()
        return SettingsProfilePolicy.decide(
            state.selection, state.profiles, connected, store.seen(), BootMark.current(context),
            SystemClock.elapsedRealtime()
        )
    }

    private fun refresh(cause: Cause) {
        val store = settings().profileStore ?: return
        val choice = decide(store)
        note(choice)
        // The same choice never weakens a pending request: a hand pick stays one, and a drop stays a connect.
        val pending = wanted
        if (pending != null && pending.profileId == choice.profileId &&
            (choice.by == By.HAND || cause == Cause.DISCONNECT)
        ) return
        switchTo(choice.profileId, cause, choice.by)
    }

    private fun note(choice: SettingsProfilePolicy.Choice) {
        by = choice.by
        memoryEndsAt = choice.memoryLeftMs?.let { SystemClock.elapsedRealtime() + it }
    }

    private fun noteSeen(store: SettingsProfileStore, ids: List<String>) =
        store.noteSeen(ids, BootMark.current(context), SystemClock.elapsedRealtime())

    /** While a session is live, and at its end. */
    private fun keepSeenFresh() {
        val store = settings().profileStore ?: return
        val state = store.read()
        val live = target.phase == Phase.LIVE
        val id = state.active
        if (id != null && SettingsProfilePolicy.refreshesSeen(state.selection, by, live || wasLive) &&
            (!live || SystemClock.elapsedRealtime() - seenNotedAt >= SEEN_EVERY_MS || !wasLive)
        ) {
            noteSeen(store, listOf(id))
            seenNotedAt = SystemClock.elapsedRealtime()
        }
        wasLive = live
    }

    /** Runs after the caller's own work, so a state collector acts on the new state first. */
    fun recheckSoon() {
        handler.post(again)
    }

    @MainThread
    fun recheck() {
        keepSeenFresh()
        // That session ended, and the next one announces the new values.
        if (target.phase == Phase.NONE || target.phase == Phase.CONNECTING) owedRestart = null
        if (memoryEndsAt?.let { SystemClock.elapsedRealtime() >= it } == true) {
            settings().profileStore?.let { readLinks(it.read()) }
            refresh(Cause.MEMORY)
        } else {
            run()
        }
        // After the held wireless request: its restart takes the fresh route, and a restart first would void it.
        // A switch that waits for the screen restarts on the fresh route itself. One that waits for the session end must not block.
        val screenWait = wanted?.let {
            SettingsProfilePolicy.waits(it.cause, Phase.NONE, false, target.settingsScreenHolds, it.first)
        }
        owedRestart?.takeIf { target.phase == Phase.LIVE && screenWait != true }?.let {
            owedRestart = null
            target.restartSession(it)
        }
    }

    fun close() {
        handler.removeCallbacks(again)
        secondReads.values.forEach(handler::removeCallbacks)
        secondReads.clear()
    }

    private fun run(): Result {
        val result = step()
        handler.removeCallbacks(again)
        val next = listOfNotNull(
            RECHECK_MS.takeIf { wanted != null || owedRestart != null },
            memoryEndsAt?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(RECHECK_MS) },
            SEEN_EVERY_MS.takeIf { wasLive },
        ).minOrNull()
        next?.let { handler.postDelayed(again, it) }
        return result
    }

    private fun step(): Result {
        val request = wanted ?: return Result.APPLIED
        val state = settings().profileStore?.read()
        if (!request.cause.byHand && state != null &&
            state.active == request.profileId && state.wirelessActive == request.profileId
        ) {
            // A repeat event of the active profile ends here. A hand pick still lifts a stop.
            wanted = null
            return Result.APPLIED
        }
        if (SettingsProfilePolicy.waits(
                request.cause, target.phase, target.carPlayLive, target.settingsScreenHolds, request.first
            )
        ) {
            return Result.PENDING
        }
        val settings = settings()
        val done = SettingsRestoreHandler.applyProfileSwitch(
            context, settings, request.profileId, request.cause, target, request.first
        )
        settings.profileStore?.let {
            val after = it.read().active
            if (after != state?.active) AppLog.i(SettingsProfilePolicy.logLine(nameOf(it, after), request.by))
        }
        request.first = false
        if (done.recreate) screenChanged = true
        if (done.restart == Restart.NOW) owedRestart = null
        if (done.restart == Restart.AT_SSL) owedRestart = done.freshRoute || owedRestart == true
        if (!done.held) {
            wanted = null
            return Result.APPLIED
        }
        if (!saidHeld) {
            saidHeld = true
            AppLog.i("SettingsProfile: the wireless settings wait, because a bring-up cannot follow them now")
        }
        return Result.PENDING
    }

    companion object {
        private const val RECHECK_MS = 2_000L
        private const val SEEN_EVERY_MS = 5 * 60 * 1000L

        private fun nameOf(store: SettingsProfileStore, id: String?) =
            store.read().profiles.firstOrNull { it.id == id }?.name

        /** The active profile stays, because the settings screen holds the switch to [choice]. */
        private fun logKept(store: SettingsProfileStore, choice: SettingsProfilePolicy.Choice) {
            val active = store.read().active
            val why = if (choice.profileId == active) choice.by else By.NONE
            AppLog.i(SettingsProfilePolicy.logLine(nameOf(store, active), why))
        }

        /**
         * A pick with no service. The settings in effect move now, unless the settings screen holds
         * values of the old profile: then only the selection is stored, for the next start.
         */
        @MainThread
        fun pickWithoutService(context: Context, settings: Settings, selection: String?, cause: Cause): Result {
            val store = settings.profileStore ?: return Result.APPLIED
            store.update { it.copy(selection = selection) }
            val profiles = store.read().profiles
            val choice = SettingsProfilePolicy.decide(
                selection, profiles, emptySet(), store.seen(), BootMark.current(context), SystemClock.elapsedRealtime()
            )
            if (SettingsProfilePolicy.waits(cause, Phase.NONE, false, SettingsActivity.holdsProfileSwitch())) {
                logKept(store, choice)
                return Result.PENDING
            }
            SettingsRestoreHandler.applyStartPick(context, settings, choice.profileId)
            AppLog.i(SettingsProfilePolicy.logLine(nameOf(store, choice.profileId), choice.by))
            return Result.APPLIED
        }

        /** A trigger event with no service to hear it: only the time is kept, for the next start. */
        fun noteWithoutService(context: Context, settings: Settings, mac: String, connected: Boolean) {
            val store = settings.profileStore ?: return
            val hit = store.read().profiles.filter { it.isTriggeredBy(mac) }
            store.noteSeen(hit.map { it.id }, BootMark.current(context), SystemClock.elapsedRealtime())
            val event = if (connected) "connected" else "disconnected"
            hit.forEach { AppLog.i("SettingsProfile: noted ${it.name} event=$event, service not running") }
        }
    }
}
