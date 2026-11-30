package com.orgista.openpanel

import android.content.res.Configuration
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Settings that shape playback: same names and managed overrides as managedKioskSettings in the web UI. */
data class YouTubeKioskSettings(val allowSameChannelRecommendations: Boolean, val recommendAfter: Int, val autoplayNext: Boolean) {
    companion object {
        fun read(state: PanelState, managed: JSONObject?): YouTubeKioskSettings {
            val local = try { JSONObject(state.values["openpanel.adminSettings.v1"] ?: "{}") } catch (_: org.json.JSONException) { JSONObject() }
            val kiosk = managed?.optJSONObject("kiosk") ?: JSONObject()
            return YouTubeKioskSettings(
                kiosk.optBoolean("youtubeSameChannelRecommendations", local.optBoolean("allowSameChannelRecommendations", true)),
                kiosk.optInt("youtubeRecommendAfter", local.optInt("recommendAfter", 5)),
                kiosk.optBoolean("youtubeAutoplay", local.optBoolean("autoplayNext", false)))
        }
    }
}

/** Which surfaces close playback, as App.tsx clears playingYouTube and the channel browser. */
object NativeYouTubePolicy {
    fun closesForGate(surface: SessionSurface, pinRequested: Boolean): Boolean =
        pinRequested || surface == SessionSurface.TimeLock || surface == SessionSurface.Quiz || surface == SessionSurface.Sleep || surface == SessionSurface.Pin

    /** Web surfaces while the WebView still runs beside native Home; sleep keeps playing unless a kid PIN locks it. */
    fun closesForWebSurface(surface: String?, kidPinConfigured: Boolean): Boolean = when (surface) {
        "pin", "time-lock", "quiz", "admin", "onboarding" -> true
        "sleep" -> kidPinConfigured
        else -> false
    }
}

/**
 * Native YouTube: the channel browser and the player, over MainActivity's content. The player page lives in an
 * isolated WebView (YouTubePlayerWebView); everything around it is Compose. Works without the app's WebView.
 */
class NativeYouTubeHost(private val activity: MainActivity) {
    private val runtime = PanelRuntime.get(activity)
    private val repository = NativeYouTubeRepository(runtime.store, runtime::effectiveLimits)
    private val pages = YouTubeChannelPages()
    private val imageLoader = HomeArtworkLoader.create(activity)
    private val television = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
    private val touch = !television
    private var shelves: YouTubeShelfRepository? = null
    private var browser by mutableStateOf<YouTubeBrowserUi?>(null)
    private var player by mutableStateOf<YouTubePlayerUi?>(null)
    private var settings by mutableStateOf(YouTubeKioskSettings(true, 5, false))
    private var fullscreen: Pair<View, WebChromeClient.CustomViewCallback>? = null
    private var webView: WebView? = null
    private var playback: Job? = null
    private var tracker: YouTubeWatchTracker? = null
    private var lastSample: YouTubeWatchTracker.Sample? = null
    private val browserVideos = mutableMapOf<String, String>()
    private var lastActivity = 0L
    private val cover = object : FrameLayout(activity) {
        // Remote focus stays inside the open player or browser instead of reaching Home underneath.
        override fun focusSearch(focused: View?, direction: Int): View? =
            super.focusSearch(focused, direction)?.takeIf { isDescendant(it) } ?: focused
        private fun isDescendant(view: View): Boolean {
            var current: View? = view
            while (current != null) { if (current === this) return true; current = current.parent as? View }
            return false
        }
    }
    val open: Boolean get() = browser != null || player != null

    init {
        cover.visibility = View.GONE
        cover.isClickable = true
        cover.contentDescription = "YouTube"
        cover.id = R.id.native_youtube
        activity.findViewById<FrameLayout>(android.R.id.content).addView(cover, ViewGroup.LayoutParams(-1, -1))
        val view = ComposeView(activity)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        cover.addView(view, ViewGroup.LayoutParams(-1, -1))
        view.setContent {
            CompositionLocalProvider(LocalHomeImageLoader provides imageLoader) {
                MaterialTheme {
                    if (open) BackHandler(onBack = ::back)
                    browser?.let { ui -> NativeYouTubeChannelBrowser(ui, touch, player == null, ::closeBrowser, { load(ui, true) }, { loadMore(ui) }) { index, video -> playFromBrowser(ui, index, video) } }
                    player?.let { ui ->
                        NativeYouTubePlayerScreen(ui, touch, settings.autoplayNext, { modifier ->
                            AndroidView({ context -> createPlayerView(context, ui) }, modifier, onRelease = { view -> view.stopLoading(); view.destroy(); if (webView === view) webView = null },
                                update = { view -> ui.override?.let { id -> if (view.tag != id) { view.tag = id; YouTubePlayerWebView.load(view, YouTubePlayable("video", id, ui.title), touch, null) } } })
                        }, ::closePlayer, ::fullScreen, { video -> playRelated(ui, video) }, ::playUpNext)
                    }
                }
            }
        }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { webView?.onResume() }
            override fun onStop(owner: LifecycleOwner) {
                webView?.onPause()
                activity.lifecycleScope.launch { flush() }
            }
            override fun onDestroy(owner: LifecycleOwner) { playback?.cancel(); imageLoader.shutdown() }
        })
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(runtime.gate.surface, runtime.pinRequest, runtime.store.state) { surface, pin, state -> Triple(surface, pin, state) }.collect { (surface, pin, state) ->
                    settings = YouTubeKioskSettings.read(state, ManagedSettingsFile.acceptedSettings())
                    if (open && ("youtube" !in state.nativeUi || NativeYouTubePolicy.closesForGate(surface, pin != null))) closeAll()
                }
            }
        }
    }

    private fun createPlayerView(context: android.content.Context, ui: YouTubePlayerUi): WebView =
        YouTubePlayerWebView.create(context, ::customView).also { view ->
            webView = view
            YouTubePlayerWebView.load(view, ui.playable, touch, ui.resume)
        }

    /** Opens what a native Home YouTube tile names, after Home re-checked its approval. */
    fun open(action: HomeAction.YouTube, shelves: YouTubeShelfRepository) {
        this.shelves = shelves
        val source = action.source
        when {
            action.channelId != null -> startPlayer(YouTubePlayable("video", source.sourceId, source.title, channelId = action.channelId, approvalId = action.approvalId.orEmpty()))
            source.kind == "channel" -> openBrowser(source)
            else -> startPlayer(YouTubePlayable(source.kind, source.sourceId, source.displayTitle, source.listType, source.channelId, approvalId = source.id))
        }
    }

    private fun openBrowser(channel: YouTubeShelfSource) {
        Log.i("OpenPanel", "YouTube channel browser opened")
        val ui = YouTubeBrowserUi(channel)
        browser = ui
        show()
        load(ui, false)
    }

    private fun load(ui: YouTubeBrowserUi, refresh: Boolean) {
        val generation = ui.generation + 1
        ui.generation = generation
        ui.loadingMore = false; ui.loadMoreError = null; ui.nextPageToken = null; ui.loading = true; ui.error = null; ui.lastPlayedIndex = 0
        activity.lifecycleScope.launch {
            try {
                ui.progress = repository.progress()
                val page = withContext(Dispatchers.IO) { pages.first(ui.channel.channelId, refresh, cache = touch) }
                if (ui.generation != generation) return@launch
                page.videos.forEach { browserVideos[it.videoId] = ui.channel.channelId }
                ui.videos = page.videos; ui.nextPageToken = page.nextPageToken; ui.catalogSource = page.catalogSource
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (ui.generation != generation) return@launch
                ui.videos = emptyList(); ui.error = YouTubePlayback.readableFeedError(error.message)
                Log.w("OpenPanel", "YouTube channel videos failed to load", error)
            } finally { if (ui.generation == generation) ui.loading = false }
        }
    }

    private fun loadMore(ui: YouTubeBrowserUi) {
        val token = ui.nextPageToken ?: return
        if (ui.loadingMore || ui.loading || ui.error != null) return
        val generation = ui.generation
        ui.loadingMore = true; ui.loadMoreError = null
        activity.lifecycleScope.launch {
            try {
                val page = withContext(Dispatchers.IO) { pages.next(ui.channel.channelId, token) }
                if (ui.generation != generation) return@launch
                page.videos.forEach { browserVideos[it.videoId] = ui.channel.channelId }
                ui.videos = YouTubePlayback.mergeChannelVideos(ui.videos, page.videos)
                ui.nextPageToken = page.nextPageToken; ui.catalogSource = page.catalogSource
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (ui.generation != generation) return@launch
                ui.loadMoreError = YouTubePlayback.readableFeedError(error.message)
                Log.w("OpenPanel", "Older YouTube channel videos failed to load", error)
            } finally { if (ui.generation == generation) ui.loadingMore = false }
        }
    }

    private fun playFromBrowser(ui: YouTubeBrowserUi, index: Int, video: YouTubeChannelVideo) {
        ui.lastPlayedIndex = maxOf(0, index)
        activity.lifecycleScope.launch {
            val state = runtime.store.snapshot()
            val managed = ManagedSettingsFile.acceptedSettings()
            val approved = (shelves ?: YouTubeShelfRepository()).sources(state, managed).any { it.id == ui.channel.id && it.channelId == ui.channel.channelId }
            if (!approved || browserVideos[video.videoId] != ui.channel.channelId || browser !== ui) return@launch
            val rewards = try { JSONObject(state.values[NativeYouTubeRepository.REWARDS] ?: "{}") } catch (_: org.json.JSONException) { JSONObject() }
            startPlayer(YouTubePlayable("video", video.videoId, video.title, channelId = ui.channel.channelId,
                rewardChannelId = ui.channel.channelId.takeIf { rewards.optInt(ui.channel.id) > 0 }, approvalId = ui.channel.id))
        }
    }

    private fun playUpNext(video: YouTubeShelfVideo) {
        val shelves = shelves ?: return
        activity.lifecycleScope.launch {
            val state = runtime.store.snapshot()
            val managed = ManagedSettingsFile.acceptedSettings()
            val channel = withContext(Dispatchers.IO) { shelves.channelFor(video.videoId, state, managed) } ?: return@launch
            if (NativeYouTubePolicy.closesForGate(runtime.gate.surface.value, runtime.pinRequest.value != null)) return@launch
            startPlayer(YouTubePlayable("video", video.videoId, video.title, channelId = channel.channelId, approvalId = channel.id))
        }
    }

    private fun startPlayer(playable: YouTubePlayable) {
        stopPlayback()
        activity.lifecycleScope.launch {
            Log.i("OpenPanel", "YouTube playback opened kind=${playable.kind}")
            val ui = YouTubePlayerUi(playable)
            repository.newSession()
            val progress = repository.progress()
            ui.progress = progress
            if (touch) progress[playable.sourceId]?.let { saved ->
                val ratio = saved.position / saved.duration
                if (ratio > .05 && ratio < .9) ui.resume = saved.position
            }
            tracker = YouTubeWatchTracker(playable, trackProgress = touch, rewards = true)
            lastSample = null
            player = ui
            show()
            playback = activity.lifecycleScope.launch { run(ui) }
        }
    }

    private suspend fun run(ui: YouTubePlayerUi) {
        val allowSame = !touch && settings.allowSameChannelRecommendations
        val channelId = if (allowSame && ui.playable.kind == "channel") ui.playable.channelId else ""
        if (channelId.isNotEmpty()) activity.lifecycleScope.launch {
            try {
                val page = withContext(Dispatchers.IO) { pages.first(channelId, cache = false) }
                if (player === ui) { ui.relatedTitle = page.channelTitle.trim(); ui.related = page.videos.take(12) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { if (player === ui) ui.related = emptyList() }
        }
        if (touch) refreshUpNext(ui)
        var lastTick = 0L
        var lastFlush = SystemClock.elapsedRealtime()
        var readyTitle = false
        while (player === ui) {
            delay(500)
            val view = webView ?: continue
            val poll = kotlinx.coroutines.suspendCancellableCoroutine<YouTubePlayerPoll?> { continuation ->
                YouTubePlayerWebView.poll(view) { if (continuation.isActive) continuation.resumeWith(Result.success(it)) }
            } ?: continue
            if (player !== ui) break
            val now = SystemClock.elapsedRealtime()
            for (event in poll.events) when (event.type) {
                "state" -> event.sample?.let { sample -> if (!state(ui, event.data, sample, now)) return }
                "error" -> Log.w("OpenPanel", "YouTube player reported an error code=${event.data}")
                "api-error" -> Log.w("OpenPanel", "Enhanced YouTube controls unavailable")
            }
            val sample = poll.sample
            if (poll.ready && sample != null) {
                lastSample = sample
                if (!readyTitle && sample.title.isNotEmpty()) { ui.title = sample.title; readyTitle = true }
                if (now - lastTick >= 1000) { lastTick = now; apply(ui, tracker?.tick(sample, now)) }
            }
            if (now - lastFlush >= 15_000) { lastFlush = now; flush(); forwardActivity(force = true) }
        }
    }

    /** Returns false once playback closed itself. */
    private suspend fun state(ui: YouTubePlayerUi, data: Int, sample: YouTubeWatchTracker.Sample, now: Long): Boolean {
        if (data == 0 || data == 1) ui.ended = data == 0
        apply(ui, tracker?.state(data, sample, now))
        if (data == 1) {
            if (sample.title.isNotEmpty()) ui.title = sample.title
            ui.showRelated = false
        }
        if (data == 0 || data == 2) flush()
        val allowSame = !touch && settings.allowSameChannelRecommendations
        if (!touch && YouTubePlayback.shouldReturnToChannel(data, allowSame)) {
            Log.i("OpenPanel", "YouTube playback ended; returning to channel")
            closePlayer()
            return false
        }
        if (data == 0) revealUpNext(ui)
        if (data == 0 && ui.playable.kind == "video" && ui.related.isNotEmpty()) ui.showRelated = true
        return true
    }

    private suspend fun apply(ui: YouTubePlayerUi, result: YouTubeWatchTracker.Result?) {
        result ?: return
        result.watch?.let { repository.record(it) }
        result.completion?.let { (sample, seconds) ->
            try { repository.award(sample, seconds) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { Log.w("OpenPanel", "Could not save earned minutes", error) }
        }
        if (result.revealUpNext) revealUpNext(ui)
    }

    private suspend fun revealUpNext(ui: YouTubePlayerUi) {
        if (!touch || ui.upNextDismissed || ui.showUpNext) return
        refreshUpNext(ui)
        ui.showUpNext = true
    }

    private suspend fun refreshUpNext(ui: YouTubePlayerUi) {
        val shelves = shelves ?: return
        val state = runtime.store.snapshot()
        val progress = repository.progressJson()
        val managed = ManagedSettingsFile.acceptedSettings()
        ui.upNext = withContext(Dispatchers.IO) { shelves.upNext(state, managed, ui.playable.videoId, progress) }
        ui.progress = repository.progress()
    }

    private fun playRelated(ui: YouTubePlayerUi, video: YouTubeChannelVideo) {
        if (video.videoId !in ui.related.map { it.videoId }) return
        ui.showRelated = false
        ui.title = video.title
        val view = webView ?: return
        YouTubePlayerWebView.loadVideo(view, video.videoId) { loaded -> if (!loaded) ui.override = video.videoId }
    }

    private fun fullScreen() {
        val controller = androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    private fun customView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
        fullscreen?.first?.let { cover.removeView(it) }
        fullscreen = if (view != null && callback != null && player != null) {
            cover.addView(view, ViewGroup.LayoutParams(-1, -1))
            view to callback
        } else null
    }

    private fun back() {
        val custom = fullscreen
        when {
            custom != null -> { custom.second.onCustomViewHidden(); customView(null, null) }
            player != null -> closePlayer()
            browser != null -> closeBrowser()
        }
    }

    fun closePlayer() {
        val ui = player ?: return
        Log.i("OpenPanel", "YouTube playback closed")
        val final = lastSample?.let { sample -> tracker?.record(sample, SystemClock.elapsedRealtime(), tracker?.finished == true, false) }
        stopPlayback()
        activity.lifecycleScope.launch {
            final?.watch?.let { repository.record(it) }
            flush()
            if (ui.playable.channelId.isNotEmpty()) browser?.let { it.progress = repository.progress() }
        }
        show()
    }

    private fun stopPlayback() {
        playback?.cancel(); playback = null
        fullscreen?.let { (_, callback) -> callback.onCustomViewHidden(); customView(null, null) }
        player = null
    }

    fun closeBrowser() {
        Log.i("OpenPanel", "YouTube channel browser closed")
        browser = null
        show()
    }

    fun closeAll() { closePlayer(); closeBrowser() }

    private suspend fun flush() {
        try { repository.flush() }
        catch (error: CancellationException) { throw error }
        catch (error: Exception) { Log.w("OpenPanel", "Could not save YouTube progress", error) }
    }

    private fun show() {
        val visible = open
        cover.visibility = if (visible) View.VISIBLE else View.GONE
        cover.keepScreenOn = player != null
        if (visible) { cover.bringToFront(); cover.requestFocus() }
    }

    /** Web-owned gates (while the WebView still runs) end playback as App.tsx does. */
    fun surfaceChanged(surface: String?) {
        if (open && NativeYouTubePolicy.closesForWebSurface(surface, runtime.store.state.value.values["openpanel.kid-pin.v1"] != null)) closeAll()
    }

    /** Playback counts as activity, so the idle screen saver never starts during a video. */
    fun userActivity() { if (open) forwardActivity(force = false) }

    private fun forwardActivity(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastActivity < 1_000) return
        lastActivity = now
        runtime.userActivity()
    }
}
