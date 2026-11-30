package com.orgista.openpanel

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NativeShelvesScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val book = HomeTile("library:book", "A book", kind = "library", action = HomeAction.Publication("book"))
    private val audio = HomeTile("library:audio", "An audiobook", kind = "library", action = HomeAction.Publication("audio"), symbol = "audio")
    private val channel = YouTubeShelfSource("channel:one", "channel", "UUabcdefghijklmnopqrstuv", "UCabcdefghijklmnopqrstuv", "A channel").tile()
    private val video = YouTubeShelfVideo("abcdefghijk", "A video", "UCabcdefghijklmnopqrstuv", "A channel", duration = 125).tile(null)
    private val state = HomeState(loading = false, sections = listOf(HomeSection("library", "Books & Audio", listOf(book, audio)), HomeSection("channels", "Channels", listOf(channel)), HomeSection("videos", "Videos", listOf(video))))

    @Test fun bookAndAudioTapDispatchTypedReaderActions() {
        val actions = mutableListOf<HomeAction?>()
        compose.setContent { NativeHomeScreen(state, television = false, onLaunch = { actions += it.action }, onSettings = {}) }
        compose.onNodeWithText("A book").performClick()
        compose.onNodeWithText("An audiobook").performClick()
        compose.runOnIdle { assertEquals(listOf(HomeAction.Publication("book"), HomeAction.Publication("audio")), actions) }
    }

    @Test fun channelWithoutArtworkUsesItsInitialAndStillLaunches() {
        var launched = false
        compose.setContent {
            HomeTileCard(channel.copy(artworkUrl = null), false, null, false, Modifier.size(120.dp, 150.dp),
                {}, {}, {}, { launched = true })
        }
        compose.onNodeWithText("A").assertIsDisplayed()
        compose.onNode(hasText("A channel") and hasClickAction()).performClick()
        compose.runOnIdle { assertTrue(launched) }
    }

    @Test fun artworkArrivalKeepsPortraitBounds() {
        var image by mutableStateOf<Bitmap?>(null)
        compose.setContent {
            HomeTileCard(book, false, image, false, Modifier.size(224.dp, 348.dp).testTag("book"), {}, {}, {}, {})
        }
        val before = compose.onNodeWithTag("book").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { image = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888) }
        assertEquals(before, compose.onNodeWithTag("book").fetchSemanticsNode().boundsInRoot)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun phoneShelvesScrollAndPlayVideoWithDuration() {
        var action: HomeAction? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 800.dp))) {
                NativeHomeScreen(state, television = false, onLaunch = { action = it.action }, onSettings = {})
            }
        }
        compose.onNodeWithTag("native-home-grid").performScrollToIndex(6)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.io.File(context.getExternalFilesDir(null), "native-step4").apply { mkdirs() }
        androidx.test.uiautomator.UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()).takeScreenshot(java.io.File(directory, "phone-shelves.png"))
        compose.onNodeWithText("2:05").assertIsDisplayed()
        compose.onNode(hasText("A video") and hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(video.action, action) }
    }

    @Test fun tvDpadMovesAcrossLibraryAndIntoApprovedChannel() {
        var action: HomeAction? = null
        compose.setContent { NativeHomeScreen(state, television = true, onLaunch = { action = it.action }, onSettings = {}) }
        compose.onNode(hasText("A book") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(hasText("A book") and hasClickAction()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNode(hasText("An audiobook") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(hasText("A channel") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(channel.action, action) }
    }
}
