package com.orgista.openpanel

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Values retain the web serialization so upgrades cannot silently drop fields. */
data class PanelState(
    val imported: Boolean = false,
    val values: Map<String, String> = emptyMap(),
    val revision: Long = 0,
    val loaded: Boolean = false,
    val importedByVersion: String? = null,
) {
    /** Native is the only UI since the web layers were deleted (2026-11-27): every surface is native, always. */
    val nativeUi: Set<String> get() = NativeSurfacePolicy.betaSurfaces
}

private const val ACTIVITY_READ_RETRIES = 3L

class PanelStore(
    private val disk: DataStore<Preferences>,
    scope: CoroutineScope,
    val native: StateFlow<NativePanelState>,
    private val activityDisk: DataStore<Preferences>? = null,
) {
    companion object {
        private val activityCorrupt = booleanPreferencesKey("activityCorrupt")
        fun corruptActivityPreferences(): Preferences = mutablePreferencesOf(activityCorrupt to true)
    }

    val legacyImport = LegacyImportRecovery()
    private val importedKey = booleanPreferencesKey("webImported")
    private val revisionKey = longPreferencesKey("revision")
    private val versionKey = stringPreferencesKey("importedByVersion")
    private val activityKeys = setOf("openpanel.time-usage.v1", "openpanel.diagnostics.v1")
    private data class ActivityState(val values: Map<String, String?> = emptyMap(), val counter: Long = 0, val loaded: Boolean = true)
    private val activity = MutableStateFlow(ActivityState(loaded = activityDisk == null))
    private val activityMutex = Mutex()
    @Volatile private var activityPaused = false
    val adminSettingsMutex = Mutex()
    private val mutationMutex = Mutex()
    private val activityLoaded = CompletableDeferred<Unit>()
    /** Set when the activity store could not be read; its stored keys are then never removed by a flush. */
    @Volatile private var activityUnread = false
    private fun decode(prefs: Preferences) = PanelState(
        prefs[importedKey] ?: false,
        PanelKeys.web.mapNotNull { key -> prefs[stringPreferencesKey(key)]?.let { key to it } }.toMap(),
        prefs[revisionKey] ?: 0,
        true,
        prefs[versionKey],
    )
    private fun withActivity(state: PanelState, entries: ActivityState): PanelState {
        val values = state.values.toMutableMap()
        entries.values.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        return state.copy(values = values, revision = maxOf(state.revision, entries.counter), loaded = state.loaded && entries.loaded)
    }
    private val readFailure = MutableStateFlow(false)
    val loadError: StateFlow<Boolean> = readFailure
    private val writeFailure = MutableStateFlow(false)
    val saveError: StateFlow<Boolean> = writeFailure
    private val failedKeys = mutableSetOf<String>()
    fun reportSaveError() { markSaveFailed(setOf("openpanel.adminSettings.v1")) }
    private fun markSaveFailed(keys: Set<String>) = synchronized(failedKeys) {
        failedKeys.addAll(keys)
        writeFailure.value = failedKeys.isNotEmpty()
    }
    private fun markSaved(keys: Set<String>) = synchronized(failedKeys) {
        failedKeys.removeAll(keys)
        writeFailure.value = failedKeys.isNotEmpty()
    }

    val state: StateFlow<PanelState> = combine(disk.data.retryWhen { error, _ ->
        if (error !is IOException) throw error
        readFailure.value = true
        delay(1000)
        true
    }.map { prefs -> readFailure.value = false; decode(prefs) }, activity, ::withActivity)
        .stateIn(scope, SharingStarted.Eagerly, PanelState())

    init {
        if (activityDisk != null) scope.launch {
            // An unreadable activity store must not hold snapshot/import forever; recover conservatively after a few tries.
            try {
                activityMutex.withLock {
                    val prefs = activityDisk.data.retryWhen { error, attempt ->
                        if (error !is IOException || attempt >= ACTIVITY_READ_RETRIES) throw error
                        delay(1000)
                        true
                    }.first()
                    val recovered = if (prefs[activityCorrupt] == true) recoverActivity(decode(disk.data.first())) else null
                    if (recovered != null) persistActivity(recovered)
                    activity.value = recovered ?: ActivityState(activityKeys.mapNotNull { key -> prefs[stringPreferencesKey(key)]?.let { key to it } }.toMap(), prefs[revisionKey] ?: 0)
                }
            } catch (error: IOException) {
                activityUnread = true
                activity.value = recoverActivity(decode(disk.data.first()))
            } finally { activityLoaded.complete(Unit) }
            while (true) {
                delay(5_000)
                try { flushActivity() }
                catch (error: IOException) { android.util.Log.w("PanelStore", "Could not persist activity", error) }
            }
        } else activityLoaded.complete(Unit)
    }

    suspend fun snapshot(): PanelState {
        activityLoaded.await()
        return withActivity(decode(disk.data.first()), activity.value)
    }

    suspend fun allowLegacyAdminRecovery(loss: String) = mutationMutex.withLock {
        check(NativePinCrypto.isLegacyVerifier(native.value.verifier))
        val values = LegacyWebStorage.withLossDiagnostic(snapshot().values, loss, "Legacy settings recovery requires the Admin PIN.")
        if (activityDisk != null) activityMutex.withLock {
            val next = activity.value.copy(values = activity.value.values + ("openpanel.diagnostics.v1" to values.getValue("openpanel.diagnostics.v1")))
            persistActivity(next)
            activity.value = next
        }
        disk.edit { prefs ->
            prefs[importedKey] = true
            prefs[revisionKey] = (prefs[revisionKey] ?: 0) + 1
            if (activityDisk == null) prefs[stringPreferencesKey("openpanel.diagnostics.v1")] = values.getValue("openpanel.diagnostics.v1")
        }
    }

    suspend fun importWebState(values: Map<String, String>, baseline: Map<String, String>? = null,
        importedByVersion: String = BuildConfig.VERSION_NAME, writeCounter: Long = 0,
        onlyIfNotImported: Boolean = false): PanelState = mutationMutex.withLock { try {
        require(values.keys.all { it in PanelKeys.web }) { "Unknown web state key" }
        activityLoaded.await()
        // The native localStorage reader must never replace a completed import, even one that raced it.
        if (onlyIfNotImported && decode(disk.data.first()).imported) return@withLock snapshot()
        val saved = disk.edit { prefs ->
            val previous = withActivity(decode(prefs), activity.value)
            val merged = if (values.isEmpty() && previous.values.isNotEmpty()) previous.values.toMutableMap()
            else if (!previous.imported && previous.importedByVersion == null) {
                PanelImport.merge(previous.values, values, false).toMutableMap().apply {
                    activityKeys.forEach { key ->
                        if (baseline != null && values[key] != baseline[key]) {
                            if (values[key] == null) remove(key) else put(key, values.getValue(key))
                        } else if (writeCounter >= activity.value.counter || baseline == null) {
                            values[key]?.let { put(key, it) }
                        }
                    }
                }
            } else previous.values.toMutableMap().apply {
                    for (key in PanelKeys.web) {
                        val webNewer = writeCounter > previous.revision && values.containsKey(key)
                        val bufferedActivity = key in activityKeys && values.containsKey(key) && writeCounter >= activity.value.counter
                        val webChanged = if (baseline == null) values.containsKey(key)
                            else values[key] != baseline[key] || !containsKey(key)
                        if (webNewer || bufferedActivity || webChanged) {
                            if (values[key] == null) remove(key) else put(key, values.getValue(key))
                        }
                    }
                }
            val n = native.value
            val pending = try { JSONObject(merged["openpanel.admin.pending.v1"] ?: "{}").optJSONObject("record") }
            catch (_: org.json.JSONException) { null }
            if (merged["openpanel.admin.v1"] == null && pending != null && !n.verifier.isNullOrEmpty() &&
                BridgeAccessPolicy.constantTimeEquals(n.verifier, pending.optString("pinHash"))) {
                merged["openpanel.admin.v1"] = pending.toString()
                merged.remove("openpanel.admin.pending.v1")
                merged["openpanel.admin.throttle.v1"] = "{\"failed\":0,\"lockedUntil\":0}"
            }
            val usageKey = "openpanel.time-usage.v1"
            PanelImport.newestUsage(merged[usageKey], previous.values[usageKey], values[usageKey])?.let { merged[usageKey] = it }
            for (key in PanelKeys.web) {
                merged[key]?.let { prefs[stringPreferencesKey(key)] = it } ?: prefs.remove(stringPreferencesKey(key))
            }
            prefs[importedKey] = !((n.verifierEverSet || !n.verifier.isNullOrEmpty()) && merged["openpanel.admin.v1"] == null)
            prefs[versionKey] = importedByVersion
            prefs[revisionKey] = maxOf(previous.revision, writeCounter) + 1
        }
        val imported = decode(saved)
        if (activityDisk != null) {
            activity.value = ActivityState(activityKeys.mapNotNull { key -> imported.values[key]?.let { key to it } }.toMap(), imported.revision)
            // Activity keys leave the main store only once the activity store holds them.
            val moved = try { flushActivity(); true } catch (error: IOException) { false }
            if (moved) disk.edit { prefs -> activityKeys.forEach { prefs.remove(stringPreferencesKey(it)) } }
        }
        markSaved(if (activityDisk == null) values.keys else values.keys - activityKeys)
        withActivity(imported, activity.value)
    } catch (error: IOException) { markSaveFailed(values.keys); throw error } }

    suspend fun updateState(patch: Map<String, String?>,
                            authorize: (PanelState) -> Unit): PanelState = mutationMutex.withLock { try {
        require(patch.keys.all { it in PanelKeys.web }) { "Unknown state key" }
        val previous = snapshot()
        check(previous.imported) { "Import required" }
        authorize(previous)
        val durable = if (activityDisk == null) patch else patch.filterKeys { it !in activityKeys }
        if (durable.isNotEmpty()) disk.edit { prefs ->
            durable.forEach { (key, value) ->
                val storedKey = stringPreferencesKey(key)
                if (value == null) prefs.remove(storedKey) else prefs[storedKey] = value
            }
            prefs[revisionKey] = previous.revision + 1
        }
        if (activityDisk != null && patch.keys.any { it in activityKeys }) {
            val next = ActivityState(activity.value.values + patch.filterKeys { it in activityKeys }, previous.revision + 1)
            if (activityPaused) activityMutex.withLock {
                persistActivity(next)
                activity.value = next
            } else activity.value = next
        }
        markSaved(durable.keys + if (activityPaused) patch.keys.intersect(activityKeys) else emptySet())
        snapshot()
    } catch (error: IOException) { markSaveFailed(patch.keys); throw error } }

    fun setActivityPaused(paused: Boolean) { activityPaused = paused }

    suspend fun flushActivity() {
        activityLoaded.await()
        activityMutex.withLock {
            try { persistActivity(activity.value); markSaved(activityKeys) }
            catch (error: IOException) { markSaveFailed(activityKeys); throw error }
        }
    }

    private fun recoverActivity(main: PanelState): ActivityState {
        val now = System.currentTimeMillis()
        val today = SessionTime.initialUsage(now)
        val raw = main.values["openpanel.time-usage.v1"]
        val known = SessionTime.decodeUsage(raw, now)
        val usage = if (raw != null && known.day == today.day && known.usedMs > 0) known.copy(observing = false)
            else today.copy(usedMs = Long.MAX_VALUE / 4)
        val values = LegacyWebStorage.withLossDiagnostic(main.values,
            "Recovered usage from the main store when available; otherwise today's budget is exhausted.",
            "Activity storage was corrupt or unreadable.") + ("openpanel.time-usage.v1" to SessionTime.encodeUsage(usage))
        return ActivityState(values.filterKeys { it in activityKeys }, main.revision + 1)
    }

    private suspend fun persistActivity(entries: ActivityState) {
        activityDisk?.edit { prefs ->
            prefs.remove(activityCorrupt)
            prefs[revisionKey] = entries.counter
            activityKeys.forEach { key ->
                val value = entries.values[key]
                if (value != null) prefs[stringPreferencesKey(key)] = value
                else if (!activityUnread) prefs.remove(stringPreferencesKey(key))
            }
        }
    }
}
