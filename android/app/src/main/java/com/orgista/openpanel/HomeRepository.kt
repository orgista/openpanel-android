package com.orgista.openpanel

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.graphics.Bitmap
import java.text.Collator
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

data class HomeApp(val packageName: String, val label: String, val system: Boolean, val permitted: Boolean)
data class HomeSeason(val from: String, val wallpapers: List<String>)

object HomePolicy {
    fun approved(
        installed: List<HomeApp>, standalone: Boolean, managed: Boolean,
        hidden: Set<String>, allowed: Set<String>?, managedHidden: Set<String>,
    ): List<HomeApp> {
        val userApps = installed.filter { !it.system && LaunchableAppCatalog.isVisiblePackage(it.packageName) }
        val permitted = if (standalone) userApps else userApps.filter { it.permitted }
        val eligible = if (!standalone && !managed && permitted.isEmpty()) userApps else permitted
        val collator = Collator.getInstance()
        return eligible.filter {
            it.packageName !in managedHidden && (allowed?.contains(it.packageName) ?: (it.packageName !in hidden))
        }.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    fun wallpaper(id: String, seasons: List<HomeSeason>, date: LocalDate): String {
        if (!id.startsWith("season:")) return id
        val slot = id.removePrefix("season:").takeIf { it.matches(Regex("\\d+")) }?.toLongOrNull() ?: return "mist"
        if (slot > 9_007_199_254_740_991L) return "mist"
        val today = String.format(java.util.Locale.ROOT, "%02d-%02d", date.monthValue, date.dayOfMonth)
        val sorted = seasons.sortedBy { it.from }
        val season = sorted.lastOrNull { it.from <= today } ?: sorted.lastOrNull() ?: return "mist"
        return season.wallpapers.takeIf { it.isNotEmpty() }?.let { it[(slot % it.size).toInt()] } ?: "mist"
    }

    fun timeSummary(usedMs: Long, earned: Int, earnedDay: String, usageDay: String, cap: Int): String {
        val minutes = if (earnedDay == usageDay) earned.coerceIn(0, cap.coerceAtLeast(0)) else 0
        return "Today ${usedMs.coerceAtLeast(0) / 60_000} min · Earned today $minutes min"
    }
}

data class HomeTile(val id: String, val title: String, val packageName: String? = null, val icon: Bitmap? = null, val artworkUrl: String? = null, val kind: String = "app", val action: HomeAction? = null, val symbol: String = kind, val subtitle: String = "", val duration: Int? = null, val progress: Float = 0f)
data class HomeSection(val id: String, val title: String, val tiles: List<HomeTile>)
data class HomeState(
    val loading: Boolean = true,
    val sections: List<HomeSection> = emptyList(),
    val standalone: Boolean = false,
    val tabletName: String = "",
    val wallpaperId: String = "mist",
    val wallpaperUrl: String? = null,
    val timeSummary: String = "",
    val weather: String = "",
    val wifi: String = "",
    val bluetooth: String = "",
    val battery: String = "",
    val weatherHours: List<String> = emptyList(),
    val weatherPending: Boolean = false,
    val weatherPhase: String = "day",
    val profileIcon: String = "rocket",
    val weatherHourSymbols: List<String> = emptyList(),
    val weatherDetail: WeatherDetail? = null,
)

object HomeSnapshot {
    fun native(panel: PanelState, gate: SessionSurface, pinRequested: Boolean, settingsOpen: Boolean, managedReady: Boolean = true): JSONObject {
        val snapshot = withPanel(JSONObject(), panel)
        val configured = snapshot.optBoolean("configured")
        return snapshot.put("home", panel.loaded && panel.imported && "home" in panel.nativeUi && configured &&
            gate == SessionSurface.Home && !pinRequested && !settingsOpen && managedReady)
    }

    fun withPanel(web: JSONObject, panel: PanelState): JSONObject {
        val snapshot = JSONObject(web.toString())
        if (!panel.loaded || !panel.imported) return snapshot.put("home", false)
        for ((field, key) in mapOf(
            "settings" to "openpanel.adminSettings.v1", "limits" to "openpanel.time-limits.v1",
            "usage" to "openpanel.time-usage.v1", "earned" to "openpanel.earned-time.v1",
        )) {
            snapshot.put(field, JSONObject(panel.values[key] ?: "{}"))
        }
        val mode = panel.values["openpanel.appMode.v1"]
        return snapshot.put("appMode", mode)
            .put("configured", if (mode == "standalone") panel.values["openpanel.standalone.onboarded.v1"] == "1"
                else mode == "companion" && !panel.values["openpanel.admin.v1"].isNullOrEmpty())
            .put("childPinConfigured", !panel.values["openpanel.kid-pin.v1"].isNullOrEmpty())
    }
}

/** Combines native app and content catalogs with PanelStore policy. */
class HomeRepository(private val context: Context) {
    val library by lazy { LibraryRepository(context) }
    val weather by lazy { WeatherRepository(PanelRuntime.get(context).store) }
    val youtube by lazy { YouTubeShelfRepository(cacheFile = java.io.File(context.cacheDir, "youtube-shelf.json")) }
    private val television get() = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION

    private var cachedApps: List<InstalledAppsRepository.App> = emptyList()
    private val icons = mutableMapOf<String, Bitmap>()
    private var catalogDirty = true

    @Synchronized fun invalidateCatalog() { catalogDirty = true }

    @Synchronized fun read(snapshot: JSONObject, panel: PanelState = PanelState()): HomeState {
        if (catalogDirty) {
            cachedApps = InstalledAppsRepository.read(context)
            val keys = cachedApps.map { "${it.packageName}:${it.lastUpdateTime}" }.toSet()
            icons.keys.retainAll(keys)
            catalogDirty = false
        }
        val local = snapshot.optJSONObject("settings") ?: JSONObject()
        val managed = ManagedSettingsFile.acceptedSettings()
        val apps = managed?.optJSONObject("apps")
        val standalone = snapshot.optString("appMode", KioskState.getMode(context)) == KioskState.MODE_STANDALONE
        val policy = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager?
        val arbor = policy?.isDeviceOwnerApp("app.xrdm.client") == true
        val approved = HomePolicy.approved(
            cachedApps.map { HomeApp(it.packageName, it.label, it.system, it.lockTaskPermitted) },
            standalone, arbor, strings(local.optJSONArray("hiddenAppIds")).toSet(),
            apps?.optJSONArray("allowed")?.let { strings(it).toSet() }, strings(apps?.optJSONArray("hidden")).toSet(),
        )
        val catalog = cachedApps.associateBy { it.packageName }
        val appTiles = approved.map { app ->
            HomeTile(app.packageName, app.label, app.packageName, icons.getOrPut(catalog.getValue(app.packageName).let { "${it.packageName}:${it.lastUpdateTime}" }) { icon(app.packageName) })
        }
        val sections = mutableListOf<HomeSection>()
        if (appTiles.isNotEmpty()) sections += HomeSection("apps", "Apps & Games", appTiles)
        val quizzes = NativeQuizRepository(PanelRuntime.get(context).store).sets(panel)
        val limits = JSONObject(panel.values["openpanel.time-limits.v1"] ?: "{}")
        val earnedToday = JSONObject(panel.values["openpanel.earned-time.v1"] ?: "{}")
        val quizCap = managed?.optJSONObject("timeLimits")?.optInt("earnedCapMinutes", limits.optInt("earnedCapMinutes", 60)) ?: limits.optInt("earnedCapMinutes", 60)
        if (quizzes.isNotEmpty() && earnedToday.optInt("awardedMinutes") < quizCap) {
            sections += HomeSection("learning", "Learning", listOf(HomeTile("quiz", "Quiz", kind = "learning", action = HomeAction.Quiz)))
        }
        val links = managed?.optJSONArray("links")?.let { array -> (0 until array.length()).map { array.getJSONObject(it).let { link -> link.getString("url") to link.getString("title") } } }
            ?: LocalLinks.decode(LocalLinks.load(context)).map { it[0] to it[1] }
        if (links.isNotEmpty()) sections += HomeSection("links", "Links", links.distinctBy { it.first }.map { (url, title) -> HomeTile("link:$url", title, kind = "link", action = HomeAction.Link(url)) })
        val libraryEnabled = managed?.optJSONObject("kiosk")?.optBoolean("library", local.optBoolean("libraryEnabled")) ?: local.optBoolean("libraryEnabled")
        LibraryShelfPolicy.section(library.availablePublications(), libraryEnabled)?.let { sections += it }
        sections += youtube.sections(panel, managed, HomeLayoutPolicy.television(television, BuildConfig.DEBUG, context.resources.configuration.screenWidthDp, context.resources.configuration.screenHeightDp))
        val tablet = NativeManagedPreferences.tablet(managed)
        val seasons = managed?.optJSONArray("seasons") ?: JSONArray()
        val seasonal = (0 until seasons.length()).map { seasons.getJSONObject(it) }.map {
            HomeSeason(it.optString("from"), strings(it.optJSONArray("wallpapers")))
        }
        val localWallpaper = local.optString("wallpaperId", "mist")
        val wallpaper = HomePolicy.wallpaper(localWallpaper, seasonal, LocalDate.now())
        val usage = snapshot.optJSONObject("usage") ?: JSONObject()
        val earned = snapshot.optJSONObject("earned") ?: JSONObject()
        val localCap = snapshot.optJSONObject("limits")?.optInt("earnedCapMinutes", 60) ?: 60
        val cap = managed?.optJSONObject("timeLimits")?.optInt("earnedCapMinutes", localCap) ?: localCap
        val today = java.util.Calendar.getInstance()
        val day = "${today.get(java.util.Calendar.YEAR)}-${today.get(java.util.Calendar.MONTH)}-${today.get(java.util.Calendar.DAY_OF_MONTH)}"
        val budgetKey = if (today.get(java.util.Calendar.DAY_OF_WEEK) in setOf(java.util.Calendar.SATURDAY, java.util.Calendar.SUNDAY)) "weekendMinutes" else "weekdayMinutes"
        val budget = managed?.optJSONObject("timeLimits")?.optInt(budgetKey,
            snapshot.optJSONObject("limits")?.optInt(budgetKey) ?: 0) ?: snapshot.optJSONObject("limits")?.optInt(budgetKey) ?: 0
        val earnedNow = if (earned.optString("day") == day) earned.optInt("minutes").coerceIn(0, cap.coerceAtLeast(0)) else 0
        val limited = budget > 0 && !(usage.optString("day") == day && usage.optBoolean("endedForDay"))
        val summary = if (snapshot.optBoolean("showTimeSummary") && (limited || earnedNow > 0)) HomePolicy.timeSummary(
            if (usage.optString("day") == day) usage.optLong("usedMs") else 0, earnedNow, day, day, cap) else ""
        val forecast = weather.view(panel)
        return HomeState(false, sections, standalone,
            tablet.optString("tabletName", local.optString("tabletName")),
            wallpaper, wallpaperFile(wallpaper),
            summary, forecast.summary, snapshot.optString("wifi"), snapshot.optString("bluetooth"), snapshot.optString("battery"),
            forecast.hours, forecast.pending, forecast.phase, tablet.optString("tabletIcon", local.optString("tabletIcon", "rocket")), forecast.symbols, forecast.detail)
    }

    private fun wallpaperFile(id: String): String? {
        try {
            val file = when {
                id.matches(Regex("photo:[0-9a-f-]{36}")) -> java.io.File(context.filesDir, "tablet-photos/${id.removePrefix("photo:")}.jpg")
                id.startsWith("file:") && ManagedWallpaperFiles.validName(id.removePrefix("file:")) -> {
                    val folder = ManagedSettingsFile.read(context).optString("folderPath")
                    if (folder.isEmpty()) return null
                    java.io.File(folder, id.removePrefix("file:")).takeIf { it.canonicalFile.parentFile == java.io.File(folder).canonicalFile }
                }
                else -> null
            }
            if (file != null) return file.takeIf { it.isFile && it.canRead() }?.let { "${it.toURI()}?v=${it.lastModified()}-${it.length()}" }
            val asset = "$id.jpg".takeIf { id.matches(Regex("[a-z0-9]+")) && context.assets.list("wallpapers")?.contains(it) == true }
            return asset?.let { "/wallpapers/$it" }
        } catch (error: java.io.IOException) {
            android.util.Log.w("OpenPanel", "Wallpaper unavailable", error)
            return null
        } catch (error: SecurityException) {
            android.util.Log.w("OpenPanel", "Wallpaper unavailable", error)
            return null
        }
    }

    private fun icon(pkg: String): Bitmap {
        val drawable = InstalledAppsRepository.icon(context.packageManager, context.packageManager.getApplicationInfo(pkg, 0))
        return HomeAppIcon.render(drawable)
    }

    private fun strings(array: JSONArray?): List<String> = array?.let { (0 until it.length()).map(it::getString) } ?: emptyList()
}
