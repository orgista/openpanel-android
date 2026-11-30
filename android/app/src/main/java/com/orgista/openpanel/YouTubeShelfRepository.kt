package com.orgista.openpanel

import java.time.Instant
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

/** The feed cache never grants approval: every read intersects the current PanelStore sources. */
class YouTubeShelfRepository(
    private val fetch: (String) -> List<YouTubeShelfVideo> = YouTubeVerifier::shelfVideos,
    private val resolve: (String) -> YouTubeShelfSource? = YouTubeVerifier::resolveShelfChannel,
    private val now: () -> Long = System::currentTimeMillis,
    private val cacheFile: java.io.File? = null,
) {
    private data class Cached(val at: Long, val videos: List<YouTubeShelfVideo>)
    private val feeds = linkedMapOf<String, Cached>()
    private val resolved = linkedMapOf<String, YouTubeShelfSource>()
    private val attempts = mutableMapOf<String, Long>()
    private var cacheDirty = false

    init {
        if (cacheFile?.isFile == true && cacheFile.length() <= 2_000_000) {
            try {
                val stored = JSONArray(cacheFile.readText())
                for (entry in stored.objects().take(32)) {
                    val channel = entry.getString("channelId")
                    if (!channelPattern.matches(channel)) continue
                    val videos = entry.getJSONArray("videos").objects().take(60).mapNotNull { video ->
                        val id = video.optString("videoId")
                        if (!videoPattern.matches(id)) null else YouTubeShelfVideo(id, video.getString("title"), channel,
                            video.optString("channelTitle"), video.optString("publishedAt"), if (video.isNull("duration")) null else video.optInt("duration"), video.optBoolean("isShort"))
                    }
                    feeds[channel] = Cached(entry.getLong("at").coerceAtMost(now()), videos)
                }
            } catch (unavailable: Exception) { androidLog("YouTube shelf cache unavailable", unavailable) }
        }
    }

    @Synchronized private fun saveCache() {
        val file = cacheFile ?: return
        if (!cacheDirty) return
        try {
            val stored = JSONArray(feeds.map { (channel, cached) -> JSONObject().put("channelId", channel).put("at", cached.at)
                .put("videos", JSONArray(cached.videos.map { video -> JSONObject().put("videoId", video.videoId).put("title", video.title.take(200))
                    .put("channelTitle", video.channelTitle.take(120)).put("publishedAt", video.publishedAt.take(80)).put("duration", video.duration).put("isShort", video.isShort) })) })
            val atomic = android.util.AtomicFile(file)
            val stream = atomic.startWrite()
            try { stream.write(stored.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream); cacheDirty = false }
            catch (failed: Exception) { atomic.failWrite(stream); throw failed }
        } catch (unavailable: Exception) { androidLog("YouTube shelf cache could not be saved", unavailable) }
    }

    @Synchronized fun sources(state: PanelState, managed: JSONObject?): List<YouTubeShelfSource> {
        val stored = try { state.values["openpanel.youtube.v2"]?.let(::JSONArray) } catch (_: org.json.JSONException) { null }
        val local = stored?.objects()?.mapNotNull(::decode) ?: JSONArray(state.values["openpanel.youtube.v1"] ?: "[]").objects().mapNotNull { item ->
            val id = item.optString("videoId")
            if (!videoPattern.matches(id)) null else YouTubeShelfSource("video:$id", "video", id, id,
                item.optString("title", "YouTube Video $id"), addedAt = item.optLong("addedAt"))
        }
        val channels = managed?.optJSONArray("youtubeChannels")
        val managedSources = channels?.let { array -> (0 until array.length()).mapNotNull { index ->
            val input = array.getString(index)
            resolved[input] ?: NativeAdminContentPolicy.youtube(if (input.startsWith("UC")) "https://www.youtube.com/channel/$input" else input, input)
                ?.let(::decode)?.takeIf { it.channelId.isNotEmpty() }?.let { it.copy(id = "managed:${it.channelId}", addedAt = 0) }
        } }.orEmpty()
        val repaired = local.map { source -> resolved["local:${source.id}:${source.sourceLabel}"]?.copy(id = source.id, addedAt = source.addedAt) ?: source }
        return (repaired.filter { channels == null || it.kind != "channel" } + managedSources)
            .distinctBy { it.id }.sortedByDescending { it.addedAt }
    }

    fun refresh(state: PanelState, managed: JSONObject?) {
        val inputs = managed?.optJSONArray("youtubeChannels")?.let { (0 until it.length()).map(it::getString) }.orEmpty()
        val localChannels = if (managed?.has("youtubeChannels") == true) emptyList() else
            JSONArray(state.values["openpanel.youtube.v2"] ?: "[]").objects().mapNotNull(::decode).filter { it.kind == "channel" }
        val localKeys = localChannels.map { "local:${it.id}:${it.sourceLabel}" }.toSet()
        synchronized(this) { resolved.keys.retainAll(inputs.toSet() + localKeys) }
        for (source in localChannels.filter { it.channelId.isEmpty() }) {
            val key = "local:${source.id}:${source.sourceLabel}"
            if (synchronized(this) { resolved.containsKey(key) || !due(key) }) continue
            val input = if (source.sourceLabel.startsWith("@")) "https://www.youtube.com/${source.sourceLabel}" else "https://www.youtube.com/user/${source.sourceId}"
            try { resolve(input)?.let { synchronized(this) { resolved[key] = it.copy(id = source.id, addedAt = source.addedAt) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (unavailable: Exception) { androidLog("Approved channel metadata unavailable", unavailable) }
        }
        for (input in inputs) {
            if (synchronized(this) { resolved.containsKey(input) || !due("resolve:$input") }) continue
            try { resolve(input)?.let { synchronized(this) { resolved[input] = it.copy(id = "managed:${it.channelId}", addedAt = 0) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (unavailable: Exception) { androidLog("Approved channel metadata unavailable", unavailable) }
        }
        val channels = sources(state, managed).map { it.channelId }.filter { it.isNotEmpty() }.distinct()
        synchronized(this) { if (feeds.keys.retainAll(channels.toSet())) cacheDirty = true; attempts.keys.retainAll(channels.toSet() + localKeys + inputs.map { "resolve:$it" }) }
        for (channel in channels) {
            if (synchronized(this) { feeds[channel]?.let { now() - it.at < 300_000 } == true || !due(channel) }) continue
            try {
                val videos = fetch(channel).filter { it.channelId == channel && videoPattern.matches(it.videoId) }
                    .distinctBy { it.videoId }.take(60)
                synchronized(this) {
                    feeds[channel] = Cached(now(), videos)
                    cacheDirty = true
                    while (feeds.size > 32) feeds.remove(feeds.keys.first())
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (unavailable: Exception) { androidLog("Approved channel videos unavailable", unavailable) }
        }
        saveCache()
    }

    @Synchronized fun sections(state: PanelState, managed: JSONObject?, television: Boolean): List<HomeSection> {
        val sources = sources(state, managed)
        if (television) return if (sources.isEmpty()) emptyList() else listOf(HomeSection("youtube", "YouTube", sources.map { it.tile() }))
        val channels = sources.filter { it.kind == "channel" }
        val direct = sources.filter { it.kind != "channel" }.map { it.tile() }
        val progress = JSONArray(state.values["openpanel.youtube.progress.v1"] ?: "[]").objects().associateBy { it.optString("videoId") }
        val approved = channels.map { it.channelId }.toSet()
        val videos = approved.flatMap { feeds[it]?.videos.orEmpty() }
            .filter { it.channelId in approved && !it.isShort && (it.duration == null || it.duration >= 61) }
        val titles = channels.associate { it.channelId to it.displayTitle }
        val named = videos.map { it.copy(channelTitle = titles[it.channelId] ?: it.channelTitle) }
        val ordered = order(named, progress, now())
        val settings = JSONObject(state.values["openpanel.adminSettings.v1"] ?: "{}")
        val threshold = managed?.optJSONObject("kiosk")?.optInt("youtubeRecommendAfter", settings.optInt("recommendAfter", 5)) ?: settings.optInt("recommendAfter", 5)
        val history = JSONArray(state.values["openpanel.youtube.history.v1"] ?: "[]").objects()
        val recommended = YouTubeShelfRecommendations.recommend(named, history, approved, now(), threshold).takeIf { it.size >= 4 }.orEmpty()
        val recommendedIds = recommended.map { it.videoId }.toSet()
        val remaining = ordered.filterIndexed { index, video -> index >= 6 || video.videoId !in recommendedIds }
        return buildList {
            if (channels.isNotEmpty()) add(HomeSection("channels", "Channels", channels.map { it.tile() }))
            if (recommended.isNotEmpty()) add(HomeSection("recommended", "Recommended", recommended.map { it.tile(progress[it.videoId], channels.firstOrNull { source -> source.channelId == it.channelId }?.id) }))
            if (direct.isNotEmpty() || remaining.isNotEmpty()) add(HomeSection("videos", "Videos", (direct + remaining.map { it.tile(progress[it.videoId], channels.firstOrNull { source -> source.channelId == it.channelId }?.id) }).distinctBy { it.id }))
        }
    }

    /** Up next: recommendations first, then the ranked feed, without the current video (YouTubeUpNext.tsx). */
    @Synchronized fun upNext(state: PanelState, managed: JSONObject?, currentVideoId: String, progress: Map<String, JSONObject>, count: Int = 3): List<YouTubeShelfVideo> {
        val channels = sources(state, managed).filter { it.kind == "channel" && it.channelId.isNotEmpty() }
        val approved = channels.map { it.channelId }.toSet()
        val titles = channels.associate { it.channelId to it.displayTitle }
        val videos = approved.flatMap { feeds[it]?.videos.orEmpty() }.map { it.copy(channelTitle = titles[it.channelId] ?: it.channelTitle) }
        val candidates = videos.filter { it.channelId in approved && !it.isShort && (it.duration == null || it.duration >= 61) && videoPattern.matches(it.videoId) }
        val settings = JSONObject(state.values["openpanel.adminSettings.v1"] ?: "{}")
        val threshold = managed?.optJSONObject("kiosk")?.optInt("youtubeRecommendAfter", settings.optInt("recommendAfter", 5)) ?: settings.optInt("recommendAfter", 5)
        val history = JSONArray(state.values["openpanel.youtube.history.v1"] ?: "[]").objects()
        val picks = YouTubeShelfRecommendations.recommend(videos, history, approved, now(), threshold)
        val seen = mutableSetOf(currentVideoId)
        return (picks + order(candidates, progress, now())).filter { seen.add(it.videoId) }.take(count)
    }

    /** The approved channel that offers this video, if its cached feed lists it. */
    @Synchronized fun channelFor(videoId: String, state: PanelState, managed: JSONObject?): YouTubeShelfSource? =
        sources(state, managed).firstOrNull { it.kind == "channel" && it.channelId.isNotEmpty() && feeds[it.channelId]?.videos?.any { video -> video.videoId == videoId } == true }

    @Synchronized fun approved(action: HomeAction?, state: PanelState, managed: JSONObject?): Boolean {
        if (action !is HomeAction.YouTube) return false
        val sources = sources(state, managed)
        return if (action.channelId == null) sources.any { it.id == action.source.id && it.kind == action.source.kind && it.sourceId == action.source.sourceId }
        else sources.any { it.channelId == action.channelId } && feeds[action.channelId]?.videos?.any { it.videoId == action.source.sourceId } == true
    }

    private fun due(key: String): Boolean {
        val last = attempts[key]
        if (last != null && now() - last < 60_000) return false
        attempts[key] = now()
        return true
    }

    companion object {
        private val relativeTimePattern = Regex("(\\d+)\\s+(second|minute|hour|day|week|month|year)s? ago", RegexOption.IGNORE_CASE)
        private val uploadPattern = Regex("(?:UU[A-Za-z0-9_-]{22}|[A-Za-z0-9._-]{1,100})")
        private val playlistPattern = Regex("[A-Za-z0-9_-]{10,80}")
        private val videoPattern = Regex("[A-Za-z0-9_-]{11}")
        private val channelPattern = Regex("UC[A-Za-z0-9_-]{22}")
        fun decode(item: JSONObject): YouTubeShelfSource? {
            val kind = item.optString("kind")
            val source = item.optString("sourceId")
            val label = item.optString("sourceLabel", source)
            val valid = when (kind) {
                "video" -> videoPattern.matches(source)
                "playlist" -> playlistPattern.matches(source)
                "channel" -> uploadPattern.matches(source)
                else -> false
            }
            if (!valid) return null
            return YouTubeShelfSource(item.optString("id", "$kind:$label"), kind, source, label, item.optString("title", "YouTube"),
                item.optString("thumbnailUrl").takeUnless { it.isBlank() || it == "null" }, item.optLong("addedAt"),
                item.optString("listType").takeIf { it in setOf("playlist", "user_uploads") })
        }

        fun published(value: String, now: Long): Long {
            val relative = relativeTimePattern.find(value)
            if (relative != null) {
                val days = mapOf("second" to 1.0 / 86400, "minute" to 1.0 / 1440, "hour" to 1.0 / 24, "day" to 1.0, "week" to 7.0, "month" to 30.0, "year" to 365.0)
                return now - (relative.groupValues[1].toLong() * days.getValue(relative.groupValues[2].lowercase()) * 86400000).toLong()
            }
            return try { Instant.parse(value).toEpochMilli() } catch (_: java.time.format.DateTimeParseException) { 0 }
        }

        fun order(videos: List<YouTubeShelfVideo>, progress: Map<String, JSONObject>, now: Long): List<YouTubeShelfVideo> {
            fun score(video: YouTubeShelfVideo): Double {
                val p = progress[video.videoId]
                val ratio = p?.let { if (it.optDouble("duration") > 0) it.optDouble("position") / it.getDouble("duration") else 0.0 } ?: 0.0
                return 2.0.pow(-(now - published(video.publishedAt, now)).coerceAtLeast(0).toDouble() / (14 * 86400000.0)) +
                    when { ratio >= .9 -> -10.0; ratio > .05 -> 2.0; else -> 0.0 }
            }
            val compare = compareByDescending<YouTubeShelfVideo>(::score).thenByDescending { published(it.publishedAt, now) }.thenBy { it.videoId }
            val queues = videos.sortedWith(compare).distinctBy { it.videoId }.groupBy { it.channelId }.mapValues { it.value.toMutableList() }.toMutableMap()
            return buildList { while (queues.isNotEmpty()) {
                queues.entries.sortedWith { a, b -> compare.compare(a.value.first(), b.value.first()) }.forEach { (channel, queue) ->
                    add(queue.removeAt(0)); if (queue.isEmpty()) queues.remove(channel)
                }
            } }
        }
    }
}

private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
private fun androidLog(message: String, error: Exception) {
    java.util.logging.Logger.getLogger("OpenPanel").log(java.util.logging.Level.WARNING, message, error)
}
