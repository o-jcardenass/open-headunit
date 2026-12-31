package com.andrerinas.openheadunit.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Cause
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Phase
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Restart

/**
 * The only caller that changes the active profile while the service runs. Keeps what a switch still
 * owes and asks again: every [RECHECK_MS], and when the service calls [recheck].
 */
class SettingsProfileSwitcher(
    private val context: Context,
    private val target: ProfileSwitchTarget,
    private val settings: () -> Settings,
) {
    enum class Result { APPLIED, PENDING }

    private class Request(val profileId: String?, val cause: Cause, var first: Boolean = true)

    private var wanted: Request? = null
    /** A restart that waits for SSL; the value says whether it takes a fresh route. */
    private var owedRestart: Boolean? = null
    private var saidHeld = false
    private val handler = Handler(Looper.getMainLooper())
    private val again = Runnable { recheck() }

    /** [profileId] null is the base. */
    @MainThread
    fun switchTo(profileId: String?, cause: Cause): Result {
        wanted = Request(profileId, cause)
        saidHeld = false
        return run()
    }

    /** Runs after the caller's own work, so a state collector acts on the new state first. */
    fun recheckSoon() {
        handler.post(again)
    }

    @MainThread
    fun recheck() {
        owedRestart?.let { freshRoute ->
            when (target.phase) {
                Phase.LIVE -> { owedRestart = null; target.restartSession(freshRoute) }
                // That session ended, and the next one announces the new values.
                Phase.NONE, Phase.CONNECTING -> owedRestart = null
                Phase.CONNECTED -> {}
            }
        }
        run()
    }

    fun close() {
        handler.removeCallbacks(again)
    }

    private fun run(): Result {
        val result = step()
        handler.removeCallbacks(again)
        if (wanted != null || owedRestart != null) handler.postDelayed(again, RECHECK_MS)
        return result
    }

    private fun step(): Result {
        val request = wanted ?: return Result.APPLIED
        if (SettingsProfilePolicy.waits(
                request.cause, target.phase, target.carPlayLive, target.settingsScreenHolds, request.first
            )
        ) {
            return Result.PENDING
        }
        val done = SettingsRestoreHandler.applyProfileSwitch(
            context, settings(), request.profileId, request.cause, target, request.first
        )
        request.first = false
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

    private companion object {
        const val RECHECK_MS = 2_000L
    }
}
