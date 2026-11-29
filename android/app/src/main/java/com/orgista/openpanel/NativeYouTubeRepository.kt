package com.orgista.openpanel

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Watch progress, history and video rewards in PanelStore, in the web's serialization.
 * Progress and history are buffered and written at most every few seconds; a reward is written at once.
 */
class NativeYouTubeRepository(
    private val store: PanelStore,
    private val limits: (PanelState) -> JSONObject,
    private val managed: () -> JSONObject? = { ManagedSettingsFile.acceptedSettings() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val pendingProgress = linkedMapOf<String, YouTubeProgressEntry>()
    private val pendingWatches = mutableListOf<Pair<YouTubeWatchSample, Long>>()
    private val counted = mutableSetOf<String>()

    suspend fun progress(): Map<String, YouTubeProgressEntry> {
        val stored = YouTubePlayback.progress(store.snapshot().values[PROGRESS]).toMutableMap()
        mutex.withLock { stored.putAll(pendingProgress) }
        return stored
    }

    /** Progress as the shelves read it, including unsaved samples. */
    suspend fun progressJson(): Map<String, JSONObject> = progress().mapValues { (_, entry) ->
        JSONObject().put("videoId", entry.videoId).put("position", entry.position).put("duration", entry.duration).put("updatedAt", entry.updatedAt)
    }

    suspend fun record(sample: YouTubeWatchSample) = mutex.withLock {
        val at = now()
        if (YouTubePlayback.validVideo(sample.videoId) && sample.duration > 0 && sample.position.isFinite() && sample.position >= 0) {
            pendingProgress[sample.videoId] = YouTubeProgressEntry(sample.videoId, sample.position, sample.duration, at)
        }
        if (sample.position > 0) pendingWatches += sample to at
    }

    /** Writes buffered progress and history; the web's later writes win for keys it changed meanwhile. */
    suspend fun flush() = mutex.withLock {
        if (pendingProgress.isEmpty() && pendingWatches.isEmpty()) return@withLock
        val state = store.snapshot()
        if (!state.imported) return@withLock
        var progress = state.values[PROGRESS]
        for (entry in pendingProgress.values) progress = YouTubePlayback.saveProgress(progress, entry) ?: progress
        var history = state.values[HISTORY]
        // Replayed in order with the session's set, so a play is counted once per player session.
        for ((sample, at) in pendingWatches) history = YouTubePlayback.recordWatch(history, sample, at, counted) ?: history
        val patch = mutableMapOf<String, String?>()
        if (progress != state.values[PROGRESS]) patch[PROGRESS] = progress
        if (history != state.values[HISTORY]) patch[HISTORY] = history
        if (patch.isNotEmpty()) store.updateState(patch) { }
        pendingProgress.clear(); pendingWatches.clear()
    }

    /** Forget which videos this session already counted as a play. */
    suspend fun newSession() = mutex.withLock { counted.clear() }

    /** Returns the minutes added (awardVideoCompletion). Claims make a second completion of the same video free. */
    suspend fun award(sample: YouTubeWatchSample, watchedSeconds: Double): Int = mutex.withLock {
        repeat(3) {
            val state = store.snapshot()
            if (!state.imported) return@withLock 0
            val settings = managed()
            val local = try { JSONArray(state.values["openpanel.youtube.v2"] ?: "[]") } catch (_: org.json.JSONException) { JSONArray() }
            val approved = (0 until local.length()).mapNotNull { local.optJSONObject(it)?.let(YouTubeShelfRepository::decode) } +
                YouTubeShelfRepository().sources(state, settings).filter { it.id.startsWith("managed:") }
            val rewards = try { JSONObject(state.values[REWARDS] ?: "{}") } catch (_: org.json.JSONException) { JSONObject() }
            val minutes = YouTubePlayback.rewardMinutes(sample, watchedSeconds, approved, rewards)
            if (minutes == 0) return@withLock 0
            val usageNow = try { JSONObject(state.values["openpanel.time-usage.v1"] ?: "{}").optLong("now") } catch (_: org.json.JSONException) { 0L }
            val at = maxOf(now(), usageNow)
            val cap = limits(state).opt("earnedCapMinutes").let { if (it == null) 60 else if (it is Number && it.toDouble() == it.toInt().toDouble()) it.toInt() else -1 }
            val previous = state.values[EARNED]
            val (ledger, added) = YouTubePlayback.award(YouTubePlayback.ledger(previous, at), minutes, "video:${sample.videoId}", cap, at)
            if (added == 0) return@withLock 0
            try {
                store.updateState(mapOf(EARNED to YouTubePlayback.encodeLedger(ledger))) { current ->
                    check(current.values[EARNED] == previous) { "Earned time changed" }
                }
                return@withLock added
            } catch (_: IllegalStateException) { /* Another writer changed the ledger: retry from the newest one. */ }
        }
        0
    }

    companion object {
        const val PROGRESS = "openpanel.youtube.progress.v1"
        const val HISTORY = "openpanel.youtube.history.v1"
        const val EARNED = "openpanel.earned-time.v1"
        const val REWARDS = "openpanel.video-rewards.v1"
    }
}
