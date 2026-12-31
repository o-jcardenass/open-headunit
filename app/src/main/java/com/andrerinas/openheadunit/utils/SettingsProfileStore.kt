package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.WeakHashMap

/**
 * One profile: only the settings that differ from the base. A null value means "unset here".
 * [triggers] are the addresses of the Bluetooth devices that select it.
 */
data class SettingsProfile(
    val id: String,
    val name: String,
    val values: Map<String, Any?> = emptyMap(),
    val triggers: Set<String> = emptySet(),
) {
    fun isTriggeredBy(mac: String) = triggers.any { it.equals(mac, ignoreCase = true) }
}

data class SettingsProfiles(
    val profiles: List<SettingsProfile> = emptyList(),
    val active: String? = null,
    /** Follows [active], except while a connection starts. */
    val wirelessActive: String? = null,
    /** Null is Automatic, [SettingsProfilePolicy.BASE] the base, else a profile picked by hand. */
    val selection: String? = null,
) {
    fun ownerOf(key: String): SettingsProfile? {
        if (active == null && wirelessActive == null || !SettingsProfilePolicy.holds(key)) return null
        val id = if (key in SettingsProfilePolicy.wirelessKeys) wirelessActive else active
        return profiles.firstOrNull { it.id == id }
    }

    /**
     * The profile that takes a write of [key], or null for the base. A user write follows [active], also
     * while the wireless owner lags: that profile may be on its way out. An app write follows the value in effect.
     */
    fun writerOf(key: String, appWrite: Boolean = false): SettingsProfile? = when {
        appWrite -> ownerOf(key)?.takeIf { key in it.values }
        SettingsProfilePolicy.holds(key) -> profiles.firstOrNull { it.id == active }
        else -> null
    }

    /** Appends [added]. A taken name gets a number, and a taken or blank id a new one. */
    fun add(added: List<SettingsProfile>): SettingsProfiles = added.fold(this) { state, p ->
        val id = p.id.takeIf { id -> id.isNotEmpty() && state.profiles.none { it.id == id } }
            ?: UUID.randomUUID().toString()
        state.copy(profiles = state.profiles + p.copy(id = id, name = state.freeName(p.name, id)))
    }

    fun rename(id: String, name: String): SettingsProfiles =
        if (name.isBlank()) this else change(id) { it.copy(name = freeName(name, id)) }

    fun change(id: String, how: (SettingsProfile) -> SettingsProfile): SettingsProfiles =
        copy(profiles = profiles.map { if (it.id == id) how(it) else it })

    /** [added] becomes the list. A pick or an owner that is no longer on it goes. */
    fun replaceWith(added: List<SettingsProfile>): SettingsProfiles {
        val next = copy(profiles = emptyList()).add(added)
        val ids = next.profiles.map { it.id }.toSet()
        return next.copy(
            active = active?.takeIf { it in ids },
            wirelessActive = wirelessActive?.takeIf { it in ids },
            selection = selection?.takeIf { it == SettingsProfilePolicy.BASE || it in ids },
        )
    }

    /** The list order is the trigger priority. */
    fun move(id: String, to: Int): SettingsProfiles {
        val moved = profiles.firstOrNull { it.id == id } ?: return this
        val rest = profiles - moved
        return copy(profiles = rest.toMutableList().apply { add(to.coerceIn(0, rest.size), moved) })
    }

    fun delete(id: String): SettingsProfiles = copy(
        profiles = profiles.filterNot { it.id == id },
        active = active.takeIf { it != id },
        wirelessActive = wirelessActive.takeIf { it != id },
        selection = selection.takeIf { it != id },
    )

    private fun freeName(wanted: String, id: String): String {
        val name = wanted.trim()
        val taken = profiles.filter { it.id != id }.map { it.name.lowercase() }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }
            .first { it.lowercase() !in taken }
    }

    fun toJson(): String = JSONObject().put("active", active ?: JSONObject.NULL)
        .put("wireless", wirelessActive ?: JSONObject.NULL)
        .put("selection", selection ?: JSONObject.NULL)
        .put("profiles", JSONArray().also { list ->
            profiles.forEach { p ->
                val values = JSONObject()
                p.values.forEach { (k, v) ->
                    values.put(k, when (v) { null -> JSONObject.NULL; is Set<*> -> JSONArray(v.toList()); else -> v })
                }
                list.put(
                    JSONObject().put("id", p.id).put("name", p.name).put("settings", values)
                        .put("triggers", JSONArray(p.triggers.toList()))
                )
            }
        }).toString()

    companion object {
        fun parse(raw: String): SettingsProfiles {
            val root = JSONObject(raw)
            val list = root.getJSONArray("profiles")
            return SettingsProfiles(
                (0 until list.length()).map { i ->
                    val p = list.getJSONObject(i)
                    val s = p.getJSONObject("settings")
                    val t = p.optJSONArray("triggers") ?: JSONArray()
                    SettingsProfile(
                        p.getString("id"), p.getString("name"), s.keys().asSequence().associateWith { read(s, it) },
                        (0 until t.length()).map(t::getString).toSet(),
                    )
                },
                root.opt("active") as? String, root.opt("wireless") as? String, root.opt("selection") as? String,
            )
        }

        private fun read(s: JSONObject, key: String): Any? = if (s.isNull(key)) null else
            when (SettingsBackupManager.backupKeys[key]) {
                SettingsBackupManager.ValueType.BOOLEAN -> s.getBoolean(key)
                SettingsBackupManager.ValueType.INT -> s.getInt(key)
                SettingsBackupManager.ValueType.LONG -> s.getLong(key)
                SettingsBackupManager.ValueType.STRING_SET ->
                    s.getJSONArray(key).let { a -> (0 until a.length()).map(a::getString).toSet() }
                else -> s.getString(key)
            }
    }
}

/** The profiles file. The `settings` file stays the base, so nothing here is ever written into it. */
class SettingsProfileStore(context: Context, private val base: SharedPreferences) {
    private val file: SharedPreferences? = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var raw: String? = null
    private var parsed = NONE

    @Synchronized fun read(): SettingsProfiles {
        val now = file?.getString(KEY_STATE, null) ?: return NONE
        if (now != raw) {
            parsed = try { SettingsProfiles.parse(now) } catch (e: Exception) {
                AppLog.e("SettingsProfile: the profiles file does not parse, so the base applies", e)
                NONE
            }
            raw = now
        }
        return parsed
    }

    /** Every writer goes through here, so two threads never lose each other's change. */
    fun update(change: (SettingsProfiles) -> SettingsProfiles) {
        var dropsActive = false
        val keys = synchronized(LOCK) {
            val before = read()
            val after = change(before)
            if (after == before) return
            // A reset or an import takes the active profile with no switch to log it.
            dropsActive = before.active != null && after.profiles.none { it.id == before.active }
            file?.edit()?.putString(KEY_STATE, after.toJson())?.apply()
            changedKeys(before, after)
        }
        if (dropsActive) AppLog.i(SettingsProfilePolicy.logLine(null, SettingsProfilePolicy.By.NONE))
        notifyChanged(keys)
    }

    /** The keys whose value in effect differs between the two states. */
    fun changedKeys(before: SettingsProfiles, after: SettingsProfiles): Set<String> {
        val keys = (before.profiles + after.profiles).flatMap { it.values.keys }.toSet()
        val stored = base.all
        return keys.filter { effective(stored, before, it) != effective(stored, after, it) }.toSet()
    }

    /** The value [key] would have under [state]. */
    fun valueUnder(state: SettingsProfiles, key: String): Any? = effective(base.all, state, key)

    private fun effective(stored: Map<String, *>, state: SettingsProfiles, key: String): Any? {
        val owner = state.ownerOf(key) ?: return stored[key]
        return if (key in owner.values) owner.values[key] else stored[key]
    }

    /** When each profile's trigger was last seen, as `mark|elapsed`. Apart from the state: it changes often. */
    fun seen(): Map<String, String> = read().profiles.mapNotNull { p ->
        file?.getString(KEY_SEEN + p.id, null)?.let { p.id to it }
    }.toMap()

    fun noteSeen(ids: Collection<String>, mark: String?, now: Long) {
        if (mark == null || ids.isEmpty()) return
        val editor = file?.edit() ?: return
        ids.forEach { editor.putString(KEY_SEEN + it, "$mark|$now") }
        editor.apply()
    }

    fun preferences(appWrite: Boolean = false, editing: Boolean = false): SharedPreferences =
        ProfiledPreferences(base, this, appWrite, editing)

    companion object {
        const val PREFS_NAME = "settings_profiles"
        private const val KEY_STATE = "state"
        private const val KEY_SEEN = "seen:"
        private val NONE = SettingsProfiles()
        private val LOCK = Any()
        private val listeners = WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, SharedPreferences>()

        internal fun listen(l: SharedPreferences.OnSharedPreferenceChangeListener, prefs: SharedPreferences) =
            synchronized(listeners) { listeners[l] = prefs }

        internal fun forget(l: SharedPreferences.OnSharedPreferenceChangeListener) =
            synchronized(listeners) { listeners.remove(l) }

        /** On the main thread, as Android calls the listeners of its own file. */
        private fun notifyChanged(keys: Set<String>) {
            if (keys.isEmpty()) return
            val tell = Runnable {
                val targets = synchronized(listeners) { listeners.entries.map { it.key to it.value } }
                targets.forEach { (l, prefs) -> keys.forEach { l.onSharedPreferenceChanged(prefs, it) } }
            }
            val main = Looper.getMainLooper()
            if (Looper.myLooper() == main) tell.run() else Handler(main).post(tell)
        }
    }
}

/**
 * The settings in effect: the profile's value, else the base's. An [editing] view reads the active profile
 * for every key, as a user write does, so a screen never saves what it read from another holder.
 */
private class ProfiledPreferences(
    private val base: SharedPreferences,
    private val store: SettingsProfileStore,
    private val appWrite: Boolean,
    private val editing: Boolean,
) : SharedPreferences {
    private fun state() = store.read().let { if (editing) it.copy(wirelessActive = it.active) else it }

    /** The holder of [key]'s value now, or null when the base answers. */
    private fun holder(key: String?) = key?.let { k -> state().ownerOf(k)?.takeIf { k in it.values } }

    @Suppress("UNCHECKED_CAST")
    private inline fun <T> get(key: String?, default: T, fromBase: () -> T): T {
        val p = holder(key) ?: return fromBase()
        return p.values[key] as T? ?: default
    }

    override fun getString(key: String?, d: String?): String? = get(key, d) { base.getString(key, d) }
    override fun getStringSet(key: String?, d: MutableSet<String>?): MutableSet<String>? =
        get<Set<String>?>(key, d) { base.getStringSet(key, d) }?.let { HashSet(it) }
    override fun getInt(key: String?, d: Int): Int = get(key, d) { base.getInt(key, d) }
    override fun getLong(key: String?, d: Long): Long = get(key, d) { base.getLong(key, d) }
    override fun getFloat(key: String?, d: Float): Float = base.getFloat(key, d)
    override fun getBoolean(key: String?, d: Boolean): Boolean = get(key, d) { base.getBoolean(key, d) }
    override fun contains(key: String?): Boolean = holder(key)?.let { it.values[key] != null } ?: base.contains(key)
    override fun getAll(): MutableMap<String, *> {
        val all = HashMap<String, Any?>(base.all)
        val state = state()
        state.profiles.flatMap { it.values.keys }.toSet().forEach { k ->
            val owner = state.ownerOf(k)
            if (owner != null && k in owner.values) owner.values[k]?.let { all[k] = it } ?: all.remove(k)
        }
        return all
    }

    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        base.registerOnSharedPreferenceChangeListener(l)
        SettingsProfileStore.listen(l, this)
    }

    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        base.unregisterOnSharedPreferenceChangeListener(l)
        SettingsProfileStore.forget(l)
    }

    override fun edit(): SharedPreferences.Editor = Editor(base.edit())

    private inner class Editor(private val toBase: SharedPreferences.Editor) : SharedPreferences.Editor {
        private val held = LinkedHashMap<String, Any?>()

        private fun put(key: String, value: Any?, write: () -> Unit): Editor {
            if (store.read().writerOf(key, appWrite) == null) write() else held[key] = value
            return this
        }

        override fun putString(k: String, v: String?) = put(k, v) { toBase.putString(k, v) }
        override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v?.toSet()) { toBase.putStringSet(k, v) }
        override fun putInt(k: String, v: Int) = put(k, v) { toBase.putInt(k, v) }
        override fun putLong(k: String, v: Long) = put(k, v) { toBase.putLong(k, v) }
        override fun putFloat(k: String, v: Float) = apply { toBase.putFloat(k, v) }
        override fun putBoolean(k: String, v: Boolean) = put(k, v) { toBase.putBoolean(k, v) }
        override fun remove(k: String) = put(k, null) { toBase.remove(k) }
        override fun clear() = apply { toBase.clear() }
        override fun commit(): Boolean = toBase.commit().also { flush() }
        override fun apply() { toBase.apply(); flush() }

        private fun flush() {
            if (held.isEmpty()) return
            store.update { state ->
                state.copy(profiles = state.profiles.map { p ->
                    val mine = held.filterKeys { state.writerOf(it, appWrite)?.id == p.id }
                    if (mine.isEmpty()) p else p.copy(values = merged(p.values, mine))
                })
            }
        }

        private fun merged(old: Map<String, Any?>, writes: Map<String, Any?>): Map<String, Any?> {
            val values = LinkedHashMap(old)
            val stored = base.all
            writes.forEach { (k, v) -> if (stored[k] == v) values.remove(k) else values[k] = v }
            // A name from one place with the passphrase of the other joins nothing: a pair moves whole.
            SettingsProfilePolicy.pairs.filter { pair -> pair.any { it in writes } }.forEach { pair ->
                // A key the profile holds as unset stays unset, also when the base has a value by now.
                val now = pair.associateWith { k ->
                    if (k in writes) writes[k] else if (k in old) old[k] else stored[k] ?: DEFAULTS[k]
                }
                val cleared = pair.any { it in writes && writes[it] == null }
                if (cleared || pair.all { now[it] == (stored[it] ?: DEFAULTS[it]) }) values.keys.removeAll(pair)
                else values.putAll(now)
            }
            return values
        }
    }

    private companion object {
        val DEFAULTS = mapOf<String, Any>("wifi-direct-identity-user-set" to false)
    }
}
