package com.orgista.openpanel

import org.json.JSONArray
import org.json.JSONObject

sealed interface HomeAction {
    data class Publication(val id: String) : HomeAction
    data object BrowseLibrary : HomeAction
    data class YouTube(val source: YouTubeShelfSource, val channelId: String? = null, val approvalId: String? = null) : HomeAction
    data class Link(val url: String) : HomeAction
    data object Quiz : HomeAction
}

object LibraryShelfPolicy {
    fun section(publications: JSONArray, enabled: Boolean): HomeSection? {
        if (!enabled) return null
        val books = (0 until publications.length()).mapNotNull { publications.optJSONObject(it) }
            .filter { it.optString("id").isNotBlank() }.distinctBy { it.getString("id") }
            .sortedByDescending { if (it.isNull("lastOpenedAt")) it.optLong("addedAt") else it.optLong("lastOpenedAt") }
            .take(60)
            .map { book ->
                val audio = book.optString("format") in setOf("audio", "audiobook")
                HomeTile("library:${book.getString("id")}", book.optString("title"), kind = "library",
                    artworkUrl = book.optString("coverUrl").takeUnless { it.isBlank() || it == "null" },
                    action = HomeAction.Publication(book.getString("id")), symbol = if (audio) "audio" else "library")
            }
        return HomeSection("library", "Books & Audio", listOf(HomeTile("library:browse", "Browse Library", kind = "library", action = HomeAction.BrowseLibrary, symbol = "catalog")) + books)
    }
}

data class YouTubeShelfSource(val id: String, val kind: String, val sourceId: String, val sourceLabel: String,
    val title: String, val thumbnailUrl: String? = null, val addedAt: Long = 0, val listType: String? = null) {
    val channelId: String get() = if (kind != "channel") "" else when {
        Regex("UC[A-Za-z0-9_-]{22}").matches(sourceLabel) -> sourceLabel
        Regex("UU[A-Za-z0-9_-]{22}").matches(sourceId) -> "UC" + sourceId.drop(2)
        else -> ""
    }
    val displayTitle: String get() = if (kind == "channel" && (title.isBlank() || title.trim() in setOf(sourceId, sourceLabel, channelId) || Regex("YouTube Channel(?: UC[A-Za-z0-9_-]{22})?", RegexOption.IGNORE_CASE).matches(title.trim()))) "YouTube Channel" else title
    fun tile() = HomeTile("yt:$id", displayTitle, artworkUrl = if (kind == "video") "https://i.ytimg.com/vi/$sourceId/hqdefault.jpg" else thumbnailUrl, kind = if (kind == "channel") "channel" else "video", action = HomeAction.YouTube(this))
}

data class YouTubeShelfVideo(val videoId: String, val title: String, val channelId: String, val channelTitle: String,
    val publishedAt: String = "", val duration: Int? = null, val isShort: Boolean = false) {
    fun tile(progress: JSONObject?, approvalId: String? = null) = HomeTile("yt:video:$videoId", title,
        artworkUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg", kind = "video",
        action = HomeAction.YouTube(YouTubeShelfSource("video:$videoId", "video", videoId, videoId, title), channelId, approvalId),
        subtitle = channelTitle, duration = duration ?: progress?.optInt("duration"),
        progress = progress?.let { if (it.optDouble("duration") > 0) (it.optDouble("position") / it.getDouble("duration")).toFloat().coerceIn(0f, 1f) else 0f } ?: 0f)
}
