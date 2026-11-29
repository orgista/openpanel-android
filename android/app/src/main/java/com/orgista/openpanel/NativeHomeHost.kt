package com.orgista.openpanel

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Defers catalogs, image loading and composition until Home is explicitly enabled. */
class NativeHomeSlot(activity: MainActivity) {
    private var host: NativeHomeHost? = null
    init {
        activity.lifecycleScope.launch {
            val runtime = PanelRuntime.get(activity)
            val initial = HomeHostPolicy.readInitial({ runtime.store.snapshot() }) { error ->
                Log.e("OpenPanel", "Home startup state unavailable; waiting for native state", error)
            } ?: runtime.store.state.first { it.loaded }
            runtime.store.state.first { it.loaded && it.nativeUi == initial.nativeUi }
            runtime.store.state.collect { panel ->
                val enabled = "home" in panel.nativeUi
                if (enabled && host == null) host = NativeHomeHost.install(activity)
                host?.surfaceChanged()
            }
        }
    }
    fun surfaceChanged(surface: String? = null) { host?.surfaceChanged(surface) }
    fun userActivity() { host?.userActivity() }
}

/** Home reads native state; other native surfaces own their navigation and gates. */
class NativeHomeHost private constructor(private val activity: MainActivity) {
    private val runtime = PanelRuntime.get(activity)
    private val repository = HomeRepository(activity.applicationContext)
    private val artworkLoader = HomeArtworkLoader.create(activity)
    private val updates = Channel<Unit>(Channel.CONFLATED)
    private var visible by mutableStateOf(false)
    private var ready = false
    private val status = NativeHomeStatus(activity.applicationContext)
    private val orchestration = NativeHomeOrchestration(activity)
    private var pendingLaunch: HomeTile? = null
    private var pendingRequest: String? = null
    private val view = ComposeView(activity)
    private var state by mutableStateOf(HomeState())
    private var wallpaper by mutableStateOf<Bitmap?>(null)
    private var wallpaperUrl: String? = null
    private val surface = HomeSurfaceRevision()
    private val surfaceRevision get() = surface.revision
    private var currentHome = false

    init {
        val television = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
        view.id = R.id.native_home
        view.visibility = View.GONE
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        content.addView(view, minOf(1, content.childCount),
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.setContent {
            val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            if (visible) saved.SaveableStateProvider("home") { NativeHomeScreen(state, if (television) true else null, wallpaper, active = true, artworkLoader = artworkLoader, onReady = {
                if (!ready && view.visibility == View.VISIBLE) { ready = true; orchestration.homeReady() }
            }, onLaunch = ::launch, onSettings = { openSettings() },
                onWifi = { openSettings("wifi") },
                onBluetooth = { openSettings("bluetooth") },
                onWeather = ::userActivity) }
        }
        activity.lifecycleScope.launch { runtime.nativeActions.collect(::parentResult) }
        val packages = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                repository.invalidateCatalog()
                surfaceChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED); addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(activity, packages, filter, ContextCompat.RECEIVER_EXPORTED)
        val libraryChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            surfaceChanged()
        }
        var listeningToLibrary = false
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { activity.unregisterReceiver(packages)
                if (listeningToLibrary) repository.library.removeListener(libraryChanges)
                artworkLoader.shutdown()
                pendingRequest?.let(runtime::cancelPinRequest)
                if (pendingLaunch != null) runtime.pin.clearAdminSession()
                updates.close() }
        })
        activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { repository.read(JSONObject()) }
                repository.library.addListener(libraryChanges)
                listeningToLibrary = true
            }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { fallback(error) }
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch { runtime.store.state.collect { surfaceChanged() } }
                launch {
                    kotlinx.coroutines.flow.combine(runtime.store.state, kotlinx.coroutines.flow.flow {
                        while (true) { emit(Unit); kotlinx.coroutines.delay(60_000) }
                    }) { panel, _ -> panel }.collect { panel ->
                        try {
                            if (panel.loaded && panel.imported && "home" in panel.nativeUi) withContext(Dispatchers.IO) {
                                repository.weather.refresh(panel)
                                repository.youtube.refresh(panel, ManagedSettingsFile.acceptedSettings())
                            }
                            surfaceChanged()
                        } catch (error: CancellationException) { throw error }
                        catch (error: Exception) { fallback(error) }
                    }
                }
                launch { runtime.gate.surface.collect { surfaceChanged() } }
                launch { runtime.pinRequest.collect { surfaceChanged() } }
                launch { runtime.settingsRoute.collect { surfaceChanged() } }
                launch { runtime.nativeManagedReady.collect { surfaceChanged() } }
                launch {
                    while (true) { surfaceChanged(); kotlinx.coroutines.delay(5_000) }
                }
                surfaceChanged()
                try { for (update in updates) refresh() }
                finally { show(false) }
            }
        }
    }

    fun surfaceChanged(surface: String? = null) {
        this.surface.update(surface, sessionAllowsHome())
        if ("home" !in runtime.store.state.value.nativeUi || surface != null && surface != "home") {
            currentHome = false
            show(false)
        }
        updates.trySend(Unit)
    }

    private suspend fun refresh() {
        val revision = surfaceRevision
        if ("home" !in runtime.store.state.value.nativeUi) { show(false); return }
        try {
            val snapshot = snapshot()
            if (revision != surfaceRevision) return
            currentHome = snapshot.optBoolean("home") && sessionAllowsHome()
            if (!currentHome) {
                show(false)
                return
            }
            val next = withContext(Dispatchers.IO) { repository.read(snapshot, runtime.store.state.value) }
            if (revision != surfaceRevision) return
            state = next
            if (state.wallpaperUrl != wallpaperUrl) {
                wallpaperUrl = state.wallpaperUrl
                wallpaper = withContext(Dispatchers.IO) { loadWallpaper(wallpaperUrl) }
            }

            if (revision != surfaceRevision) return
            show(true)
            orchestration.clearActionError()
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { fallback(error) }
    }

    private fun fallback(error: Exception) {
        Log.e("OpenPanel", "Native Home could not complete the action", error)
        orchestration.reportError()
    }

    private suspend fun snapshot(): JSONObject {
        val panel = withContext(Dispatchers.IO) { runtime.store.snapshot() }
        val snapshot = HomeSnapshot.native(panel, runtime.gate.surface.value, runtime.pinRequest.value != null,
            runtime.settingsRoute.value.open, runtime.nativeManagedReady.value)
        return withContext(Dispatchers.IO) { status.apply(snapshot) }
    }

    private fun sessionAllowsHome(): Boolean = "home" in runtime.store.state.value.nativeUi &&
        runtime.gate.surface.value == SessionSurface.Home && runtime.pinRequest.value == null && !runtime.settingsRoute.value.open

    private fun show(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        if (view.visibility == visibility) return
        this.visible = visible
        view.visibility = visibility
    }

    private suspend fun parentResult(result: NativeSessionAction) {
        if (result.requestId == null || result.requestId != pendingRequest) return
        val tile = pendingLaunch
        pendingLaunch = null; pendingRequest = null
        try {
            if (result.action != "authenticated" || tile == null || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            runtime.pinRequest.first { it == null }
            kotlinx.coroutines.withTimeoutOrNull(2500) { runtime.gate.surface.first { it == SessionSurface.Home } } ?: return
            val panel = withContext(Dispatchers.IO) { runtime.store.snapshot() }
            val approved = withContext(Dispatchers.IO) { repository.read(HomeSnapshot.withPanel(JSONObject(), panel), panel) }
            val current = approved.sections.flatMap { it.tiles }.firstOrNull { it.id == tile.id && it.packageName == tile.packageName }
            if (current?.packageName != null && runtime.pin.adminSessionActive() && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !runtime.settingsRoute.value.open && !NativeOnboardingPolicy.required(panel, runtime.readNative().managementMode)) {
                AppLauncher.launch(activity, current.packageName, true)
            }
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { fallback(error) }
        finally { runtime.pin.clearAdminSession(); surfaceChanged() }
    }

    private var launching = false
    private fun launch(tile: HomeTile) {
        userActivity()
        activity.lifecycleScope.launch {
            if (launching) return@launch
            launching = true
            try {
                val revision = surfaceRevision
                val fresh = snapshot()
                if (!fresh.optBoolean("home") || !sessionAllowsHome()) { surfaceChanged(); return@launch }
                val panel = runtime.store.state.value
                val approved = withContext(Dispatchers.IO) { repository.read(fresh, panel) }
                val current = approved.sections.flatMap { it.tiles }.firstOrNull { it.id == tile.id } ?: return@launch
                if (current.action != tile.action || current.packageName != tile.packageName) return@launch
                val stillHome = snapshot().optBoolean("home") && sessionAllowsHome()
                if (!stillHome) { surfaceChanged(); return@launch }
                if (revision != surfaceRevision) { surfaceChanged(); return@launch }
                if (tile.packageName != null) {
                    try {
                        AppLauncher.launchFromHome(activity, tile.packageName, HomeMotion.enabled(activity))
                    } catch (error: AppLauncher.AdminRequired) {
                        runtime.homeParentBackdrop = NativeHomeBackdrop.capture(view)
                        pendingLaunch = current
                        pendingRequest = "home-launch:${java.util.UUID.randomUUID()}"
                        runtime.requestPin("admin", requireNotNull(pendingRequest))
                        show(false)
                    }
                } else when (val action = current.action) {
                    is HomeAction.Publication -> {
                        val file = withContext(Dispatchers.IO) { repository.library.publicationFile(repository.library.publication(action.id)) }
                        if (file == null) { surfaceChanged(); return@launch }
                        if (revision != surfaceRevision || !sessionAllowsHome()) return@launch
                        withContext(Dispatchers.IO) { repository.library.recordOpened(action.id) }
                        activity.startActivity(Intent(activity, LibraryReaderActivity::class.java).putExtra(LibraryReaderActivity.EXTRA_PUBLICATION_ID, action.id))
                    }
                    HomeAction.BrowseLibrary -> activity.startActivity(Intent(activity, CatalogBrowserActivity::class.java))
                    is HomeAction.YouTube -> {
                        if (!withContext(Dispatchers.IO) { repository.youtube.approved(action, runtime.store.snapshot(), ManagedSettingsFile.acceptedSettings()) }) return@launch
                        if (revision != surfaceRevision || !sessionAllowsHome()) return@launch
                        activity.nativeYouTube().open(action, repository.youtube)
                    }
                    is HomeAction.Link -> activity.startActivity(Intent(activity, ManagedLinkActivity::class.java).setData(Uri.parse(action.url)))
                    HomeAction.Quiz -> { runtime.openHomeQuiz(); show(false) }
                    null -> Unit
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { fallback(error) }
            finally { launching = false }
        }
    }

    private fun openSettings(section: String = "wifi") {
        userActivity()
        runtime.settingsRoute.value = NativeSettingsRoute(true, section)
        show(false)
    }

    fun userActivity() {
        if (view.visibility == View.VISIBLE && currentHome) runtime.userActivity()
    }

    private fun loadWallpaper(url: String?): Bitmap? {
        val display = activity.resources.displayMetrics
        val bounds = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
            activity.windowManager.currentWindowMetrics.bounds else null
        return url?.let { loadImage(it, bounds?.width() ?: display.widthPixels, bounds?.height() ?: display.heightPixels) }
    }

    private fun loadImage(url: String, width: Int, height: Int): Bitmap? {
        val uri = Uri.parse(url)
        val path = uri.path.orEmpty()
        return try {
            when {
                uri.host == null && path.startsWith("/wallpapers/") -> decodeImage(width, height) { activity.assets.open(path.removePrefix("/")) }
                uri.scheme == "file" -> {
                    val file = File(path)
                    val managed = ManagedSettingsFile.read(activity).optString("folderPath").takeIf { it.isNotEmpty() }?.let(::File)
                    val owned = listOfNotNull(activity.filesDir, activity.getExternalFilesDir(null), managed)
                    if (owned.none { file.canonicalPath.startsWith(it.canonicalPath + "/") }) return null
                    decodeImage(width, height) { file.inputStream() }
                }
                else -> null
            }
        } catch (error: java.io.IOException) {
            Log.w("OpenPanel", "Native Home image unavailable", error)
            null
        } catch (error: SecurityException) {
            Log.w("OpenPanel", "Native Home image unavailable", error)
            null
        } catch (error: IllegalArgumentException) {
            Log.w("OpenPanel", "Native Home image could not be decoded", error)
            null
        }
    }

    private fun decodeImage(width: Int, height: Int, open: () -> java.io.InputStream): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val sample = HomeImagePolicy.sample(options.outWidth, options.outHeight, width, height, true)
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        val decoded = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val scale = maxOf(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
        val sourceWidth = width / scale
        val sourceHeight = height / scale
        val left = (decoded.width - sourceWidth) / 2f
        val top = (decoded.height - sourceHeight) / 2f
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { target ->
            android.graphics.Canvas(target).drawBitmap(decoded,
                android.graphics.Rect(left.toInt(), top.toInt(), (left + sourceWidth).toInt(), (top + sourceHeight).toInt()),
                android.graphics.Rect(0, 0, width, height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            decoded.recycle()
        }
    }

    companion object {
        @JvmStatic fun install(activity: MainActivity): NativeHomeHost? {
            return try { NativeHomeHost(activity) }
                catch (error: Exception) { Log.e("OpenPanel", "Native Home unavailable", error); null }
        }
    }
}
