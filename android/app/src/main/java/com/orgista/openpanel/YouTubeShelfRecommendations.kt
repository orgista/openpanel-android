package com.orgista.openpanel

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow

/** Same ranking and diversity rules as youtubeRecommend.ts, using the shared watch ledger. */
object YouTubeShelfRecommendations {
    private val stopWords = setOf("this", "that", "with", "from", "your", "what", "when", "have", "will", "into", "about", "their", "they", "them", "then", "than", "video", "videos", "official", "full", "episode")
    private fun words(title: String) = Regex("\\p{L}{4,}").findAll(title.lowercase()).map { it.value }.filter { it !in stopWords }.toSet()
    private fun abandoned(entry: JSONObject) = !entry.optBoolean("completed") && entry.optInt("plays") > 0 && entry.optDouble("ratio") < .25
    private fun hash(text: String): Long = text.fold(0L) { value, char -> (value * 31 + char.code) and 0xffff_ffffL }

    fun recommend(videos: List<YouTubeShelfVideo>, history: List<JSONObject>, approved: Set<String>, now: Long, threshold: Int): List<YouTubeShelfVideo> {
        if (threshold <= 0 || history.count { it.optInt("plays") > 0 } < threshold) return emptyList()
        val byId = history.associateBy { it.optString("videoId") }
        val channelRaw = mutableMapOf<String, Double>()
        val channelSeen = mutableMapOf<String, Int>()
        val topic = mutableMapOf<String, Double>()
        for (entry in history) {
            val weight = 2.0.pow(-(now - entry.optLong("lastWatchedAt")).coerceAtLeast(0) / (21 * 86400000.0))
            val channel = entry.optString("channelId")
            if (channel in approved) {
                channelRaw[channel] = (channelRaw[channel] ?: 0.0) + weight * (entry.optDouble("ratio", 0.0) + if (entry.optBoolean("completed")) .5 else 0.0)
                if (entry.optInt("plays") > 0) channelSeen[channel] = (channelSeen[channel] ?: 0) + 1
            }
            val sign = when { entry.optBoolean("completed") -> 1; abandoned(entry) -> -1; else -> 0 }
            if (sign != 0) words(entry.optString("title")).forEach { topic[it] = (topic[it] ?: 0.0) + sign * weight }
        }
        val maxChannel = channelRaw.values.maxOrNull() ?: 0.0
        val durations = history.filter { it.optBoolean("completed") }.map { it.optDouble("duration") }.filter { it > 0 }.sorted()
        val median = if (durations.isEmpty()) 0.0 else (durations[(durations.size - 1) / 2] + durations[durations.size / 2]) / 2
        data class Ranked(val video: YouTubeShelfVideo, val score: Double, val tie: Long)
        val ranked = videos.filter { it.channelId in approved && !it.isShort && (it.duration == null || it.duration >= 61) }
            .distinctBy { it.videoId }.filter { video ->
                val entry = byId[video.videoId]
                entry == null || !entry.optBoolean("completed") && !(entry.optInt("plays") >= 2 && entry.optDouble("ratio") < .25)
            }.map { video ->
                val ratio = byId[video.videoId]?.optDouble("ratio", 0.0) ?: 0.0
                val terms = words(video.title)
                val topicScore = if (terms.isEmpty()) 0.0 else (terms.sumOf { topic[it] ?: 0.0 } / terms.size).coerceIn(-1.0, 1.0)
                val lengthScore = if (median == 0.0 || video.duration == null || video.duration == 0) .5 else (2 - abs(log2(video.duration / median))).coerceIn(0.0, 1.0)
                val age = (now - YouTubeShelfRepository.published(video.publishedAt, now)).coerceAtLeast(0)
                val score = 3 * (if (maxChannel > 0) (channelRaw[video.channelId] ?: 0.0) / maxChannel else 0.0) +
                    1.5 * topicScore + lengthScore + 1.5 * 2.0.pow(-age / (14 * 86400000.0)) + if (ratio > .05 && ratio < .9) 10 else 0
                Ranked(video, score, hash("${now / 86400000}:${video.videoId}"))
            }.sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.tie }.thenBy { it.video.videoId }).toMutableList()
        return buildList {
            fun blocked(video: YouTubeShelfVideo) = size >= 2 && takeLast(2).all { it.channelId == video.channelId }
            while (size < 20 && ranked.isNotEmpty()) {
                var pool: List<Ranked> = ranked
                if ((size + 1) % 5 == 0) {
                    val fewest = ranked.minOf { channelSeen[it.video.channelId] ?: 0 }
                    val exploring = ranked.filter { (channelSeen[it.video.channelId] ?: 0) == fewest }
                    if (exploring.any { !blocked(it.video) }) pool = exploring
                }
                val pick = pool.firstOrNull { !blocked(it.video) } ?: ranked.first()
                add(pick.video); ranked.remove(pick)
            }
        }
    }
}
