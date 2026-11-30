package com.orgista.openpanel

import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

private class LegacyReadFailure(cause: IOException) : IOException(cause)

/**
 * Reads the panel state the WebView UI kept in localStorage straight from Chromium's files, so a tablet that never
 * ran the PanelStore import (1.1.115 and older) keeps its PIN, limits, ledgers and quizzes once the WebView is gone.
 *
 * Chromium layout (WebView M80+; the 1.1.x bundle needs Chrome 87+, so the pre-2017 SQLite store cannot occur):
 * key `_` + origin + `\u0000` + encoded key, value = encoded value, where encoded is a format byte
 * (0 = UTF-16LE, 1 = Latin-1) followed by the text. WebView 114+ keeps the profile under `app_webview/Default`;
 * older WebViews (and Fire OS builds of that age) use `app_webview/Local Storage` directly.
 */
object LegacyWebStorage {
    const val ORIGIN = "https://localhost"
    private const val LEGACY_ORIGIN = "http://localhost"
    private const val MIRROR_KEY = "panel.mirror.v1"
    private const val TAG = "OpenPanel"
    private const val DEBUG_PREFS = "openpanel_debug"
    private const val IMPORT_PREFS = "openpanel_legacy_import"
    private const val IMPORT_DONE = "done"
    private const val CLEANUP_DONE = "browsing_cleanup_done"
    private const val ADMIN_UNCERTAIN = "admin_uncertain"
    private const val LEVELDB_IMPORT_DISABLED = "leveldb_import_disabled"

    data class Snapshot(val values: Map<String, String>, val baseline: Map<String, String>?, val writeCounter: Long,
                        val damaged: Int, val directory: File)

    fun directories(dataDir: File): List<File> = listOf(
        File(dataDir, "app_webview/Default/Local Storage/leveldb"),
        File(dataDir, "app_webview/Local Storage/leveldb"),
    )

    /** Every localStorage item of [origin] in the database at [directory]. */
    fun readOrigin(directory: File, origin: String = ORIGIN): Pair<Map<String, String>, Int> {
        val result = ChromiumLevelDb(directory).read()
        return itemsOf(result.entries, origin) to result.damaged
    }

    fun itemsOf(entries: Map<String, ByteArray>, origin: String): Map<String, String> {
        val prefix = "_$origin\u0000"
        return entries.mapNotNull { (key, value) ->
            if (!key.startsWith(prefix)) return@mapNotNull null
            val name = decode(key.substring(prefix.length).toByteArray(Charsets.ISO_8859_1)) ?: return@mapNotNull null
            val text = decode(value) ?: return@mapNotNull null
            name to text
        }.toMap()
    }

    /** Chromium's localStorage string encoding; unprefixed UTF-16LE is the pre-2018 form. */
    fun decode(bytes: ByteArray): String? = when {
        bytes.isEmpty() -> ""
        bytes[0].toInt() == 1 -> String(bytes, 1, bytes.size - 1, Charsets.ISO_8859_1)
        bytes[0].toInt() == 0 && bytes.size % 2 == 1 -> String(bytes, 1, bytes.size - 1, Charsets.UTF_16LE)
        bytes.size % 2 == 0 -> String(bytes, Charsets.UTF_16LE)
        else -> null
    }

    /**
     * The panel keys and rollback-mirror metadata from the first WebView profile that has any. Chromium may
     * compact while the WebView runs, so a file that vanishes mid-read restarts the read.
     */
    suspend fun snapshot(dataDir: File): Snapshot? {
        for (directory in directories(dataDir)) {
            if (!directory.exists()) continue
            val files = directory.list() ?: throw IOException("Cannot list legacy Local Storage")
            if (!File(directory, "CURRENT").isFile && files.none { it.endsWith(".log") || it.endsWith(".ldb") || it.endsWith(".sst") }) continue
            var attempt = 0
            while (true) {
                try {
                    val (items, damaged) = readOrigin(directory, ORIGIN).let { read ->
                        if (read.first.isNotEmpty()) read else readOrigin(directory, LEGACY_ORIGIN)
                    }
                    val values = items.filterKeys { it in PanelKeys.web }
                    if (values.isEmpty() && damaged == 0) break
                    val mirror = try { items[MIRROR_KEY]?.let { JSONObject(it) } } catch (error: org.json.JSONException) { null }
                    val baseline = mirror?.optJSONObject("values")?.let { json ->
                        json.keys().asSequence().filter { it in PanelKeys.web && json.opt(it) is String }.associateWith { json.getString(it) }
                    }
                    return Snapshot(values, baseline, mirror?.optLong("writeCounter") ?: 0, damaged, directory)
                } catch (error: IOException) {
                    if (++attempt >= 5) throw error
                    delay(200L * attempt)
                }
            }
        }
        return null
    }

    /**
     * Imports the WebView's panel state into [store] when nothing has been imported yet. Uses the same merge as
     * the WebView's own import; damaged data gets a second read. Returns the import, or null when there was nothing to do.
     */
    suspend fun importIfNeeded(store: PanelStore, dataDir: File, version: String = BuildConfig.VERSION_NAME,
                               requireAdmin: Boolean = false, read: suspend (File) -> Snapshot? = ::snapshot): Snapshot? {
        if (store.snapshot().imported) return null
        suspend fun readLegacy(): Snapshot? = try { read(dataDir) }
            catch (error: IOException) { throw LegacyReadFailure(error) }
        var found = readLegacy() ?: run {
            if (requireAdmin && store.native.value.verifier.isNullOrEmpty()) throw LegacyReadFailure(IOException("Previously unreadable legacy Admin record remains unavailable"))
            return null
        }
        var lostAdmin = false
        if (found.damaged > 0) {
            val first = found
            val second = readLegacy()
            found = if (second == null) first else second
            val missing = first.values.keys - found.values.keys
            lostAdmin = "openpanel.admin.v1" in missing
            if (found.damaged > 0 || missing.isNotEmpty()) found = found.copy(values = withLossDiagnostic(found.values,
                "damaged blocks/records=${found.damaged}; unreadable keys cannot be identified; " +
                    "keys absent on second read=${missing.sorted().joinToString()}",
                "Some legacy settings could not be recovered."))
        }
        val admin = found.values["openpanel.admin.v1"]
        val invalidAdmin = admin != null && !validAdmin(admin)
        if (invalidAdmin) found = found.copy(values = withLossDiagnostic(found.values - "openpanel.admin.v1",
            "Invalid legacy admin record; PIN salt or recovery information unavailable.", "The legacy Admin PIN record could not be recovered."))
        if ((found.damaged > 0 || invalidAdmin || lostAdmin || requireAdmin) && found.values["openpanel.admin.v1"] == null && store.native.value.verifier.isNullOrEmpty()) {
            throw LegacyReadFailure(IOException("Legacy admin record may be among the damaged records"))
        }
        store.importWebState(found.values, found.baseline, version, found.writeCounter, onlyIfNotImported = true)
        return found
    }

    private fun validAdmin(raw: String): Boolean = try {
        val value = JSONObject(raw)
        val pinHash = value.optString("pinHash")
        val salt = if (value.isNull("salt")) "" else value.optString("salt")
        pinHash.matches(Regex("[0-9a-f]{64}")) && value.optString("answerHash").matches(Regex("[0-9a-f]{64}")) &&
            value.optString("question").isNotBlank() &&
            (if (salt.isEmpty()) NativePinCrypto.isLegacyVerifier(pinHash) else salt.matches(Regex("[0-9a-fA-F]{32}")))
    } catch (_: org.json.JSONException) { false }

    fun withLossDiagnostic(values: Map<String, String>, details: String, message: String): Map<String, String> {
        val entries = try { JSONArray(values["openpanel.diagnostics.v1"] ?: "[]") }
            catch (_: org.json.JSONException) { JSONArray() }
        entries.put(JSONObject().put("id", "legacy-import-${System.currentTimeMillis()}")
            .put("timestamp", System.currentTimeMillis()).put("level", "warning")
            .put("message", message).put("details", details))
        return values + ("openpanel.diagnostics.v1" to entries.toString())
    }

    suspend fun run(context: Context, store: PanelStore) = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG && debugPrefs(context).getBoolean(LEVELDB_IMPORT_DISABLED, false)) return@withContext
        val prefs = context.getSharedPreferences(IMPORT_PREFS, Context.MODE_PRIVATE)
        try {
            store.legacyImport.run(store, File(context.applicationInfo.dataDir), prefs.getBoolean(IMPORT_DONE, false), {
                check(prefs.edit().putBoolean(IMPORT_DONE, true).commit()) { "Could not save legacy import marker" }
            }, adminUncertain = prefs.getBoolean(ADMIN_UNCERTAIN, false), markAdminUncertain = {
                check(prefs.edit().putBoolean(ADMIN_UNCERTAIN, true).commit()) { "Could not save legacy recovery marker" }
            })
            if (store.snapshot().imported) {
                Log.i(TAG, "Legacy localStorage import: confirmed, ${store.snapshot().values.size} keys")
                cleanupIfNeeded(prefs.getBoolean(CLEANUP_DONE, false), {
                    check(prefs.edit().putBoolean(CLEANUP_DONE, true).commit()) { "Could not save legacy cleanup marker" }
                }) {
                    if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DELETE_BROWSING_DATA)) {
                        withContext(Dispatchers.Main) {
                            suspendCancellableCoroutine { continuation ->
                                androidx.webkit.WebStorageCompat.deleteBrowsingDataForSite(android.webkit.WebStorage.getInstance(), "localhost") {
                                    Log.i(TAG, "Cleared legacy localhost browsing data")
                                    continuation.resume(Unit)
                                }
                            }
                        }
                    }
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (error: Exception) { Log.w(TAG, "Legacy localStorage import failed", error) }
    }

    suspend fun cleanupIfNeeded(completed: Boolean, markCompleted: () -> Unit, clear: suspend () -> Unit) {
        if (completed) return
        clear()
        markCompleted()
    }

    private fun debugPrefs(context: Context) = context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE)

    /**
     * Debug builds only: `--ez leveldb_import false` stops the native reader, so a test can seed state first.
     * Read before anything creates PanelRuntime, so the switch applies to the launch that carries it.
     */
    @JvmStatic fun updateDebugFlag(context: Context, intent: Intent?) {
        if (!BuildConfig.DEBUG || intent == null) return
        for ((extra, key) in listOf("leveldb_import" to LEVELDB_IMPORT_DISABLED)) {
            if (!intent.hasExtra(extra)) continue
            val disabled = !intent.getBooleanExtra(extra, true)
            intent.removeExtra(extra)
            debugPrefs(context).edit().putBoolean(key, disabled).commit()
        }
    }
}

class LegacyImportRecovery {
    private val mutex = Mutex()
    private var failures = 0
    private var uncertainAdmin = false
    private val reset = MutableStateFlow(false)
    val resetRequired = reset.asStateFlow()

    suspend fun run(store: PanelStore, dataDir: File, completed: Boolean, markCompleted: () -> Unit,
                    adminUncertain: Boolean = false, markAdminUncertain: () -> Unit = {},
                    read: suspend (File) -> LegacyWebStorage.Snapshot? = LegacyWebStorage::snapshot) = mutex.withLock {
        var unreadable = false
        uncertainAdmin = uncertainAdmin || adminUncertain
        if (!store.snapshot().imported) {
            try {
                val found = if (completed) null else LegacyWebStorage.importIfNeeded(store, dataDir, requireAdmin = uncertainAdmin, read = read)
                if ((completed || found == null) && !store.snapshot().imported) {
                    store.importWebState(emptyMap(), onlyIfNotImported = true)
                }
            } catch (error: LegacyReadFailure) {
                unreadable = true
                uncertainAdmin = true
                markAdminUncertain()
            }
            if (!store.snapshot().imported) {
                failures++
                if (failures >= 3) {
                    if (NativePinCrypto.isLegacyVerifier(store.native.value.verifier)) {
                        store.allowLegacyAdminRecovery(if (unreadable) "Legacy localStorage unreadable; settings and admin record unavailable."
                            else "Legacy admin record unavailable; recovery question and salt lost.")
                    } else reset.value = true
                }
            }
        }
        if (store.snapshot().imported) {
            store.flushActivity()
            markCompleted()
            reset.value = false
        }
    }
}
