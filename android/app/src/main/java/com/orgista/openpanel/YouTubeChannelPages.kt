package com.orgista.openpanel

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

/** Channel catalog pages for the native browser: the requests and parsers the old bridge getYouTubeChannelVideos used. */
class YouTubeChannelPages(private val client: OkHttpClient = YouTubeVerifier.HTTP_CLIENT) {
    class PageError(message: String) : Exception(message)
    private data class Cursor(val channelId: String, val apiKey: String, val clientVersion: String, val continuation: String)
    private val cursors = linkedMapOf<String, Cursor>()
    private val firstPages = mutableMapOf<String, Pair<Long, YouTubeChannelPage>>()

    /** Touch caches the first page for five minutes, like youtubeChannelVideos.ts; refresh always fetches. */
    fun first(channelId: String, refresh: Boolean = false, cache: Boolean = true, now: Long = System.currentTimeMillis()): YouTubeChannelPage {
        if (!YouTubePlayback.validChannel(channelId)) throw PageError("This channel must be re-added before its videos can be explored.")
        if (cache && !refresh) synchronized(firstPages) { firstPages[channelId]?.takeIf { it.first > now }?.let { return it.second } }
        val page = try { catalog(channelId) } catch (error: PageError) { throw error } catch (_: Exception) { feed(channelId) }
        if (cache) synchronized(firstPages) { firstPages[channelId] = now + 5 * 60_000 to page }
        return page
    }

    fun next(channelId: String, pageToken: String): YouTubeChannelPage {
        val cursor = synchronized(cursors) { cursors[pageToken] }
        if (cursor == null || cursor.channelId != channelId) throw PageError("This channel page expired. Refresh the channel and try again.")
        val clientVersion = YouTubeChannelCatalogParser.validateClientVersion(cursor.clientVersion)
        val continuation = YouTubeChannelCatalogParser.validateContinuation(cursor.continuation)
        val payload = JSONObject().put("context", JSONObject().put("client", JSONObject().put("clientName", "MWEB")
            .put("clientVersion", clientVersion).put("hl", "en").put("gl", "US"))).put("continuation", continuation)
        val request = YouTubeVerifier.request(YouTubeChannelCatalogParser.continuationUrl(cursor.apiKey), "application/json")
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", YouTubeChannelCatalogParser.pageUrl(cursor.channelId))
            .header("X-YouTube-Client-Name", "2")
            .header("X-YouTube-Client-Version", clientVersion)
            .post(payload.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val body = YouTubeVerifier.readResponseBody(response)
                if (response.code == 429) throw PageError("YouTube is temporarily limiting channel browsing")
                if (!response.isSuccessful) throw PageError("OpenPanel could not load older channel videos")
                val page = YouTubeChannelCatalogParser.parseContinuation(body)
                synchronized(cursors) { cursors.remove(pageToken) }
                return page(channelId, "", page, cursor.apiKey, clientVersion)
            }
        } catch (error: PageError) { throw error }
        catch (error: IllegalArgumentException) { throw PageError(error.message ?: "OpenPanel could not load older channel videos") }
        catch (_: Exception) { throw PageError("OpenPanel could not load older channel videos. Check this device's network.") }
    }

    private fun catalog(channelId: String): YouTubeChannelPage {
        val request = YouTubeVerifier.getRequest(YouTubeChannelCatalogParser.pageUrl(channelId), "text/html,application/xhtml+xml").build()
        client.newCall(request).execute().use { response ->
            val body = YouTubeVerifier.readResponseBody(response)
            if (!response.isSuccessful) throw IllegalArgumentException("YouTube channel catalog is temporarily unavailable")
            val page = YouTubeChannelCatalogParser.parseInitialPage(body, channelId)
            val title = try { YouTubeChannelResolver.parseVerifiedPage(body).title } catch (_: IllegalArgumentException) { "YouTube Channel" }
            return page(channelId, title, page, page.apiKey, page.clientVersion)
        }
    }

    private fun feed(channelId: String): YouTubeChannelPage {
        val request = YouTubeVerifier.getRequest(YouTubeChannelFeedParser.feedUrl(channelId), "application/atom+xml,application/xml,text/xml").build()
        try {
            client.newCall(request).execute().use { response ->
                val body = YouTubeVerifier.readResponseBody(response)
                when {
                    response.code == 404 -> throw PageError("This channel's recent videos are unavailable")
                    response.code == 429 -> throw PageError("YouTube is temporarily limiting channel browsing")
                    !response.isSuccessful -> throw PageError("OpenPanel could not load this channel's videos")
                }
                val parsed = YouTubeChannelFeedParser.parse(body, channelId)
                return YouTubeChannelPage(YouTubeVerifier.plainText(parsed.channelTitle), parsed.videos.map {
                    YouTubeChannelVideo(it.videoId, YouTubeVerifier.plainText(it.title), it.thumbnailUrl, it.publishedAt)
                }, null, "recent-feed")
            }
        } catch (error: PageError) { throw error }
        catch (error: IllegalArgumentException) { throw PageError(error.message ?: "OpenPanel could not load this channel's videos") }
        catch (_: Exception) { throw PageError("OpenPanel could not load this channel's videos. Check this device's network.") }
    }

    private fun page(channelId: String, title: String, page: YouTubeChannelCatalogParser.CatalogPage, apiKey: String, clientVersion: String): YouTubeChannelPage {
        val token = page.continuation?.takeIf { it.isNotEmpty() }?.let { continuation ->
            val id = UUID.randomUUID().toString()
            synchronized(cursors) {
                if (cursors.size >= 64) cursors.remove(cursors.keys.first())
                cursors[id] = Cursor(channelId, apiKey, clientVersion, YouTubeChannelCatalogParser.validateContinuation(continuation))
            }
            id
        }
        return YouTubeChannelPage(YouTubeVerifier.plainText(title), page.videos.map {
            YouTubeChannelVideo(it.videoId, YouTubeVerifier.plainText(it.title), it.thumbnailUrl, it.publishedAt, it.duration)
        }, token, "channel-page")
    }
}
