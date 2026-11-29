package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Every state of the native channel browser and player chrome, at tablet, phone and TV sizes. */
class NativeYouTubeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var contentSet = false
    private fun show(block: @Composable () -> Unit) {
        if (!contentSet) { contentSet = true; compose.setContent { key(content) { content?.invoke() } } }
        compose.runOnIdle { content = block }
        compose.waitForIdle()
    }
    private val captures = java.io.File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "native-youtube").apply { mkdirs() }
    private fun capture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.FileOutputStream(java.io.File(captures, "$name.png")).use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    /** Remote layouts run with key input, as on a TV (touch mode off). */
    private fun remoteInput() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }
    private val channelId = "UCabcdefghijklmnopqrstuv"
    private val channel = YouTubeShelfSource("channel:$channelId", "channel", "UU" + channelId.drop(2), channelId, "Science Channel")
    private val videos = listOf(
        YouTubeChannelVideo("aaaaaaaaaaa", "Science Stories", "", "2026-10-31T12:00:00Z", 120),
        YouTubeChannelVideo("bbbbbbbbbbb", "A Short Clip", "", "2026-10-30T12:00:00Z", 40),
        YouTubeChannelVideo("ccccccccccc", "Space Lesson", "", "2026-10-29T12:00:00Z", 600),
    )
    private val tablet = Modifier.requiredSize(1280.dp, 800.dp)
    private val phone = Modifier.requiredSize(412.dp, 800.dp)
    private val tv = Modifier.requiredSize(960.dp, 540.dp)

    private fun browser(ui: YouTubeBrowserUi, touch: Boolean, size: Modifier, active: Boolean = true, onBack: () -> Unit = {}, onRefresh: () -> Unit = {},
        onLoadMore: () -> Unit = {}, onPlay: (Int, YouTubeChannelVideo) -> Unit = { _, _ -> }) {
        if (!touch) remoteInput()
        show { Box(size) { NativeYouTubeChannelBrowser(ui, touch, active, onBack, onRefresh, onLoadMore, onPlay) } }
    }

    private fun loaded(source: String = "channel-page", next: String? = null) = YouTubeBrowserUi(channel).apply {
        loading = false; this.videos = this@NativeYouTubeScreenTest.videos; catalogSource = source; nextPageToken = next
    }

    @Test fun touchBrowserShowsLoadingThenRankedVideosWithoutShorts() {
        for (size in listOf(tablet, phone)) {
            val ui = YouTubeBrowserUi(channel)
            var played: Pair<Int, String>? = null
            var back = 0; var refresh = 0
            browser(ui, true, size, onBack = { back++ }, onRefresh = { refresh++ }, onPlay = { index, video -> played = index to video.videoId })
            compose.onNodeWithTag("yt-loading").assertExists()
            capture("touch-loading-" + if (size === phone) "phone" else "tablet")
            compose.onNodeWithText("Science Channel").assertIsDisplayed()
            compose.onNodeWithContentDescription("Refresh channel").assertIsNotEnabled()
            compose.runOnIdle { ui.videos = videos; ui.loading = false }
            compose.onNodeWithContentDescription("Refresh channel").assertIsEnabled().performClick()
            compose.onNodeWithContentDescription("Back to OpenPanel home").performClick()
            compose.onNodeWithTag("yt-card:aaaaaaaaaaa").assertIsDisplayed()
            compose.onNodeWithText("2:00").assertIsDisplayed()
            capture("touch-channel-" + if (size === phone) "phone" else "tablet")
            compose.onNodeWithText("A Short Clip").assertDoesNotExist()
            compose.onNodeWithContentDescription("Play Space Lesson").performClick()
            compose.runOnIdle { assertEquals(2 to "ccccccccccc", played); assertEquals(1, back); assertEquals(1, refresh) }
        }
    }

    @Test fun touchBrowserErrorEmptyAndPagingStates() {
        val ui = YouTubeBrowserUi(channel).apply { loading = false; error = "OpenPanel could not reach YouTube. Check this device's network." }
        var refresh = 0; var more = 0
        browser(ui, true, tablet, onRefresh = { refresh++ }, onLoadMore = { more++ })
        capture("touch-channel-error")
        compose.onNodeWithText("Try again").performClick()
        compose.runOnIdle { assertEquals(1, refresh) }
        compose.runOnIdle { ui.error = null; ui.videos = videos; ui.nextPageToken = "next" }
        // The visible "Load older videos" button loads the next page on its own, then by tap.
        compose.onNodeWithText("Load older videos").assertExists()
        compose.runOnIdle { assertEquals(1, more) }
        compose.runOnIdle { ui.loadMoreError = "YouTube is temporarily limiting this channel. Try again shortly." }
        compose.onAllNodesWithText("Try again").onFirst().performClick()
        compose.runOnIdle { assertEquals(2, more); ui.videos = emptyList(); ui.nextPageToken = null; ui.loadMoreError = null }
        compose.onNodeWithTag("yt-channel-grid").onChildren().assertCountEquals(0)
    }

    @Test fun remoteBrowserHeaderStatesAndRecentFeedNotice() {
        val ui = YouTubeBrowserUi(channel)
        browser(ui, false, tv)
        compose.onNodeWithText("Loading channel videos…").assertIsDisplayed()
        compose.onNodeWithText("Browse channel videos").assertIsDisplayed()
        compose.runOnIdle { ui.loading = false; ui.error = "Remove and re-add this channel in Admin to enable video browsing." }
        compose.onNodeWithText("Remove and re-add this channel in Admin to enable video browsing.").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsFocused()
        compose.runOnIdle { ui.error = null }
        compose.onNodeWithText("No videos are available for this channel.").assertIsDisplayed()
        compose.runOnIdle { ui.videos = videos; ui.catalogSource = "recent-feed" }
        compose.onNodeWithText("3 videos").assertIsDisplayed()
        compose.onNodeWithText("Showing recent uploads. YouTube's older channel catalog is temporarily unavailable.").assertIsDisplayed()
        compose.onNodeWithText("A Short Clip").assertIsDisplayed()
        compose.onNodeWithText("Oct 31, 2026").assertIsDisplayed()
        capture("tv-channel-recent-feed")
        compose.runOnIdle { ui.catalogSource = "channel-page" }
        compose.onNodeWithTag("yt-channel-grid").performScrollToNode(hasText("All available channel videos loaded"))
        compose.onNodeWithText("All available channel videos loaded").assertIsDisplayed()
    }

    @Test fun remoteBrowserFocusesTheLastPlayedTileAndPagesOnScroll() {
        val ui = loaded(next = "next").apply { lastPlayedIndex = 1 }
        var played = -1; var more = 0
        browser(ui, false, tablet, onLoadMore = { more++ }, onPlay = { index, _ -> played = index })
        compose.onNodeWithTag("yt-card:bbbbbbbbbbb").assertIsFocused()
        capture("tablet-remote-channel-focus")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("yt-card:ccccccccccc").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(2, played) }
        compose.onNodeWithTag("yt-channel-grid").performScrollToNode(hasText("Load older videos"))
        compose.runOnIdle { assertTrue(more >= 1) }
        compose.runOnIdle { ui.loadingMore = true }
        compose.onNodeWithText("Loading older videos…").assertExists()
        compose.runOnIdle { ui.loadingMore = false; ui.loadMoreError = "OpenPanel could not load older channel videos" }
        compose.onNodeWithText("OpenPanel could not load older channel videos").assertExists()
        val before = more
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("A failed page is not retried on its own", before, more) }
    }

    private fun player(ui: YouTubePlayerUi, touch: Boolean, size: Modifier, autoplay: Boolean = false, onExit: () -> Unit = {}, onFull: () -> Unit = {},
        onRelated: (YouTubeChannelVideo) -> Unit = {}, onUpNext: (YouTubeShelfVideo) -> Unit = {}) {
        if (!touch) remoteInput()
        show {
            Box(size) {
                NativeYouTubePlayerScreen(ui, touch, autoplay, { modifier -> Box(modifier.background(Color.DarkGray).testTag("surface")) },
                    onExit, onFull, onRelated, onUpNext)
            }
        }
    }

    private val upNext = listOf(
        YouTubeShelfVideo("ddddddddddd", "Next One", channelId, "Science Channel", duration = 300),
        YouTubeShelfVideo("eeeeeeeeeee", "Next Two", channelId, "Science Channel", duration = 300),
        YouTubeShelfVideo("fffffffffff", "Next Three", channelId, "Science Channel", duration = 300),
    )

    @Test fun touchPlayerKeepsYouTubeControlsAndOffersOnlyExit() {
        for (size in listOf(tablet, phone)) {
            val ui = YouTubePlayerUi(YouTubePlayable("video", "aaaaaaaaaaa", "Science Stories"))
            var exits = 0
            player(ui, true, size, onExit = { exits++ })
            compose.onNodeWithTag("surface").assertIsDisplayed()
            compose.onNodeWithContentDescription("Playing Science Stories").assertExists()
            compose.onNodeWithText("Exit").assertDoesNotExist()
            compose.onNodeWithText("Full Screen").assertDoesNotExist()
            compose.onNodeWithContentDescription("Exit video").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(1, exits) }
        }
    }

    @Test fun upNextStripThenEndedCountdownPlaysTheFirstCard() {
        val ui = YouTubePlayerUi(YouTubePlayable("video", "aaaaaaaaaaa", "Science Stories")).apply { this.upNext = this@NativeYouTubeScreenTest.upNext; showUpNext = true }
        val played = mutableListOf<String>()
        player(ui, true, tablet, autoplay = true, onUpNext = { played += it.videoId })
        compose.onNodeWithText("Up next").assertIsDisplayed()
        compose.onNodeWithText("Next Three").assertIsDisplayed()
        capture("touch-upnext-strip")
        compose.onNodeWithTag("yt-upnext-ring", useUnmergedTree = true).assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { ui.ended = true }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag("yt-upnext-ring", useUnmergedTree = true).assertExists()
        capture("touch-upnext-ended")
        compose.runOnIdle { assertTrue(played.isEmpty()) }
        compose.mainClock.advanceTimeBy(YouTubePlayback.AUTOPLAY_SECONDS * 1000L + 500)
        compose.runOnIdle { assertEquals(listOf("ddddddddddd"), played) }
    }

    @Test fun touchingUpNextCancelsAutoplayAndCloseDismissesIt() {
        val ui = YouTubePlayerUi(YouTubePlayable("video", "aaaaaaaaaaa", "Science Stories")).apply { this.upNext = this@NativeYouTubeScreenTest.upNext; showUpNext = true; ended = true }
        val played = mutableListOf<String>()
        compose.mainClock.autoAdvance = false
        player(ui, true, tablet, autoplay = true, onUpNext = { played += it.videoId })
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag("yt-upnext-ring", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("yt-upnext").performTouchInput { down(Offset(10f, 10f)); up() }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag("yt-upnext-ring", useUnmergedTree = true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(YouTubePlayback.AUTOPLAY_SECONDS * 1000L + 500)
        compose.runOnIdle { assertTrue(played.isEmpty()) }
        compose.onNodeWithContentDescription("Play Next Two").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(listOf("eeeeeeeeeee"), played) }
        compose.onNodeWithContentDescription("Close up next").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Up next").assertDoesNotExist()
        compose.runOnIdle { assertTrue(ui.upNextDismissed) }
    }

    @Test fun remotePlayerRevealsControlsOnAnyKeyAndHidesThemAgain() {
        val ui = YouTubePlayerUi(YouTubePlayable("channel", "UU" + channelId.drop(2), "Science Channel", "playlist", channelId))
        var exits = 0; var full = 0
        player(ui, false, tv, onExit = { exits++ }, onFull = { full++ })
        compose.onNodeWithContentDescription("Show playback controls").assertExists()
        assertFalse(ui.controlsVisible)
        compose.onNodeWithTag("yt-player").performKeyInput { pressKey(Key.DirectionDown) }
        compose.runOnIdle { assertTrue(ui.controlsVisible) }
        compose.onNodeWithContentDescription("Exit video").assertIsFocused()
        compose.onNodeWithContentDescription("Play in full screen").assertIsDisplayed()
        capture("tv-controls")
        compose.onNodeWithContentDescription("More videos from this channel").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(YouTubePlayback.CONTROLS_HIDE_MS + 500)
        compose.runOnIdle { assertFalse(ui.controlsVisible) }
        compose.onNodeWithContentDescription("Show playback controls").performClick()
        compose.onNodeWithContentDescription("Play in full screen").performClick()
        compose.runOnIdle { assertEquals(1, full); assertFalse(ui.controlsVisible) }
        compose.onNodeWithTag("yt-player").performKeyInput { pressKey(Key.Back) }
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun remoteSameChannelPickerPlaysTheChosenVideo() {
        val ui = YouTubePlayerUi(YouTubePlayable("channel", "UU" + channelId.drop(2), "Science Channel", "playlist", channelId)).apply {
            related = videos; relatedTitle = "Science Channel"
        }
        var chosen: String? = null
        player(ui, false, tablet, onRelated = { chosen = it.videoId })
        compose.onNodeWithTag("yt-player").performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithContentDescription("More videos from this channel").assertIsFocused().performClick()
        compose.onNodeWithText("More from Science Channel").assertIsDisplayed()
        capture("tablet-more-videos")
        compose.onNodeWithContentDescription("Close video picker").assertIsFocused()
        compose.onNodeWithContentDescription("Play Space Lesson").performClick()
        compose.runOnIdle { assertEquals("ccccccccccc", chosen) }
        compose.onNodeWithContentDescription("Close video picker").performClick()
        compose.onNodeWithText("More from Science Channel").assertDoesNotExist()
    }
}
