package com.orgista.openpanel

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

/** What the player shows: an approved source, or a video from an approved channel. */
data class YouTubePlayable(
    val kind: String,
    val sourceId: String,
    val title: String,
    val listType: String? = null,
    /** The approved channel the video belongs to; attributes watch history. */
    val channelId: String = "",
    /** Set only when the channel browser opened the video and the channel has a reward. */
    val rewardChannelId: String? = null,
    val approvalId: String = "",
) {
    val videoId: String get() = if (kind == "video") sourceId else ""
}

data class YouTubeProgressEntry(val videoId: String, val position: Double, val duration: Double, val updatedAt: Long)
data class YouTubeWatchSample(val videoId: String, val channelId: String, val title: String, val duration: Double, val position: Double)
data class YouTubeChannelVideo(val videoId: String, val title: String, val thumbnailUrl: String, val publishedAt: String, val duration: Int? = null)
data class YouTubeChannelPage(val channelTitle: String, val videos: List<YouTubeChannelVideo>, val nextPageToken: String?, val catalogSource: String)

/** Same rules as youtube.ts, youtubeProgress.ts, youtubeHistory.ts, learningRewards.ts and the YouTubePlayer helpers. */
object YouTubePlayback {
    private val videoPattern = Regex("[A-Za-z0-9_-]{11}")
    private val channelPattern = Regex("UC[A-Za-z0-9_-]{22}")
    private const val MAX_PROGRESS = 500
    private const val MAX_HISTORY = 500
    const val COMPLETED_RATIO = .9
    const val UP_NEXT_COUNT = 3
    const val AUTOPLAY_SECONDS = 10
    const val CONTROLS_HIDE_MS = 5_000L
    /** The player page's origin: YouTube asks WebView embedders to identify the app by package name. */
    const val PLAYER_ORIGIN = "https://com.orgista.openpanel"

    fun validVideo(id: String?) = id != null && videoPattern.matches(id)
    fun validChannel(id: String?) = id != null && channelPattern.matches(id)

    /** Privacy-domain embed with official JS controls and no kiosk navigation (youtube.ts embedUrl). */
    fun embedUrl(playable: YouTubePlayable, origin: String = PLAYER_ORIGIN): String {
        val params = linkedMapOf("autoplay" to "1", "playsinline" to "1", "controls" to "1", "rel" to "0",
            "enablejsapi" to "1", "fs" to "1", "iv_load_policy" to "3")
        if (Regex("https?://[^/]+", RegexOption.IGNORE_CASE).matches(origin)) params["origin"] = origin
        fun query() = params.entries.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }
        if (playable.kind == "video") return "https://www.youtube-nocookie.com/embed/${URLEncoder.encode(playable.sourceId, "UTF-8")}?${query()}"
        params["listType"] = playable.listType ?: "playlist"
        params["list"] = playable.sourceId
        return "https://www.youtube-nocookie.com/embed?${query()}"
    }

    /** Main-frame navigation never leaves the player page; frames may only load https documents. */
    fun navigationAllowed(url: String, mainFrame: Boolean): Boolean {
        val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return false }
        if (mainFrame) return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
    }

    fun shouldReturnToChannel(playerState: Int, allowSameChannelRecommendations: Boolean) =
        playerState == 0 && !allowSameChannelRecommendations

    fun progress(json: String?): Map<String, YouTubeProgressEntry> = objects(json).mapNotNull { entry ->
        val id = entry.optString("videoId")
        val position = entry.optDouble("position")
        val duration = entry.optDouble("duration")
        val updated = entry.opt("updatedAt")
        if (!Regex("[\\w-]{11}").matches(id) || !position.isFinite() || position < 0 || !duration.isFinite() || duration <= 0 ||
            updated !is Number || !updated.toDouble().isFinite()) null
        else id to YouTubeProgressEntry(id, position, duration, updated.toLong())
    }.toMap()

    /** Returns the new stored value, or null when the entry is invalid (saveYouTubeProgress). */
    fun saveProgress(json: String?, entry: YouTubeProgressEntry): String? {
        if (!Regex("[\\w-]{11}").matches(entry.videoId) || !entry.position.isFinite() || entry.position < 0 ||
            !entry.duration.isFinite() || entry.duration <= 0) return null
        val all = progress(json).toMutableMap()
        all[entry.videoId] = entry.copy(position = minOf(entry.position, entry.duration))
        return JSONArray(all.values.sortedByDescending { it.updatedAt }.take(MAX_PROGRESS).map { item ->
            JSONObject().put("videoId", item.videoId).put("position", item.position).put("duration", item.duration).put("updatedAt", item.updatedAt)
        }).toString()
    }

    /** A play counts once it passes 30 s or 20% of the video, whichever is smaller. */
    fun isPlay(position: Double, duration: Double) = position >= minOf(30.0, duration * .2)

    private fun validHistory(entry: JSONObject): Boolean {
        val ratio = entry.optDouble("ratio")
        val plays = entry.opt("plays")
        return Regex("[\\w-]{11}").matches(entry.optString("videoId")) && entry.opt("channelId") is String && entry.opt("title") is String &&
            entry.optDouble("duration").let { it.isFinite() && it > 0 } && ratio.isFinite() && ratio in 0.0..1.0 &&
            entry.opt("completed") is Boolean && plays is Number && plays.toDouble() == plays.toLong().toDouble() && plays.toLong() >= 0 &&
            entry.optDouble("firstWatchedAt").isFinite() && entry.optDouble("lastWatchedAt").isFinite()
    }

    fun history(json: String?): List<JSONObject> = objects(json).filter(::validHistory)

    /** recordWatch: `counted` holds the videos already counted as a play in this player session. Null when nothing changes. */
    fun recordWatch(json: String?, sample: YouTubeWatchSample, now: Long, counted: MutableSet<String>): String? {
        if (!Regex("[\\w-]{11}").matches(sample.videoId) || !sample.duration.isFinite() || sample.duration <= 0 ||
            !sample.position.isFinite() || sample.position <= 0) return null
        val ratio = minOf(1.0, sample.position / sample.duration)
        val newPlay = isPlay(sample.position, sample.duration) && sample.videoId !in counted
        val entries = history(json)
        val previous = entries.firstOrNull { it.optString("videoId") == sample.videoId }
        val furthest = maxOf(ratio, previous?.optDouble("ratio") ?: 0.0)
        val entry = JSONObject().put("videoId", sample.videoId)
            .put("channelId", sample.channelId.ifEmpty { previous?.optString("channelId").orEmpty() })
            .put("title", sample.title).put("duration", sample.duration).put("ratio", furthest).put("completed", furthest >= COMPLETED_RATIO)
            .put("plays", (previous?.optLong("plays") ?: 0) + if (newPlay) 1 else 0)
            .put("firstWatchedAt", previous?.optLong("firstWatchedAt") ?: now).put("lastWatchedAt", now)
        if (newPlay) counted += sample.videoId
        return JSONArray((listOf(entry) + entries.filter { it !== previous })
            .sortedByDescending { it.optDouble("lastWatchedAt") }.take(MAX_HISTORY)).toString()
    }

    /** Minutes configured for the approval that covers this completion (awardVideoCompletion's source lookup). */
    fun rewardMinutes(sample: YouTubeWatchSample, watchedSeconds: Double, approved: List<YouTubeShelfSource>, rewards: JSONObject): Int {
        if (!Regex("[\\w-]{11}").matches(sample.videoId) || !sample.duration.isFinite() || sample.duration <= 0 ||
            !sample.position.isFinite() || sample.position < sample.duration || !watchedSeconds.isFinite() ||
            watchedSeconds < sample.duration * COMPLETED_RATIO) return 0
        fun minutes(id: String): Int? = rewards.opt(id).let { value ->
            if (value is Number && value.toDouble() == value.toInt().toDouble() && value.toInt() in 1..60) value.toInt() else null
        }
        val source = approved.firstOrNull { it.kind == "video" && it.sourceId == sample.videoId && minutes(it.id) != null }
            ?: approved.firstOrNull { it.kind == "channel" && sample.channelId.isNotEmpty() && it.channelId == sample.channelId && minutes(it.id) != null }
        return source?.let { minutes(it.id) } ?: 0
    }

    /** updateEarnedTime's award branch: claims are spent once and the daily cap counts every award. */
    fun award(ledger: NativeEarnedTime, minutes: Int, claim: String, cap: Int, now: Long): Pair<NativeEarnedTime, Int> {
        val today = if (ledger.day == NativeEarnedTime.day(now)) ledger else NativeEarnedTime.empty(now)
        if (minutes <= 0 || cap !in 0..1440 || claim.isEmpty() || claim in today.claims) return today to 0
        val added = minOf(minutes, maxOf(0, cap - today.awardedMinutes))
        if (added == 0) return today to 0
        return today.copy(minutes = today.minutes + added, awardedMinutes = today.awardedMinutes + added, claims = today.claims + claim) to added
    }

    fun ledger(json: String?, now: Long): NativeEarnedTime {
        val empty = NativeEarnedTime.empty(now)
        return try {
            val value = JSONObject(json ?: return empty)
            val claims = value.getJSONArray("claims")
            val minutes = value.get("minutes")
            val awarded = value.get("awardedMinutes")
            if (value.getString("day") != empty.day || minutes !is Int || awarded !is Int || minutes < 0 || awarded < minutes) empty
            else NativeEarnedTime(empty.day, minutes, awarded, (0 until claims.length()).map { claims.getString(it) })
        } catch (_: org.json.JSONException) { empty }
    }

    fun encodeLedger(ledger: NativeEarnedTime): String = JSONObject().put("day", ledger.day).put("minutes", ledger.minutes)
        .put("awardedMinutes", ledger.awardedMinutes).put("claims", JSONArray(ledger.claims)).toString()

    fun readableFeedError(message: String?): String {
        val text = message.orEmpty()
        return when {
            Regex("re-added|verified channel", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Remove and re-add this channel in Admin to enable video browsing."
            Regex("rate|limit|429", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "YouTube is temporarily limiting this channel. Try again shortly."
            Regex("network|connect|timeout", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "OpenPanel could not reach YouTube. Check this device's network."
            text.isNotBlank() -> text
            else -> "OpenPanel could not load this channel's recent videos."
        }
    }

    fun publishedLabel(value: String): String {
        val time = try { Instant.parse(value).toEpochMilli() } catch (_: java.time.format.DateTimeParseException) { null }
            ?: return value.trim().ifEmpty { "Upload" }
        return SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(time))
    }

    fun mergeChannelVideos(current: List<YouTubeChannelVideo>, next: List<YouTubeChannelVideo>): List<YouTubeChannelVideo> {
        val known = current.map { it.videoId }.toSet()
        return current + next.filter { it.videoId !in known }
    }

    /** Touch channel page: approved, non-Shorts, ranked like the Home feed (orderFeed). */
    fun touchChannelVideos(videos: List<YouTubeChannelVideo>, channelId: String, channelTitle: String,
        progress: Map<String, JSONObject>, now: Long): List<YouTubeChannelVideo> {
        val byId = videos.associateBy { it.videoId }
        val feed = videos.map { YouTubeShelfVideo(it.videoId, it.title, channelId, channelTitle, it.publishedAt, it.duration) }
            .filter { !it.isShort && (it.duration == null || it.duration >= 61) && validVideo(it.videoId) }
        return YouTubeShelfRepository.order(feed, progress, now).mapNotNull { byId[it.videoId] }
    }

    private fun objects(json: String?): List<JSONObject> = try {
        val array = JSONArray(json ?: "[]")
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    } catch (_: org.json.JSONException) { emptyList() }
}

/** One player session's watch accounting (the recordProgress closure in YouTubePlayer.tsx). */
class YouTubeWatchTracker(
    private val playable: YouTubePlayable,
    private val trackProgress: Boolean,
    private val rewards: Boolean,
) {
    data class Sample(val videoId: String, val title: String, val channelId: String, val position: Double, val duration: Double)
    data class Result(
        val watch: YouTubeWatchSample? = null,
        val completion: Pair<YouTubeWatchSample, Double>? = null,
        val revealUpNext: Boolean = false,
    )

    private val completed = mutableSetOf<String>()
    private val watched = mutableMapOf<String, Double>()
    private var last: Triple<String, Double, Long>? = null
    var playing = false
    var finished = false
        private set

    fun active() = trackProgress || rewards

    /** state: 0 ended, 1 playing; returns the progress to store and any completion to reward. */
    fun state(state: Int, sample: Sample, at: Long): Result {
        if (state == 0) finished = true
        if (state == 1) finished = false
        val result = record(sample, at, finished, state == 0)
        playing = state == 1
        return result
    }

    fun tick(sample: Sample, at: Long): Result = record(sample, at, finished, false)

    fun record(sample: Sample, at: Long, finished: Boolean, notifyCompletion: Boolean): Result {
        if (!active()) return Result()
        val videoId = sample.videoId.ifEmpty { playable.videoId }
        val position = if (finished) sample.duration else sample.position
        val previous = last
        if (playing && previous != null && previous.first == videoId && videoId !in completed) {
            val seconds = minOf(maxOf(0.0, (at - previous.third) / 1000.0), maxOf(0.0, sample.position - previous.second))
            watched[videoId] = (watched[videoId] ?: 0.0) + seconds
        }
        last = Triple(videoId, sample.position, at)
        val watch = YouTubeWatchSample(videoId, playable.channelId, sample.title.ifEmpty { playable.title }, sample.duration, position)
        var completion: Pair<YouTubeWatchSample, Double>? = null
        if (notifyCompletion && rewards) {
            val reward = playable.rewardChannelId
            val channel = if (reward != null && (sample.channelId.isEmpty() || sample.channelId == reward)) reward else ""
            val seconds = watched[videoId] ?: 0.0
            completion = watch.copy(channelId = channel) to seconds
            if (sample.duration > 0 && seconds >= sample.duration * YouTubePlayback.COMPLETED_RATIO) completed += videoId
            watched.remove(videoId)
        } else if (notifyCompletion) {
            if (sample.duration > 0 && (watched[videoId] ?: 0.0) >= sample.duration * YouTubePlayback.COMPLETED_RATIO) completed += videoId
            watched.remove(videoId)
        }
        return Result(if (trackProgress) watch else null, completion, sample.duration > 0 && position > 0 && sample.duration - position <= 10)
    }
}
