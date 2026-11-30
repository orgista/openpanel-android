package com.orgista.openpanel

import android.Manifest
import android.graphics.Bitmap
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val ADMIN_SETTINGS = "openpanel.adminSettings.v1"
private const val TIME_LIMITS = "openpanel.time-limits.v1"
private const val QUIZZES = "openpanel.quizzes.v1"

data class NativeAdminApp(val id: String, val title: String, val allowed: Boolean, val managed: Boolean, val icon: Bitmap? = null)
data class NativePermissionRow(val key: String, val title: String, val granted: Boolean)
data class NativeAdminDevice(val managed: Boolean = false, val owner: Boolean = false, val kiosk: Boolean = false,
    val permissions: List<NativePermissionRow> = emptyList(), val description: String = "", val volumeEnabled: Boolean = false, val volumePercent: Int = 20, val optionalApps: List<JSONObject> = emptyList(), val notificationSound: String = "", val photos: List<String> = emptyList(), val privacy: JSONObject = JSONObject(),
    val ramUsed: Long = 0, val ramTotal: Long = 0, val storageUsed: Long = 0, val storageTotal: Long = 0)

/** Every mutation rechecks the in-memory native session, including after a suspended disk read. */
class NativeAdminRepository(
    private val store: PanelStore,
    private val authorized: () -> Boolean,
    private val activity: MainActivity? = null,
    private val pin: NativePinRepository? = null,
) {
    constructor(store: PanelStore, pin: NativePinRepository, activity: MainActivity? = null) :
        this(store, pin::adminSessionActive, activity, pin)

    private val writes = store.adminSettingsMutex
    private val icons = android.util.LruCache<String, Bitmap>(128)
    private var channelInputs: List<String>? = null
    private var channels: List<JSONObject> = emptyList()
    private fun authorize() { if (!authorized()) throw SecurityException("Enter Admin PIN again.") }
    fun isManaged(name: String) = managed()?.has(name) == true
    private fun managed(): JSONObject? = ManagedSettingsFile.acceptedSettings()
    fun managedSection(name: String): JSONObject {
        val root = managed() ?: return JSONObject()
        if (name == "tablet") return NativeManagedPreferences.tablet(root)
        val raw = root.optJSONObject(name) ?: JSONObject()
        return JSONObject(raw.toString()).apply {
            val fields = when (name) {
                "kiosk" -> mapOf("screenSaverMinutes" to "inactivityTimeoutMinutes", "youtubeSameChannelRecommendations" to "allowSameChannelRecommendations", "youtubeRecommendAfter" to "recommendAfter", "youtubeAutoplay" to "autoplayNext", "library" to "libraryEnabled")
                else -> emptyMap()
            }
            fields.forEach { (wire, local) -> if (raw.has(wire)) put(local, raw.get(wire)) }
            if (name == "kiosk" && root.has("volumeCap")) put("volumeLimitPercent", root.get("volumeCap"))
            if (name == "timeLimits") root.optJSONObject("downtime")?.let { put("downtimeEnabled", true); put("start", it.get("from")); put("end", it.get("until")) }
        }
    }

    fun clearDeviceOwner() { authorize(); DeviceGrants.clearDeviceOwner(requireNotNull(activity)) }

    suspend fun exportSettings() = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        val saved = store.snapshot()
        val preferences = JSONObject(saved.values[ADMIN_SETTINGS] ?: "{}")
        val limits = JSONObject(saved.values[TIME_LIMITS] ?: "{}")
        val content = content()
        val settings = JSONObject().put("version", 2).put("profile", preferences.optString("tabletName").ifBlank { "OpenPanel" }).put("revision", 1)
            .put("volumeCap", if (KioskState.isVolumeLimitEnabled(context)) KioskState.getVolumeLimitPercent(context) else "off")
        settings.put("tablet", JSONObject().put("name", preferences.optString("tabletName")).put("icon", preferences.optString("tabletIcon", "rocket")).put("color", preferences.optString("tabletColor", "#597a96")))
        settings.put("lockScreen", JSONObject().put("enabled", preferences.optBoolean("lockScreenEnabled", true)).put("clockStyle", preferences.optString("clockStyle", "date")).put("background", preferences.optString("lockBackground", "wallpaper")))
        settings.put("weather", JSONObject().put("enabled", preferences.optBoolean("weatherEnabled")).put("unit", preferences.optString("weatherUnit", "fahrenheit")).apply { preferences.optJSONObject("weatherPlace")?.let { put("place", it) } })
        settings.put("timeLimits", JSONObject().put("weekdayMinutes", limits.optInt("weekdayMinutes")).put("weekendMinutes", limits.optInt("weekendMinutes")).put("earnedCapMinutes", limits.optInt("earnedCapMinutes", 60)))
        if (limits.optBoolean("downtimeEnabled")) settings.put("downtime", JSONObject().put("from", limits.optString("start", "20:00")).put("until", limits.optString("end", "07:00")))
        settings.put("kiosk", JSONObject().put("screenSaverMinutes", preferences.optInt("inactivityTimeoutMinutes", 8)).put("youtubeSameChannelRecommendations", preferences.optBoolean("allowSameChannelRecommendations", true)).put("youtubeRecommendAfter", preferences.optInt("recommendAfter", 5)).put("youtubeAutoplay", preferences.optBoolean("autoplayNext")).put("library", preferences.optBoolean("libraryEnabled")))
        preferences.optJSONArray("hiddenAppIds")?.let { settings.put("apps", JSONObject().put("hidden", it)) }
        settings.put("quizzes", JSONArray(saved.values[QUIZZES] ?: "[]"))
        settings.put("links", JSONArray(content.links.map { JSONObject().put("url", it.first).put("title", it.second) }))
        settings.put("catalogs", JSONArray(content.catalogs.filter { !it.optBoolean("builtIn") }.map { JSONObject().put("name", it.optString("title")).put("url", it.optString("url")) }))
        managed()?.optJSONArray("seasons")?.let { settings.put("seasons", it) }
        val channels = JSONArray()
        JSONArray(saved.values["openpanel.youtube.v2"] ?: "[]").objects().filter { it.optString("kind") == "channel" }.forEach {
            val label = it.optString("sourceLabel")
            channels.put(if (label.startsWith("UC")) label else if (label.startsWith("@")) "https://www.youtube.com/$label" else "https://www.youtube.com/user/${it.optString("sourceId")}")
        }
        if (channels.length() > 0) settings.put("youtubeChannels", channels)
        val sound = context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0).getString("notificationSoundId", null)
        sound?.let { settings.put("notificationSound", it) }
        authorize()
        DeviceGrants.exportSettings(context, settings.toString(2) + "\n")
    }

    suspend fun setKidPin(value: String?) = withContext(Dispatchers.IO) {
        authorize()
        if (value == null) requireNotNull(pin).removeKidPin() else requireNotNull(pin).setKidPin(value)
    }

    suspend fun optimizeApps(notifications: Boolean) = withContext(Dispatchers.IO) { authorize(); OptionalApps.optimize(requireNotNull(activity), notifications) }
    suspend fun restoreApps() = withContext(Dispatchers.IO) { authorize(); OptionalApps.restore(requireNotNull(activity)) }
    suspend fun setOptionalApp(id: String, hidden: Boolean) = withContext(Dispatchers.IO) { authorize(); OptionalApps.setOptionalApp(requireNotNull(activity), id, hidden) }

    suspend fun setNotifications(enabled: Boolean) = withContext(Dispatchers.IO) {
        authorize()
        OptionalApps.setNotifications(requireNotNull(activity), enabled)
        setPreference("manageNotifications", enabled)
    }

    suspend fun setNotificationSound(id: String) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        require(managed()?.has("notificationSound") != true) { "Managed sound" }
        require(Build.VERSION.SDK_INT >= 29 && Settings.System.canWrite(context)) { "Not allowed" }
        val tone = requireNotNull(NotificationSounds.find(id))
        val uri = NotificationSounds.install(context, tone)
        authorize()
        android.media.RingtoneManager.setActualDefaultRingtoneUri(context, android.media.RingtoneManager.TYPE_NOTIFICATION, uri)
        context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0).edit().putString("notificationSoundId", id).apply()
        DeviceSounds.preview(context, id)
    }

    suspend fun addPhoto(uri: Uri) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        TabletPhotoStore(java.io.File(context.filesDir, "tablet-photos")).add(context.contentResolver, uri)
    }

    suspend fun removePhoto(id: String) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        check(TabletPhotoStore(java.io.File(context.filesDir, "tablet-photos")).remove(id)) { "Photo unavailable" }
        val state = store.snapshot()
        if (JSONObject(state.values[ADMIN_SETTINGS] ?: "{}").optString("wallpaperId") == id) updateObject(ADMIN_SETTINGS) { it.put("wallpaperId", "mist") }
    }

    suspend fun setPreference(field: String, value: Any) {
        require(field in setOf("hiddenAppIds", "inactivityTimeoutMinutes", "allowSameChannelRecommendations", "recommendAfter",
            "autoplayNext", "manageNotifications", "libraryEnabled", "tabletName", "tabletIcon", "tabletColor"))
        require(!managedSection(if (field.startsWith("tablet")) "tablet" else "kiosk").has(field)) { "Managed setting" }
        if (field == "inactivityTimeoutMinutes") require(value is Int && value in 1..60)
        if (field == "recommendAfter") require(value is Int && value in setOf(0, 3, 5, 10))
        if (field == "tabletName") require(value is String && value.length <= 24)
        if (field == "hiddenAppIds") {
            require(value is JSONArray && value.length() <= 1000)
            require((0 until value.length()).all { value.opt(it) is String && value.getString(it).length in 1..255 })
            require(!managedSection("apps").has("allowed") && !managedSection("apps").has("hidden")) { "Managed applications" }
        }
        if (field in setOf("allowSameChannelRecommendations", "autoplayNext", "manageNotifications", "libraryEnabled")) require(value is Boolean)
        if (field == "tabletIcon") require(value is String && value in NativeAdminContentPolicy.tabletIcons)
        if (field == "tabletColor") require(value is String && value in NativeAdminContentPolicy.tabletColors)
        updateObject(ADMIN_SETTINGS) { it.put(field, value) }
    }

    suspend fun setLimit(field: String, value: Any) {
        require(!managedSection("timeLimits").has(field)) { "Managed setting" }
        when (field) {
            "weekdayMinutes", "weekendMinutes", "earnedCapMinutes" -> require(value is Int && value in 0..1440)
            "quizBreakMinutes" -> require(value is Int && value in setOf(0, 20, 30, 45, 60))
            "downtimeEnabled" -> require(value is Boolean)
            "start", "end" -> require(value is String && value.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")))
            else -> throw IllegalArgumentException("Unknown time limit")
        }
        updateObject(TIME_LIMITS) { it.put(field, value) }
    }

    suspend fun setAppVisible(id: String, visible: Boolean) {
        val apps = managedSection("apps")
        require(!apps.has("allowed") && !(apps.optJSONArray("hidden") ?: JSONArray()).strings().contains(id)) { "Managed application" }
        updateObject(ADMIN_SETTINGS) { settings ->
            val hidden = (settings.optJSONArray("hiddenAppIds") ?: JSONArray()).strings().toMutableSet()
            if (visible) hidden.remove(id) else hidden.add(id)
            settings.put("hiddenAppIds", JSONArray(hidden.sorted()))
        }
    }

    suspend fun addYouTube(url: String, title: String, thumbnail: String? = null) = writes.withLock {
        authorize()
        val item = requireNotNull(NativeAdminContentPolicy.youtube(url, title)) { "Use a YouTube video, playlist, or channel URL." }
        require(item.optString("kind") != "channel" || managed()?.has("youtubeChannels") != true) { "Managed channels" }
        thumbnail?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host in setOf("yt3.googleusercontent.com", "yt3.ggpht.com") }?.let { item.put("thumbnailUrl", it.toString()) }
        val state = store.snapshot()
        val existing = JSONArray(state.values["openpanel.youtube.v2"] ?: "[]")
        val next = JSONArray().put(item)
        for (index in 0 until existing.length()) {
            val previous = existing.getJSONObject(index)
            if (previous.optString("id") != item.getString("id")) next.put(previous)
        }
        write(mapOf("openpanel.youtube.v2" to next.toString()))
    }

    suspend fun verifyChannel(input: String): JSONObject = withContext(Dispatchers.IO) {
        authorize()
        YouTubeVerifier.verifyChannel(input).also { authorize() }
    }

    suspend fun openPublication(id: String) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        val library = LibraryRepository(context)
        require(library.publicationFile(library.publication(id)) != null) { "Publication unavailable" }
        library.recordOpened(id)
        withContext(Dispatchers.Main) {
            authorize()
            context.startActivity(Intent(context, LibraryReaderActivity::class.java).putExtra(LibraryReaderActivity.EXTRA_PUBLICATION_ID, id))
        }
    }

    suspend fun removeYouTube(id: String) = writes.withLock {
        authorize()
        val state = store.snapshot()
        val existing = JSONArray(state.values["openpanel.youtube.v2"] ?: "[]")
        val next = JSONArray()
        for (index in 0 until existing.length()) if (existing.getJSONObject(index).optString("id") != id) next.put(existing.getJSONObject(index))
        val rewards = JSONObject(state.values["openpanel.video-rewards.v1"] ?: "{}")
        rewards.remove(id)
        write(mapOf("openpanel.youtube.v2" to next.toString(), "openpanel.video-rewards.v1" to rewards.toString()))
    }

    suspend fun setVideoReward(id: String, minutes: Int) {
        require(minutes in 0..60)
        updateObject("openpanel.video-rewards.v1") { if (minutes == 0) it.remove(id) else it.put(id, minutes) }
    }

    suspend fun content(): NativeAdminContent = withContext(Dispatchers.IO) {
        val context = activity ?: return@withContext NativeAdminContent()
        val library = LibraryRepository(context)
        val links = managed()?.optJSONArray("links")?.objects()?.map { it.getString("url") to it.getString("title") }
            ?: LocalLinks.decode(LocalLinks.load(context)).map { it[0] to it[1] }
        val catalogs = managed()?.optJSONArray("catalogs")?.objects()?.map { JSONObject(it.toString()).put("id", it.getString("url")).put("title", it.optString("name", it.getString("url"))) }
            ?: library.catalogs().objects()
        val inputs = managed()?.optJSONArray("youtubeChannels")?.strings().orEmpty()
        if (inputs != channelInputs) {
            channels = inputs.mapNotNull { input ->
                try {
                    authorize()
                    val channel: JSONObject = YouTubeVerifier.verifyChannel(input).also { authorize() }
                    NativeAdminContentPolicy.youtube(channel.getString("sourceUrl"), channel.getString("title"))
                        ?.put("id", "managed:${channel.getString("sourceId")}")
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (failed: Exception) {
                    NativeAdminContentPolicy.youtube(if (input.startsWith("UC")) "https://www.youtube.com/channel/$input" else input, input)
                        ?.takeIf { it.optString("sourceLabel").startsWith("UC") }?.put("id", "managed:$input")
                }
            }
            channelInputs = inputs
        }
        NativeAdminContent(links, catalogs, library.publications().objects(), channels)
    }

    suspend fun addLink(url: String, title: String) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        require(managed()?.has("links") != true) { "Managed links" }
        val links = LocalLinks.decode(LocalLinks.load(context)).filter { it[0] != url }.toMutableList()
        links.add(arrayOf(url.trim(), title.trim()))
        val encoded = requireNotNull(LocalLinks.encode(links)) { "Use an https web address and a title." }
        authorize()
        LocalLinks.save(context, encoded)
    }

    suspend fun removeLink(url: String) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        require(managed()?.has("links") != true) { "Managed links" }
        val encoded = requireNotNull(LocalLinks.encode(LocalLinks.decode(LocalLinks.load(context)).filter { it[0] != url }))
        authorize()
        LocalLinks.save(context, encoded)
    }

    suspend fun addCatalog(url: String, title: String) = withContext(Dispatchers.IO) {
        authorize()
        require(managed()?.has("catalogs") != true) { "Managed catalogs" }
        val parsed = url.trim().toHttpUrlOrNull()
        require(parsed != null && parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty()) { "Use an HTTPS catalog URL." }
        val page = LibraryIo.fetchAndParseCatalog(parsed.toString())
        authorize()
        LibraryRepository(requireNotNull(activity)).addCatalog(title.trim().ifEmpty { page.optString("title", parsed.host) }, page.optString("url", parsed.toString()))
    }

    suspend fun removeCatalog(id: String) = withContext(Dispatchers.IO) {
        authorize()
        require(managed()?.has("catalogs") != true) { "Managed catalogs" }
        check(LibraryRepository(requireNotNull(activity)).removeCatalog(id)) { "Catalog unavailable" }
    }

    suspend fun importPublication(uri: Uri) = withContext(Dispatchers.IO) {
        authorize()
        val context = requireNotNull(activity)
        LibraryIo.importLocalPublication(context, LibraryRepository(context), uri)
    }

    suspend fun removePublication(id: String) = withContext(Dispatchers.IO) {
        authorize()
        check(LibraryRepository(requireNotNull(activity)).removePublication(id)) { "Publication unavailable" }
    }

    /** Managed quiz sets replace local ones on Home, so the editor shows them read-only. */
    fun quizzes(state: PanelState): List<NativeQuizSet> = NativeQuizRepository(store).sets(state)

    /** [editing] and [original] name the set the draft was opened from; a changed list rejects the save. */
    suspend fun saveQuiz(editing: Int?, original: NativeQuizSet?, set: NativeQuizSet) = editQuizzes { current ->
        if (editing == null) return@editQuizzes current + set
        require(current.getOrNull(editing) == original) { "Quiz list changed" }
        current.mapIndexed { index, quiz -> if (index == editing) set else quiz }
    }

    suspend fun removeQuiz(index: Int, expected: NativeQuizSet) = editQuizzes { current ->
        require(current.getOrNull(index) == expected) { "Quiz list changed" }
        current.filterIndexed { i, _ -> i != index }
    }

    private suspend fun editQuizzes(change: (List<NativeQuizSet>) -> List<NativeQuizSet>) = writes.withLock {
        authorize()
        require(!isManaged("quizzes")) { "Managed quizzes" }
        val next = change(quizzes(store.snapshot()))
        require(next.size <= NativeQuizEditorPolicy.MAX_SETS && next.all(NativeQuizRules::valid)) { "Check the questions and answers." }
        write(mapOf(QUIZZES to NativeQuizEditorPolicy.encode(next)))
    }

    suspend fun removeEarned() = updateObject("openpanel.earned-time.v1") { it.put("minutes", 0) }
    suspend fun clearHistory() = write(mapOf("openpanel.youtube.history.v1" to null))
    suspend fun clearDiagnostics() = write(mapOf("openpanel.diagnostics.v1" to "[]"))
    suspend fun resetAdmin() { authorize(); requireNotNull(pin).clearAdmin() }

    private suspend fun updateObject(key: String, change: (JSONObject) -> Unit) = writes.withLock {
        authorize()
        val value = JSONObject(store.snapshot().values[key] ?: "{}")
        change(value)
        write(mapOf(key to value.toString()))
    }
    private suspend fun write(patch: Map<String, String?>) = store.updateState(patch) { authorize() }

    suspend fun apps(state: PanelState): List<NativeAdminApp> = withContext(Dispatchers.IO) {
        val context = activity ?: return@withContext emptyList()
        val local = JSONObject(state.values[ADMIN_SETTINGS] ?: "{}")
        val hidden = (local.optJSONArray("hiddenAppIds") ?: JSONArray()).strings().toSet()
        val managedApps = managedSection("apps")
        val allowed = managedApps.optJSONArray("allowed")?.strings()?.toSet()
        val managedHidden = (managedApps.optJSONArray("hidden") ?: JSONArray()).strings().toSet()
        val installed = InstalledAppsRepository.read(context)
        val choices = NativeAdminAppPolicy.rows(installed.map { HomeApp(it.packageName, it.label, it.system, it.lockTaskPermitted) },
            (state.values["openpanel.appMode.v1"] ?: KioskState.getMode(context)) == "standalone",
            isArborManaged(context), BuildConfig.DEBUG, hidden, allowed, managedHidden)
        val catalog = installed.associateBy { it.packageName }
        choices.map { choice ->
            val app = catalog.getValue(choice.app.packageName)
            val iconKey = "${app.packageName}:${app.lastUpdateTime}"
            val icon = icons.get(iconKey) ?: try { InstalledAppsRepository.icon(context.packageManager, app.applicationInfo).toBitmap(80, 80).also { icons.put(iconKey, it) } }
            catch (removed: PackageManager.NameNotFoundException) { null }
            NativeAdminApp(app.packageName, app.label, choice.allowed, choice.managed, icon)
        }
    }

    suspend fun readDevice(): NativeAdminDevice = withContext(Dispatchers.IO) {
        val context = activity ?: return@withContext NativeAdminDevice()
        authorize() // optional apps and DNS status are Admin-only
        val policy = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val owner = policy.isDeviceOwnerApp(context.packageName)
        val arbor = isArborManaged(context)
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val access = Settings.Secure.getString(context.contentResolver, "enabled_accessibility_services").orEmpty()
        val notifications = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val home = context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val disk = StatFs(context.filesDir.absolutePath)
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        val usage = appOps.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == android.app.AppOpsManager.MODE_ALLOWED
        NativeAdminDevice(arbor, owner, activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE,
            listOf(
                NativePermissionRow("launcher", "Home launcher", home?.activityInfo?.packageName == context.packageName),
                NativePermissionRow("admin", "Kiosk admin", owner || policy.isAdminActive(OpenPanelDeviceAdminReceiver.getComponentName(context))),
                NativePermissionRow("wifi", "Wi-Fi & nearby", granted(context, Manifest.permission.ACCESS_FINE_LOCATION)),
                NativePermissionRow("bluetooth", "Bluetooth", Build.VERSION.SDK_INT < 31 || granted(context, Manifest.permission.BLUETOOTH_CONNECT)),
                NativePermissionRow("accessibility", "Accessibility service", access.contains(context.packageName)),
                NativePermissionRow("notifications", "Notification blocking", notifications.contains(context.packageName)),
                NativePermissionRow("overlay", "Display over other apps", Settings.canDrawOverlays(context)),
                NativePermissionRow("usage", "Usage access", usage),
                NativePermissionRow("write", "Modify system settings", Settings.System.canWrite(context)),
                NativePermissionRow("battery", "Unrestricted battery", power.isIgnoringBatteryOptimizations(context.packageName))),
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
            KioskState.isEffectiveVolumeLimitEnabled(context), KioskState.getEffectiveVolumeLimitPercent(context).coerceAtLeast(1),
            OptionalApps.installed(context).objects(), context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0).getString("notificationSoundId", "").orEmpty(),
            TabletPhotoStore(java.io.File(context.filesDir, "tablet-photos")).files().map { "photo:" + it.name.removeSuffix(".jpg") }, DnsStatus.read(context),
            memory.totalMem - memory.availMem, memory.totalMem, disk.totalBytes - disk.availableBytes, disk.totalBytes)
    }

    fun grant(key: String) {
        authorize()
        val context = requireNotNull(activity)
        require(!isArborManaged(context)) { "Managed by ArborXR" }
        DeviceGrants.grant(context, key)
    }

    suspend fun setVolume(enabled: Boolean, percent: Int) {
        authorize()
        val context = requireNotNull(activity)
        require(!managedSection("kiosk").has("volumeLimitPercent")) { "Managed volume" }
        KioskState.setVolumeLimitEnabled(context, enabled)
        KioskState.setVolumeLimitPercent(context, percent.coerceIn(1, 100))
        KioskVolumePolicy.enforceTarget(context)
    }

    suspend fun setMode(mode: String) {
        require(mode == "standalone" || mode == "companion")
        authorize()
        val context = requireNotNull(activity)
        require(!isArborManaged(context)) { "Managed by ArborXR" }
        write(mapOf("openpanel.appMode.v1" to mode))
        KioskState.setMode(context, mode)
    }

    suspend fun setKiosk(enabled: Boolean) = withContext(Dispatchers.Main) {
        authorize()
        val host = requireNotNull(activity)
        require(!isArborManaged(host)) { "Managed by ArborXR" }
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
            val done = { if (continuation.isActive) continuation.resumeWith(Result.success(Unit)) }
            val failed = { _: String, _: String -> if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Kiosk action unavailable"))) }
            if (enabled) KioskController.enable(host, ArrayList(), { done() }, failed)
            else KioskController.disable(host, { done() }, failed)
        }
    }

    fun openSystemSettings() {
        authorize()
        val context = requireNotNull(activity)
        require(!isArborManaged(context)) { "Managed by ArborXR" }
        DeviceGrants.openSystemSettings(context)
    }

    fun testVolume() { authorize(); DeviceSounds.testVolumeLimit(requireNotNull(activity)) }

    fun uninstallOptionalApp(id: String) { authorize(); OptionalApps.uninstall(requireNotNull(activity), id) }

    suspend fun setDnsFilterAlwaysOn(enabled: Boolean) = withContext(Dispatchers.IO) { authorize(); DnsStatus.setAlwaysOn(requireNotNull(activity), enabled) }

    fun openNetworkSettings(action: String) {
        authorize()
        val context = requireNotNull(activity)
        require(!isArborManaged(context)) { "Managed by ArborXR" }
        require(action in setOf(Settings.ACTION_VPN_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS))
        DeviceGrants.openNetworkSettings(context, action)
    }

    private fun granted(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    private fun isArborManaged(context: Context): Boolean = (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).isDeviceOwnerApp(NotificationBlockPolicy.ARBORXR_DPC_PACKAGE)
}

private fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { optString(it).takeIf(String::isNotEmpty) }


data class NativeAdminContent(val links: List<Pair<String, String>> = emptyList(), val catalogs: List<JSONObject> = emptyList(), val publications: List<JSONObject> = emptyList(), val channels: List<JSONObject> = emptyList())

object NativeAdminContentPolicy {
    val tabletIcons = listOf("cat", "dog", "rabbit", "bird", "fish", "rocket", "star", "sun", "moon", "flower", "tree", "car", "bike", "music", "gamepad", "palette")
    val tabletColors = listOf("#597a96", "#60877d", "#8a7396", "#ac7884", "#a17c59", "#8c8855", "#62718e", "#76777d")
    fun sources(local: JSONArray, managedChannels: List<JSONObject>?): JSONArray = JSONArray().apply {
        local.objects().filter { managedChannels == null || it.optString("kind") != "channel" }.forEach { put(it) }
        managedChannels?.forEach { put(it) }
    }

    fun youtube(input: String, title: String): JSONObject? {
        val text = input.trim()
        val url = text.toHttpUrlOrNull()
        val parts = url?.pathSegments?.filter { it.isNotEmpty() }.orEmpty()
        val host = url?.host.orEmpty()
        val youtubeHost = host == "youtube.com" || host.endsWith(".youtube.com")
        val video = Regex("[A-Za-z0-9_-]{11}")
        var kind = "video"
        var label = ""
        var source = ""
        var listType: String? = null
        if (url == null && video.matches(text)) { label = text; source = text }
        else if (host == "youtu.be") { label = parts.firstOrNull().orEmpty(); source = label }
        else if (youtubeHost) {
            when {
                parts.firstOrNull() == "playlist" -> { kind = "playlist"; label = url!!.queryParameter("list").orEmpty(); source = label; listType = "playlist"; if (!Regex("[A-Za-z0-9_-]{10,80}").matches(label)) return null }
                parts.firstOrNull() == "channel" -> { kind = "channel"; label = parts.getOrNull(1).orEmpty(); if (!Regex("UC[A-Za-z0-9_-]{22}").matches(label)) return null; source = "UU" + label.drop(2); listType = "playlist" }
                parts.firstOrNull()?.startsWith("@") == true -> { kind = "channel"; label = parts.first(); if (!Regex("@[^\\s/?#]{3,30}").matches(label)) return null; source = label.drop(1); listType = "user_uploads" }
                parts.firstOrNull() == "user" -> { kind = "channel"; label = parts.getOrNull(1).orEmpty(); if (!Regex("[A-Za-z0-9._-]{1,100}").matches(label)) return null; source = label; listType = "user_uploads" }
                else -> { label = url!!.queryParameter("v") ?: if (parts.firstOrNull() in setOf("embed", "shorts", "live")) parts.getOrNull(1).orEmpty() else ""; source = label }
            }
        } else return null
        if (kind == "video" && !video.matches(source)) return null
        return JSONObject().put("id", "$kind:$label").put("kind", kind).put("sourceId", source).put("sourceLabel", label)
            .put("title", title.trim().ifEmpty { "YouTube ${kind.replaceFirstChar(Char::titlecase)}" }.take(120)).put("addedAt", System.currentTimeMillis())
            .apply { listType?.let { put("listType", it) } }
    }
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
