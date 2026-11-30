package com.orgista.openpanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeShelvesTest {
    private val channel = "UCabcdefghijklmnopqrstuv"
    private fun source(kind: String, id: String, added: Long = 0) = JSONObject()
        .put("id", "$kind:$id").put("kind", kind).put("sourceId", id).put("sourceLabel", id)
        .put("title", id).put("addedAt", added)
    private fun panel(vararg sources: JSONObject) = PanelState(values = mapOf("openpanel.youtube.v2" to JSONArray(sources.toList()).toString()))

    @Test fun libraryKeepsRecentOrderStableIdsAndAudioType() {
        val books = JSONArray("""[
            {"id":"old","title":"Book","format":"epub","addedAt":100},
            {"id":"audio","title":"Audio","format":"audio","addedAt":50,"lastOpenedAt":200},
            {"id":"old","title":"Duplicate","format":"pdf","addedAt":1}
        ]""")
        val section = LibraryShelfPolicy.section(books, true)!!
        assertEquals(listOf("library:browse", "library:audio", "library:old"), section.tiles.map { it.id })
        assertEquals(HomeAction.Publication("audio"), section.tiles[1].action)
        assertEquals("audio", section.tiles[1].symbol)
        assertNull(LibraryShelfPolicy.section(books, false))
    }

    @Test fun approvedSourcesReplaceOnlyManagedChannelsAndRejectInvalidIds() {
        val repository = YouTubeShelfRepository(fetch = { emptyList() })
        val local = panel(source("channel", channel), source("video", "abcdefghijk", 10), source("playlist", "PLabcdefghij"), source("video", "bad"))
        assertEquals(3, repository.sources(local, null).size)
        assertEquals(listOf("video", "playlist"), repository.sources(local, JSONObject().put("youtubeChannels", JSONArray())).map { it.kind })
        val managed = JSONObject().put("youtubeChannels", JSONArray().put(channel))
        val sources = repository.sources(local, managed)
        assertEquals(1, sources.count { it.kind == "channel" })
        assertEquals("managed:$channel", sources.last().id)
    }

    @Test fun feedIsBoundedDeduplicatedFiltersShortsAndRevokesRemovedChannels() {
        var requests = 0
        val repository = YouTubeShelfRepository(fetch = { id ->
            requests++
            listOf(YouTubeShelfVideo("abcdefghijk", "Video", id, "Channel", duration = 120),
                YouTubeShelfVideo("abcdefghijk", "Duplicate", id, "Channel"),
                YouTubeShelfVideo("short123456", "Short", id, "Channel", duration = 60),
                YouTubeShelfVideo("unapproved1", "Other channel", "UC0000000000000000000000", "Other"))
        })
        val state = panel(source("channel", channel))
        repository.refresh(state, null)
        repository.refresh(state, null)
        assertEquals(1, requests)
        val sections = repository.sections(state, null, false)
        assertEquals(listOf("Channels", "Videos"), sections.map { it.title })
        assertEquals(listOf("yt:video:abcdefghijk"), sections.last().tiles.map { it.id })
        assertTrue(repository.sections(panel(), null, false).isEmpty())
        val action = sections.last().tiles.single().action
        assertFalse(repository.approved(action, panel(), null))
        assertTrue(repository.approved(action, state, null))
    }

    @Test fun directVideosAndPlaylistsRemainReachableOnTouchAndTv() {
        val repository = YouTubeShelfRepository(fetch = { emptyList() })
        val state = panel(source("video", "abcdefghijk"), source("playlist", "PLabcdefghij"))
        for (tv in listOf(false, true)) {
            val tiles = repository.sections(state, null, tv).flatMap { it.tiles }
            assertEquals(2, tiles.size)
            assertEquals(setOf("yt:video:abcdefghijk", "yt:playlist:PLabcdefghij"), tiles.map { it.id }.toSet())
        }
    }

    @Test fun transientFeedFailureRetainsApprovedCacheAndAllowsRetry() {
        var now = 0L
        var fail = false
        val repository = YouTubeShelfRepository(fetch = { id ->
            if (fail) throw java.io.IOException("offline")
            listOf(YouTubeShelfVideo("abcdefghijk", "Video", id, "Channel"))
        }, now = { now })
        val state = panel(source("channel", channel))
        repository.refresh(state, null)
        now = 600_001; fail = true
        repository.refresh(state, null)
        assertEquals(1, repository.sections(state, null, false).last().tiles.size)
        assertTrue(repository.sections(panel(), null, false).isEmpty())
    }
    @Test fun feedPrioritizesResumeRotatesChannelsAndDemotesCompleted() {
        val other = "UC0000000000000000000000"
        val candidates = listOf(
            YouTubeShelfVideo("completed01", "Finished", channel, "One", "1 day ago"),
            YouTubeShelfVideo("newvideo001", "New", channel, "One", "1 day ago"),
            YouTubeShelfVideo("resumethis1", "Resume", channel, "One", "1 year ago"),
            YouTubeShelfVideo("othervideo1", "Other", other, "Two", "2 days ago"),
        )
        val progress = mapOf("resumethis1" to JSONObject("{\"position\":30,\"duration\":100}"), "completed01" to JSONObject("{\"position\":99,\"duration\":100}"))
        assertEquals(listOf("resumethis1", "othervideo1", "newvideo001", "completed01"), YouTubeShelfRepository.order(candidates, progress, 1800000000000).map { it.videoId })
    }

    @Test fun recommendationsUseWatchThresholdAndExcludeCompletedAndRepeatedAbandonment() {
        val history = listOf(
            JSONObject().put("videoId", "completed01").put("channelId", channel).put("title", "Space science").put("duration", 120).put("ratio", 1).put("completed", true).put("plays", 1).put("lastWatchedAt", 1000),
            JSONObject().put("videoId", "abandoned01").put("channelId", channel).put("title", "Space science").put("duration", 120).put("ratio", .1).put("completed", false).put("plays", 2).put("lastWatchedAt", 1000),
        )
        val videos = listOf("completed01", "abandoned01", "resumethis1", "newvideo001").map { YouTubeShelfVideo(it, "Space science", channel, "One", duration = 120) }
        assertTrue(YouTubeShelfRecommendations.recommend(videos, history, setOf(channel), 2000, 3).isEmpty())
        assertEquals(setOf("resumethis1", "newvideo001"), YouTubeShelfRecommendations.recommend(videos, history, setOf(channel), 2000, 1).map { it.videoId }.toSet())
    }

    @Test fun legacyApprovedVideosSurviveBeforeWebMigration() {
        val repository = YouTubeShelfRepository(fetch = { emptyList() })
        val state = PanelState(values = mapOf("openpanel.youtube.v1" to """[{"videoId":"abcdefghijk","title":"Legacy video","addedAt":10}]"""))
        assertEquals("Legacy video", repository.sources(state, null).single().title)
        assertEquals("video:abcdefghijk", repository.sources(state, null).single().id)
    }

    @Test fun legacyChannelHandlesResolveWithoutAWebShelf() {
        val repository = YouTubeShelfRepository(fetch = { id -> listOf(YouTubeShelfVideo("abcdefghijk", "Video", id, "Channel")) },
            resolve = { YouTubeShelfSource("channel:$channel", "channel", "UU" + channel.drop(2), channel, "Resolved channel") })
        val state = panel(source("channel", "legacyname"))
        repository.refresh(state, null)
        val shelves = repository.sections(state, null, false)
        assertEquals("Resolved channel", shelves.first().tiles.single().title)
        assertEquals("yt:channel:legacyname", shelves.first().tiles.single().id)
        assertEquals("yt:video:abcdefghijk", shelves.last().tiles.single().id)
    }

}
