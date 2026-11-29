package com.orgista.openpanel

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class NativeYouTubeTest {
    private val channel = "UCabcdefghijklmnopqrstuv"
    private val other = "UCzyxwvutsrqponmlkjihgfe"
    private val video = "abcdefghijk"
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    @Test fun embedKeepsThePrivacyDomainAndOrigin() {
        val url = YouTubePlayback.embedUrl(YouTubePlayable("video", video, "A"))
        assertTrue(url.startsWith("https://www.youtube-nocookie.com/embed/$video?autoplay=1&playsinline=1&controls=1&rel=0&enablejsapi=1&fs=1&iv_load_policy=3"))
        assertTrue(url.endsWith("&origin=https%3A%2F%2Fcom.orgista.openpanel"))
        val list = YouTubePlayback.embedUrl(YouTubePlayable("channel", "UU" + channel.drop(2), "C", "playlist"))
        assertTrue(list.startsWith("https://www.youtube-nocookie.com/embed?"))
        assertTrue(list.endsWith("&listType=playlist&list=UU${channel.drop(2)}"))
        assertTrue(YouTubePlayback.embedUrl(YouTubePlayable("channel", "handle", "C", "user_uploads")).contains("listType=user_uploads&list=handle"))
        assertFalse(YouTubePlayback.embedUrl(YouTubePlayable("video", video, "A"), "javascript:alert(1)").contains("origin="))
    }

    @Test fun playerCannotNavigateItsPageOrOpenNonHttpsFrames() {
        assertFalse(YouTubePlayback.navigationAllowed("https://www.youtube.com/watch?v=$video", mainFrame = true))
        assertFalse(YouTubePlayback.navigationAllowed("https://com.orgista.openpanel/", mainFrame = true))
        assertTrue(YouTubePlayback.navigationAllowed("https://www.youtube-nocookie.com/embed/$video", mainFrame = false))
        assertFalse(YouTubePlayback.navigationAllowed("intent://watch#Intent;scheme=vnd.youtube;end", mainFrame = false))
        assertFalse(YouTubePlayback.navigationAllowed("http://example.com/", mainFrame = false))
        assertFalse(YouTubePlayback.navigationAllowed("market://details?id=x", mainFrame = false))
        assertFalse(YouTubePlayback.navigationAllowed("not a url", mainFrame = false))
    }

    @Test fun progressIsClampedNewestFirstAndBounded() {
        var stored: String? = "[{\"videoId\":\"bad\",\"position\":1,\"duration\":2,\"updatedAt\":1}]"
        stored = YouTubePlayback.saveProgress(stored, YouTubeProgressEntry(video, 500.0, 120.0, 10))
        stored = YouTubePlayback.saveProgress(stored, YouTubeProgressEntry("bcdefghijkl", 30.0, 60.0, 20))
        val entries = JSONArray(stored)
        assertEquals(2, entries.length())
        assertEquals("bcdefghijkl", entries.getJSONObject(0).getString("videoId"))
        assertEquals(120.0, YouTubePlayback.progress(stored).getValue(video).position, 0.0)
        assertNull(YouTubePlayback.saveProgress(stored, YouTubeProgressEntry(video, 5.0, 0.0, 30)))
        assertNull(YouTubePlayback.saveProgress(stored, YouTubeProgressEntry("short", 5.0, 10.0, 30)))
        var many: String? = null
        for (index in 0 until 520) many = YouTubePlayback.saveProgress(many, YouTubeProgressEntry("v%010d".format(index), 1.0, 10.0, index.toLong()))
        assertEquals(500, JSONArray(many).length())
        assertEquals("v0000000519", JSONArray(many).getJSONObject(0).getString("videoId"))
    }

    @Test fun historyCountsOnePlayPerSessionAndKeepsTheFurthestPoint() {
        val counted = mutableSetOf<String>()
        val sample = YouTubeWatchSample(video, channel, "Lesson", 100.0, 10.0)
        var history = YouTubePlayback.recordWatch(null, sample, now, counted)
        assertEquals(0, JSONArray(history).getJSONObject(0).getInt("plays"))
        history = YouTubePlayback.recordWatch(history, sample.copy(position = 25.0), now + 1, counted)
        history = YouTubePlayback.recordWatch(history, sample.copy(position = 95.0, channelId = ""), now + 2, counted)
        history = YouTubePlayback.recordWatch(history, sample.copy(position = 40.0), now + 3, counted)
        val entry = JSONArray(history).getJSONObject(0)
        assertEquals(1, entry.getInt("plays"))
        assertEquals(.95, entry.getDouble("ratio"), 1e-9)
        assertTrue(entry.getBoolean("completed"))
        assertEquals(channel, entry.getString("channelId"))
        assertEquals(now, entry.getLong("firstWatchedAt"))
        assertEquals(now + 3, entry.getLong("lastWatchedAt"))
        assertNull(YouTubePlayback.recordWatch(history, sample.copy(position = 0.0), now, counted))
        // A new player session counts a new play.
        history = YouTubePlayback.recordWatch(history, sample.copy(position = 30.0), now + 4, mutableSetOf())
        assertEquals(2, JSONArray(history).getJSONObject(0).getInt("plays"))
        assertTrue(YouTubePlayback.isPlay(30.0, 1000.0))
        assertTrue(YouTubePlayback.isPlay(12.0, 60.0))
        assertFalse(YouTubePlayback.isPlay(11.0, 60.0))
    }

    private val approved = listOf(
        YouTubeShelfSource("video:$video", "video", video, video, "Direct"),
        YouTubeShelfSource("channel:$channel", "channel", "UU" + channel.drop(2), channel, "Channel"),
        YouTubeShelfSource("managed:$other", "channel", "UU" + other.drop(2), other, "Managed"),
    )

    @Test fun rewardsFollowTheApprovalThatCoversTheCompletion() {
        val rewards = JSONObject().put("video:$video", 5).put("channel:$channel", 10).put("managed:$other", 61)
        val full = YouTubeWatchSample(video, "", "A", 100.0, 100.0)
        assertEquals(5, YouTubePlayback.rewardMinutes(full, 90.0, approved, rewards))
        assertEquals(0, YouTubePlayback.rewardMinutes(full, 89.0, approved, rewards))
        assertEquals(0, YouTubePlayback.rewardMinutes(full.copy(position = 99.0), 100.0, approved, rewards))
        val fromChannel = YouTubeWatchSample("zzzzzzzzzzz", channel, "B", 100.0, 100.0)
        assertEquals(10, YouTubePlayback.rewardMinutes(fromChannel, 95.0, approved, rewards))
        assertEquals(0, YouTubePlayback.rewardMinutes(fromChannel.copy(channelId = ""), 95.0, approved, rewards))
        // Out-of-range reward minutes are ignored, like getVideoRewards.
        assertEquals(0, YouTubePlayback.rewardMinutes(fromChannel.copy(channelId = other), 95.0, approved, rewards))
    }

    @Test fun earnedTimeAwardsRespectClaimsCapAndDay() {
        val empty = NativeEarnedTime.empty(now)
        val (first, added) = YouTubePlayback.award(empty, 10, "video:$video", 15, now)
        assertEquals(10, added)
        val (second, again) = YouTubePlayback.award(first, 10, "video:$video", 15, now)
        assertEquals(0, again); assertSame(first, second)
        val (capped, partial) = YouTubePlayback.award(first, 10, "video:other", 15, now)
        assertEquals(5, partial); assertEquals(15, capped.awardedMinutes); assertEquals(listOf("video:$video", "video:other"), capped.claims)
        val (tomorrow, fresh) = YouTubePlayback.award(capped, 10, "video:$video", 15, now + day)
        assertEquals(10, fresh); assertEquals(listOf("video:$video"), tomorrow.claims)
        assertEquals(0, YouTubePlayback.award(empty, 10, "x", 1441, now).second)
        val encoded = YouTubePlayback.encodeLedger(capped)
        assertEquals(capped, YouTubePlayback.ledger(encoded, now))
        assertEquals(NativeEarnedTime.empty(now + day), YouTubePlayback.ledger(encoded, now + day))
        assertEquals(empty, YouTubePlayback.ledger("{\"day\":\"${empty.day}\",\"minutes\":5,\"awardedMinutes\":2,\"claims\":[]}", now))
    }

    @Test fun watchedSecondsCountOnlyRealPlaybackAndAttributeRewardChannels() {
        val playable = YouTubePlayable("video", video, "A", channelId = channel, rewardChannelId = channel)
        val tracker = YouTubeWatchTracker(playable, trackProgress = true, rewards = true)
        fun sample(position: Double, actual: String = channel) = YouTubeWatchTracker.Sample(video, "Title", actual, position, 100.0)
        assertNull(tracker.state(1, sample(0.0), 0).completion)
        // Seeking ahead does not count: the smaller of wall time and playhead movement is used.
        var at = 0L
        var position = 0.0
        repeat(95) { at += 1000; position += 1.0; tracker.tick(sample(position), at) }
        tracker.tick(sample(position + 50), at + 1000)
        val end = tracker.state(0, sample(100.0), at + 2000)
        assertNotNull(end.completion)
        assertEquals(channel, end.completion!!.first.channelId)
        assertEquals(100.0, end.completion!!.first.position, 0.0)
        assertTrue(end.completion!!.second in 95.0..97.0)
        assertTrue(end.revealUpNext)
        assertEquals(100.0, end.watch!!.position, 0.0)
        // Another channel's video (same-channel navigation inside the embed) never earns the channel reward.
        val elsewhere = YouTubeWatchTracker(playable, trackProgress = false, rewards = true)
        elsewhere.state(1, sample(0.0, other), 0)
        assertEquals("", elsewhere.state(0, sample(100.0, other), 100_000).completion!!.first.channelId)
        assertNull(elsewhere.tick(sample(1.0), 1).watch)
        // Without a reward channel the completion carries no channel.
        val plain = YouTubeWatchTracker(playable.copy(rewardChannelId = null), trackProgress = true, rewards = true)
        assertEquals("", plain.state(0, sample(100.0), 1).completion!!.first.channelId)
        assertFalse(YouTubeWatchTracker(playable, trackProgress = true, rewards = true).tick(sample(50.0), 2).revealUpNext)
    }

    @Test fun remotePlaybackReturnsToTheChannelOnlyWhenRecommendationsAreOff() {
        assertTrue(YouTubePlayback.shouldReturnToChannel(0, false))
        assertFalse(YouTubePlayback.shouldReturnToChannel(0, true))
        assertFalse(YouTubePlayback.shouldReturnToChannel(2, false))
    }

    private fun feedVideo(id: String, channelId: String, days: Int, duration: Int? = 300, short: Boolean = false) =
        YouTubeShelfVideo(id, "Title $id", channelId, "", "${days} days ago", duration, short)

    @Test fun upNextRanksRecommendationsThenFeedWithoutTheCurrentVideoOrShorts() {
        val sources = JSONArray(listOf(channel, other).map { id ->
            JSONObject().put("id", "channel:$id").put("kind", "channel").put("sourceId", "UU" + id.drop(2)).put("sourceLabel", id).put("title", "C $id").put("addedAt", 1)
        })
        val feeds = mapOf(
            channel to listOf(feedVideo("aaaaaaaaaaa", channel, 1), feedVideo("bbbbbbbbbbb", channel, 2), feedVideo("sssssssssss", channel, 0, 30), feedVideo("ttttttttttt", channel, 0, null, true)),
            other to listOf(feedVideo("ccccccccccc", other, 3), feedVideo("ddddddddddd", other, 4)),
        )
        val repository = YouTubeShelfRepository(fetch = { feeds.getValue(it) }, now = { now })
        val noHistory = PanelState(imported = true, values = mapOf("openpanel.youtube.v2" to sources.toString(), "openpanel.adminSettings.v1" to "{\"recommendAfter\":0}"))
        repository.refresh(noHistory, null)
        val next = repository.upNext(noHistory, null, "aaaaaaaaaaa", emptyMap())
        // Round robin by channel, freshest first; Shorts and sub-minute videos never appear.
        assertEquals(listOf("ccccccccccc", "bbbbbbbbbbb", "ddddddddddd"), next.map { it.videoId })
        assertEquals("C $channel", next.first { it.channelId == channel }.channelTitle)
        // With enough history, a recommendation (resume bonus) is placed first.
        val history = JSONArray((0 until 3).map { index -> JSONObject().put("videoId", "hhhhhhhhhh$index").put("channelId", other).put("title", "Seen")
            .put("duration", 300).put("ratio", 1).put("completed", true).put("plays", 1).put("firstWatchedAt", now).put("lastWatchedAt", now) } +
            JSONObject().put("videoId", "ddddddddddd").put("channelId", other).put("title", "Title").put("duration", 300).put("ratio", .5)
                .put("completed", false).put("plays", 1).put("firstWatchedAt", now).put("lastWatchedAt", now))
        val watched = noHistory.copy(values = noHistory.values + mapOf("openpanel.adminSettings.v1" to "{\"recommendAfter\":3}", "openpanel.youtube.history.v1" to history.toString()))
        assertEquals("ddddddddddd", repository.upNext(watched, null, "aaaaaaaaaaa", emptyMap()).first().videoId)
        assertEquals(channel, repository.channelFor("bbbbbbbbbbb", noHistory, null)?.channelId)
        assertNull(repository.channelFor("zzzzzzzzzzz", noHistory, null))
        // A managed list replaces local channels, so their videos are no longer offered.
        val managed = JSONObject().put("youtubeChannels", JSONArray().put(other))
        assertTrue(repository.upNext(noHistory, managed, "", emptyMap()).none { it.channelId == channel })
    }

    @Test fun touchChannelPageHidesShortsAndRanksUnwatchedFirst() {
        val videos = listOf(YouTubeChannelVideo("aaaaaaaaaaa", "A", "", "1 day ago", 300), YouTubeChannelVideo("bbbbbbbbbbb", "B", "", "2 days ago", 45),
            YouTubeChannelVideo("ccccccccccc", "C", "", "3 days ago"), YouTubeChannelVideo("ddddddddddd", "D", "", "4 days ago", 600))
        val progress = mapOf("aaaaaaaaaaa" to JSONObject().put("position", 95).put("duration", 100), "ddddddddddd" to JSONObject().put("position", 50).put("duration", 100))
        assertEquals(listOf("ddddddddddd", "ccccccccccc", "aaaaaaaaaaa"),
            YouTubePlayback.touchChannelVideos(videos, channel, "C", progress, now).map { it.videoId })
    }

    @Test fun browserHelpersMatchTheWebCopyAndGrid() {
        assertEquals("Remove and re-add this channel in Admin to enable video browsing.", YouTubePlayback.readableFeedError("This channel must be re-added before its videos can be explored."))
        assertEquals("YouTube is temporarily limiting this channel. Try again shortly.", YouTubePlayback.readableFeedError("YouTube is temporarily limiting channel browsing"))
        assertEquals("OpenPanel could not reach YouTube. Check this device's network.", YouTubePlayback.readableFeedError("OpenPanel could not load this channel's videos. Check this device's network."))
        assertEquals("OpenPanel could not load this channel's recent videos.", YouTubePlayback.readableFeedError(null))
        assertEquals("Oct 31, 2026", YouTubePlayback.publishedLabel("2026-10-31T12:00:00Z"))
        assertEquals("3 days ago", YouTubePlayback.publishedLabel(" 3 days ago "))
        assertEquals("Upload", YouTubePlayback.publishedLabel(""))
        val a = YouTubeChannelVideo("aaaaaaaaaaa", "A", "", "")
        val b = YouTubeChannelVideo("bbbbbbbbbbb", "B", "", "")
        assertEquals(listOf(a, b), YouTubePlayback.mergeChannelVideos(listOf(a), listOf(a.copy(title = "dupe"), b)))
        assertEquals(4, channelGridTargetIndex(1, "ArrowDown", 6, 3))
        assertNull(channelGridTargetIndex(3, "ArrowLeft", 6, 3))
        assertNull(channelGridTargetIndex(2, "ArrowRight", 6, 3))
        assertNull(channelGridTargetIndex(4, "ArrowDown", 6, 3))
        assertNull(channelGridTargetIndex(0, "Enter", 6, 3))
    }

    @Test fun lockedSurfacesEndPlayback() {
        for (surface in listOf(SessionSurface.TimeLock, SessionSurface.Quiz, SessionSurface.Sleep, SessionSurface.Pin)) assertTrue(NativeYouTubePolicy.closesForGate(surface, false))
        assertFalse(NativeYouTubePolicy.closesForGate(SessionSurface.Home, false))
        assertTrue(NativeYouTubePolicy.closesForGate(SessionSurface.Home, true))
        assertTrue(NativeYouTubePolicy.closesForWebSurface("time-lock", false))
        assertTrue(NativeYouTubePolicy.closesForWebSurface("sleep", true))
        assertFalse(NativeYouTubePolicy.closesForWebSurface("sleep", false))
        assertFalse(NativeYouTubePolicy.closesForWebSurface("home", true))
        assertFalse(NativeYouTubePolicy.closesForWebSurface(null, true))
    }

    @Test fun kioskSettingsPreferManagedValues() {
        val state = PanelState(values = mapOf("openpanel.adminSettings.v1" to "{\"allowSameChannelRecommendations\":false,\"recommendAfter\":10,\"autoplayNext\":true}"))
        assertEquals(YouTubeKioskSettings(false, 10, true), YouTubeKioskSettings.read(state, null))
        assertEquals(YouTubeKioskSettings(true, 5, false), YouTubeKioskSettings.read(PanelState(), null))
        val managed = JSONObject().put("kiosk", JSONObject().put("youtubeSameChannelRecommendations", true).put("youtubeRecommendAfter", 0).put("youtubeAutoplay", false))
        assertEquals(YouTubeKioskSettings(true, 0, false), YouTubeKioskSettings.read(state, managed))
    }

    @Test fun playerPollParsesTheDoubleEncodedPageResult() {
        val page = JSONObject().put("ready", true).put("state", 1).put("videoId", video).put("title", "T").put("channelId", channel).put("time", 12.5).put("duration", 100)
            .put("events", JSONArray().put(JSONObject().put("type", "state").put("data", 0).put("videoId", "bad").put("time", 1).put("duration", 2)))
        val poll = YouTubePlayerPoll.parse(JSONObject.quote(page.toString()))!!
        assertTrue(poll.ready); assertEquals(1, poll.state)
        assertEquals(YouTubeWatchTracker.Sample(video, "T", channel, 12.5, 100.0), poll.sample)
        assertEquals("", poll.events.single().sample!!.videoId)
        assertEquals(0, poll.events.single().data)
        assertNull(YouTubePlayerPoll.parse("null"))
        assertNull(YouTubePlayerPoll.parse("\"not json\""))
    }

    @Test fun playerPageHoldsOnlyTheSandboxedPrivacyIframe() {
        val page = YouTubePlayerWebView.page(YouTubePlayback.embedUrl(YouTubePlayable("video", video, "A")), touch = true, resume = 42.0)
        assertTrue(page.contains("sandbox=\"allow-scripts allow-same-origin allow-presentation\""))
        assertFalse(page.contains("allow-top-navigation")); assertFalse(page.contains("allow-popups"))
        assertTrue(page.contains("src=\"https://www.youtube-nocookie.com/embed/$video?autoplay=1&amp;"))
        assertTrue(page.contains("\"resume\":42"))
        assertEquals(1, Regex("<iframe").findAll(page).count())
    }

    @Test fun repositoryBuffersProgressAndAwardsOncePerVideo() = runBlocking {
        val directory = File("build/youtube-tests/${UUID.randomUUID()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PanelStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(directory, "state.preferences_pb") }), scope,
                MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(mapOf("openpanel.youtube.v2" to JSONArray().put(JSONObject().put("id", "video:$video").put("kind", "video")
                .put("sourceId", video).put("sourceLabel", video).put("title", "A").put("addedAt", 1)).toString(),
                "openpanel.video-rewards.v1" to "{\"video:$video\":20}", "openpanel.time-limits.v1" to "{\"earnedCapMinutes\":30}"))
            var clock = now
            val repository = NativeYouTubeRepository(store, { JSONObject(it.values["openpanel.time-limits.v1"] ?: "{}") }, { null }, { clock })
            repository.newSession()
            repository.record(YouTubeWatchSample(video, "", "A", 100.0, 40.0))
            clock += 1000
            repository.record(YouTubeWatchSample(video, "", "A", 100.0, 41.0))
            assertNull(store.snapshot().values[NativeYouTubeRepository.PROGRESS])
            assertEquals(41.0, repository.progress().getValue(video).position, 0.0)
            repository.flush()
            val saved = store.snapshot()
            assertEquals(41.0, YouTubePlayback.progress(saved.values[NativeYouTubeRepository.PROGRESS]).getValue(video).position, 0.0)
            assertEquals(1, YouTubePlayback.history(saved.values[NativeYouTubeRepository.HISTORY]).single().getInt("plays"))
            val done = YouTubeWatchSample(video, "", "A", 100.0, 100.0)
            assertEquals(20, repository.award(done, 95.0))
            assertEquals(0, repository.award(done, 95.0))
            val ledger = YouTubePlayback.ledger(store.snapshot().values[NativeYouTubeRepository.EARNED], clock)
            assertEquals(20, ledger.minutes); assertEquals(listOf("video:$video"), ledger.claims)
            assertEquals(0, repository.award(YouTubeWatchSample("bcdefghijkl", "", "B", 100.0, 100.0), 95.0))
        } finally { scope.cancel() }
    }
}
