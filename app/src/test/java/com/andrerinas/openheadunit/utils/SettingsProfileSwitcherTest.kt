package com.andrerinas.openheadunit.utils

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.os.Looper
import com.andrerinas.openheadunit.app.AutoStartReceiver
import com.andrerinas.openheadunit.automation.AutomationCommandPolicy
import com.andrerinas.openheadunit.automation.AutomationEffectRunner
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import com.andrerinas.openheadunit.connection.wifi.BringUpRefusal
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.main.SettingsActivity
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Cause
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy.Phase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.shadows.ShadowLog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class SettingsProfileSwitcherTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val settings by lazy { Settings(context) }
    private val mac = "AA:BB:CC:DD:EE:01"

    private class FakeTarget : ProfileSwitchTarget {
        val calls = mutableListOf<String>()
        val freshRoutes = mutableListOf<Boolean>()
        val links = mutableMapOf<String, Boolean?>()
        override var phase = Phase.NONE
        override var wirelessSession = false
        override var attemptInFlight = false
        override var carPlayLive = false
        override var launcherStarted = false
        override var settingsScreenHolds = false
        override var stoodDown = false
        override var exitTeardownOwed = false
        override var bluetoothOn = true
        override fun linkState(mac: String): Boolean? = links[mac]
        var refusal: BringUpRefusal? = null
        override fun bringUpRefusal(mode: WifiLauncherMode) = refusal
        override fun liftStops() { calls += "lift" }
        override fun stopWireless() { calls += "stop" }
        override fun rearmWireless() { calls += "rearm" }
        override fun <T> holdSessionEnd(turn: () -> T): T = turn()
        override fun restartSession(freshRoute: Boolean) { calls += "restart"; freshRoutes += freshRoute }
        override fun holdRearmForSettings() { calls += "hold-rearm" }
        override fun applyAudio() {}
        override fun updateFloatingButton() {}
        override fun startCarPlayWireless(trigger: StartTrigger, linkChanged: Boolean) { calls += "carplay" }
    }

    private val target = FakeTarget()
    private fun switcher() = SettingsProfileSwitcher(context, target) { settings }
    private fun active() = settings.profileStore!!.read().active
    private fun addProfile(values: Map<String, Any?> = emptyMap()) =
        settings.addProfiles(listOf(SettingsProfile("m", "Motorcycle", values, setOf(mac))))

    private fun linkEvent(action: String) {
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(mac)
        AutoStartReceiver().onReceive(context, Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, device))
    }

    private fun logged(line: String) = ShadowLog.getLogs().count { it.msg.endsWith(line) }

    private fun idle(minutes: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(minutes))

    @Test fun `a trigger seen with no service selects the profile at the next start`() {
        addProfile()
        linkEvent(BluetoothDevice.ACTION_ACL_CONNECTED)
        linkEvent(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        assertEquals(null, active())
        assertEquals(1, logged("SettingsProfile: noted Motorcycle event=connected, service not running"))
        assertEquals(1, logged("SettingsProfile: noted Motorcycle event=disconnected, service not running"))

        switcher().startPick()
        assertEquals("m", active())
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=memory"))
    }

    @Test fun `the manifest filter holds both link events`() {
        for (action in listOf(BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED)) {
            val receivers = context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(context.packageName), 0)
            assertTrue(action, receivers.any { it.activityInfo.name == AutoStartReceiver::class.java.name })
        }
    }

    @Test fun `the start pick moves the owner and arms nothing`() {
        addProfile(mapOf("wifi-connection-mode" to 1, "video-codec" to "H.265"))
        Settings.setBootLoopStrikes(context, 2)
        target.links[mac] = true
        switcher().startPick()

        assertEquals("m", active())
        assertEquals("m", settings.profileStore!!.read().wirelessActive)
        assertEquals(WifiLauncherMode.AUTO, settings.wifiConnectionMode)
        assertEquals(emptyList<String>(), target.calls)
        assertEquals(2, Settings.getBootLoopStrikes(context))
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=connected"))
    }

    @Test fun `the start pick logs also with no change`() {
        addProfile()
        switcher().startPick()
        assertEquals(null, active())
        assertEquals(1, logged("SettingsProfile: active=base by=none"))
    }

    @Test fun `a trigger connect and disconnect switch, and the memory ends after thirty minutes`() {
        addProfile()
        val switcher = switcher()
        switcher.startPick()
        switcher.onLink(mac, connected = true)
        assertEquals("m", active())
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=connected"))

        target.links[mac] = false
        switcher.onLink(mac, connected = false)
        assertEquals("m", active())
        idle(29)
        assertEquals("m", active())
        idle(2)
        assertEquals(null, active())
        assertEquals(2, logged("SettingsProfile: active=base by=none"))
        switcher.close()
    }

    @Test fun `another device and a repeat event of the active profile change nothing`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        switcher.startPick()
        switcher.onLink("AA:BB:CC:DD:EE:02", connected = true)
        assertEquals(null, active())
        assertEquals(emptyList<String>(), target.calls)

        switcher.onLink(mac, connected = true)
        val first = target.calls.toList()
        assertTrue(first.contains("rearm"))
        switcher.onLink(mac, connected = true)
        assertEquals(first, target.calls)
        switcher.close()
    }

    @Test fun `a live session does not use up the memory`() {
        addProfile()
        val switcher = switcher()
        target.links[mac] = true
        switcher.startPick()
        target.phase = Phase.LIVE
        switcher.recheck()
        target.links[mac] = false
        switcher.onLink(mac, connected = false)
        idle(45)
        assertEquals("m", active())

        target.phase = Phase.NONE
        switcher.recheck()
        idle(29)
        assertEquals("m", active())
        idle(2)
        assertEquals(null, active())
        switcher.close()
    }

    @Test fun `a disconnect event that the read denies is read once more`() {
        addProfile()
        val switcher = switcher()
        switcher.startPick()
        switcher.onLink(mac, connected = true)
        target.links[mac] = true
        switcher.onLink(mac, connected = false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals("m", active())
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=connected"))
        switcher.close()
    }

    private fun command(state: String? = null, profile: String? = null): String {
        val reply = JSONObject()
        val effect = AutomationCommandPolicy.Effect.SetProfile(profile, state == "automatic")
        AutomationEffectRunner.setProfile(context, settings, effect, reply)
        return reply.optString("profile", reply.optString("error"))
    }

    @Test fun `a command with no service picks by name, the base or Automatic`() {
        addProfile()
        assertEquals("applied", command(profile = "motorcycle"))
        assertEquals("m", active())
        assertEquals("m", settings.profileStore!!.read().selection)
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=hand"))

        assertEquals("applied", command())
        assertEquals(null, active())
        assertEquals(SettingsProfilePolicy.BASE, settings.profileStore!!.read().selection)

        assertEquals("applied", command(state = "automatic"))
        assertEquals(null, settings.profileStore!!.read().selection)
        assertEquals("no profile named Boat", command(profile = "Boat"))
    }

    @Test fun `a command with no service waits for the settings screen and applies at the next start`() {
        addProfile()
        SettingsActivity.isVisible = true
        try {
            assertEquals("pending", command(profile = "Motorcycle"))
            assertEquals(null, active())
            assertEquals(null, settings.profileStore!!.read().wirelessActive)
            assertEquals("m", settings.profileStore!!.read().selection)
            assertEquals(1, logged("SettingsProfile: active=base by=none"))
        } finally {
            SettingsActivity.isVisible = false
        }

        switcher().startPick()
        assertEquals("m", active())
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=hand"))
    }

    @Test fun `a pick waits for the settings screen and a changed list is decided again`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        target.settingsScreenHolds = true
        assertEquals(SettingsProfileSwitcher.Result.PENDING, switcher.pick("m", Cause.COMMAND))
        assertEquals(null, active())
        target.settingsScreenHolds = false
        switcher.recheck()
        assertEquals("m", active())

        settings.profileStore!!.update { it.copy(selection = null) }
        switcher.listChanged()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(null, active())
        switcher.close()
    }

    @Test fun `a pick and a delete say when the screen must be built again`() {
        addProfile(mapOf("hud_mirroring" to true))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        assertTrue(switcher.screenChanged)
        switcher.pick("m", Cause.PICK)
        assertFalse(switcher.screenChanged)
        switcher.delete("m")
        assertTrue(switcher.screenChanged)
        switcher.close()
    }

    @Test fun `deleting the active profile leaves it with the steps of a switch`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        target.calls.clear()

        switcher.delete("m")
        assertTrue(target.calls.contains("rearm"))
        assertEquals(null, active())
        assertEquals(null, settings.profileStore!!.read().selection)
        assertEquals(emptyList<SettingsProfile>(), settings.profileStore!!.read().profiles)
        switcher.close()
    }

    private fun wirelessOwner() = settings.profileStore!!.read().wirelessActive
    private fun names() = settings.profileStore!!.read().profiles.map { it.name }

    @Test fun `a drop with the same choice leaves the held connect pending`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        switcher.startPick()
        target.phase = Phase.CONNECTING
        switcher.onLink(mac, connected = true)
        assertEquals(null, wirelessOwner())
        target.links[mac] = false
        switcher.onLink(mac, connected = false)

        target.phase = Phase.LIVE
        switcher.recheck()
        assertEquals("m", wirelessOwner())
        assertTrue(target.calls.contains("rearm"))
        switcher.close()
    }

    @Test fun `a drop that changes the choice waits for the end of the session`() {
        val other = "AA:BB:CC:DD:EE:02"
        addProfile(mapOf("wifi-connection-mode" to 1))
        settings.addProfiles(listOf(SettingsProfile("c", "Car", emptyMap(), setOf(other))))
        val switcher = switcher()
        switcher.startPick()
        switcher.onLink(other, connected = true)
        target.phase = Phase.CONNECTING
        switcher.onLink(mac, connected = true)
        target.links[mac] = false
        switcher.onLink(mac, connected = false)

        target.phase = Phase.LIVE
        switcher.recheck()
        assertEquals("m", active())
        assertEquals("c", wirelessOwner())
        target.phase = Phase.NONE
        switcher.recheck()
        assertEquals("c", active())
        switcher.close()
    }

    @Test fun `a delete while a connection starts or is live changes nothing`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        target.calls.clear()
        val before = settings.profileStore!!.read()
        for (busy in listOf<() -> Unit>(
            { target.phase = Phase.CONNECTING }, { target.phase = Phase.CONNECTED },
            { target.attemptInFlight = true }, { target.carPlayLive = true },
        )) {
            target.phase = Phase.NONE
            target.attemptInFlight = false
            target.carPlayLive = false
            busy()
            assertFalse(switcher.delete("m"))
            assertEquals(before, settings.profileStore!!.read())
            assertEquals(emptyList<String>(), target.calls)
        }
        switcher.close()
    }

    @Test fun `a second delete after the connection ends removes the profile`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        target.phase = Phase.CONNECTING
        target.settingsScreenHolds = true
        assertFalse(switcher.delete("m"))

        target.phase = Phase.NONE
        assertTrue(switcher.delete("m"))
        assertEquals(null, wirelessOwner())
        assertEquals(emptyList<String>(), names())
        switcher.close()
    }

    @Test fun `an import after a refused delete keeps the imported profile`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        target.phase = Phase.CONNECTING
        switcher.delete("m")

        val imported = SettingsProfile("m", "Motorcycle", mapOf("video-codec" to "H.265"), setOf(mac))
        settings.profileStore!!.update { it.replaceWith(listOf(imported)) }
        target.phase = Phase.NONE
        switcher.recheck()
        switcher.close()
        assertEquals(listOf("Motorcycle"), names())
    }

    @Test fun `a restart owed before SSL waits for the settings screen and runs once on the fresh route`() {
        addProfile(mapOf("wifi-connection-mode" to 1, "video-codec" to "H.265"))
        val switcher = switcher()
        switcher.startPick()
        target.phase = Phase.CONNECTED
        target.wirelessSession = true
        target.launcherStarted = true
        switcher.onLink(mac, connected = true)

        target.settingsScreenHolds = true
        target.phase = Phase.LIVE
        switcher.recheck()
        target.settingsScreenHolds = false
        switcher.recheck()
        assertEquals(listOf(true), target.freshRoutes)
        switcher.close()
    }

    /** A unit that gives no boot mark keeps no memory of a trigger. */
    private fun withoutBootMark(block: () -> Unit) {
        val lazy = ReflectionHelpers.getStaticField<Lazy<String?>>(BootMark::class.java, "kernelId\$delegate")
        lazy.value
        val real = ReflectionHelpers.getField<Any?>(lazy, "_value")
        ReflectionHelpers.setField(lazy, "_value", null)
        try { block() } finally { ReflectionHelpers.setField(lazy, "_value", real) }
    }

    @Test fun `with no boot mark a drop returns to the base`() = withoutBootMark {
        addProfile()
        val switcher = switcher()
        switcher.startPick()
        switcher.onLink(mac, connected = true)
        assertEquals("m", active())
        target.links[mac] = false
        switcher.onLink(mac, connected = false)
        assertEquals(null, active())
        switcher.close()
    }

    @Test fun `the held part of a hand pick waits for the settings screen`() {
        addProfile(mapOf("wifi-connection-mode" to 1))
        val switcher = switcher()
        target.phase = Phase.CONNECTING
        target.settingsScreenHolds = true
        assertEquals(SettingsProfileSwitcher.Result.PENDING, switcher.pick("m", Cause.PICK))
        assertEquals("m", active())

        target.phase = Phase.NONE
        switcher.recheck()
        assertEquals(null, wirelessOwner())
        assertFalse(target.calls.contains("rearm"))

        target.settingsScreenHolds = false
        switcher.recheck()
        assertEquals("m", wirelessOwner())
        assertTrue(target.calls.contains("rearm"))
        switcher.close()
    }

    @Test fun `a wireless key saved after a delete that could not finish stays in the base`() {
        settings.wifiConnectionMode = WifiLauncherMode.AUTO
        addProfile(mapOf("wifi-connection-mode" to WifiLauncherMode.NATIVE.id))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        // A launcher that runs and a new start that is refused: the owner stays after the switch.
        target.launcherStarted = true
        target.refusal = BringUpRefusal.SETTINGS_SCREEN
        assertFalse(switcher.delete("m"))
        assertEquals("m", wirelessOwner())
        settings.hotspotSsid = "Typed"

        target.refusal = null
        switcher.recheck()
        switcher.close()
        assertEquals(null, wirelessOwner())
        assertEquals("Typed", settings.hotspotSsid)
    }

    private fun assertRefusedDeleteChangesNothing(switcher: SettingsProfileSwitcher) {
        val before = settings.profileStore!!.read()
        target.phase = Phase.LIVE
        target.wirelessSession = true
        target.launcherStarted = true
        target.calls.clear()
        switcher.delete("m")
        assertEquals(before, settings.profileStore!!.read())
        assertEquals(emptyList<String>(), target.calls)
        switcher.onLink(mac, connected = true)
        assertEquals(before, settings.profileStore!!.read())
        assertEquals(emptyList<String>(), target.calls)
        switcher.close()
    }

    @Test fun `a refused delete of a triggered profile changes nothing`() {
        addProfile(mapOf("wifi-connection-mode" to 1, "video-codec" to "H.265"))
        val switcher = switcher()
        switcher.startPick()
        switcher.onLink(mac, connected = true)
        assertRefusedDeleteChangesNothing(switcher)
    }

    @Test fun `a refused delete of a picked profile keeps the pick`() {
        addProfile(mapOf("video-codec" to "H.265"))
        val switcher = switcher()
        switcher.pick("m", Cause.PICK)
        assertRefusedDeleteChangesNothing(switcher)
    }

    @Test fun `a start under the settings screen keeps the profile until the screen closes`() {
        addProfile(mapOf("video-codec" to "H.265"))
        target.links[mac] = true
        target.settingsScreenHolds = true
        val switcher = switcher()
        switcher.startPick()
        assertEquals(null, active())
        assertEquals(1, logged("SettingsProfile: active=base by=none"))

        target.settingsScreenHolds = false
        switcher.recheck()
        assertEquals("m", active())
        assertEquals("m", wirelessOwner())
        assertEquals(1, logged("SettingsProfile: active=Motorcycle by=connected"))
        switcher.close()
    }

    private val otherMac = "AA:BB:CC:DD:EE:02"

    /** B above A: A is connected and active, then B connects under the settings screen and waits. */
    private fun waitingForB(aValues: Map<String, Any?> = emptyMap(), phase: Phase = Phase.LIVE): SettingsProfileSwitcher {
        settings.addProfiles(
            listOf(
                SettingsProfile("b", "Boat", mapOf("video-codec" to "H.265"), setOf(otherMac)),
                SettingsProfile("a", "Auto", aValues, setOf(mac)),
            )
        )
        val switcher = switcher()
        switcher.startPick()
        target.phase = phase
        switcher.onLink(mac, connected = true)
        assertEquals("a", active())
        target.calls.clear()
        target.settingsScreenHolds = true
        switcher.onLink(otherMac, connected = true)
        assertEquals("a", active())
        return switcher
    }

    private fun assertClosingTheScreenKeepsA(switcher: SettingsProfileSwitcher) {
        shadowOf(Looper.getMainLooper()).idle()
        target.settingsScreenHolds = false
        switcher.recheck()
        assertEquals("a", active())
        assertEquals("a", wirelessOwner())
        assertEquals(emptyList<String>(), target.calls)
        switcher.close()
    }

    @Test fun `moving the active profile up cancels a switch that waits`() {
        val switcher = waitingForB()
        settings.profileStore!!.update { it.move("a", 0) }
        switcher.listChanged()
        assertClosingTheScreenKeepsA(switcher)
    }

    @Test fun `deleting the awaited profile cancels its switch`() {
        val switcher = waitingForB()
        assertTrue(switcher.delete("b"))
        assertClosingTheScreenKeepsA(switcher)
    }

    @Test fun `a cancelled switch leaves the restart that a done switch still owes`() {
        val switcher = waitingForB(mapOf("video-codec" to "VP9"), Phase.CONNECTED)
        target.phase = Phase.LIVE
        switcher.recheck()
        assertEquals(emptyList<Boolean>(), target.freshRoutes)
        settings.profileStore!!.update { it.move("a", 0) }
        switcher.listChanged()
        shadowOf(Looper.getMainLooper()).idle()
        idle(1)
        assertEquals(listOf(false), target.freshRoutes)
        assertEquals("a", active())
        switcher.close()
    }
}
