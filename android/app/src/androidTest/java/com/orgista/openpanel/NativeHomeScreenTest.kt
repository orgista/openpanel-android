package com.orgista.openpanel

import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import android.content.Intent
import android.app.Activity
import android.app.Instrumentation
import androidx.activity.ComponentActivity
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasComponent
import androidx.test.espresso.intent.matcher.IntentMatchers.hasFlag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NativeHomeScreenTest {
    @Test fun televisionUsesTheWebCanvasScaleAndLandscapeAppCards() {
        compose.setContent { NativeHomeScreen(state, television = true, onLaunch = {}, onSettings = {}) }
        val scale = (compose.onRoot().fetchSemanticsNode().boundsInRoot.width / compose.density.density / 1600f).coerceAtMost(1f)
        val settings = compose.onNodeWithContentDescription("Open settings").fetchSemanticsNode().boundsInRoot
        assertEquals(32f * scale * compose.density.density, settings.width, 2f)
        val tile = compose.onNode(hasText("First app") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertEquals(288f / 176f, tile.width / tile.height, .03f)
        val second = compose.onNode(hasText("Second app") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertEquals(288f * scale * compose.density.density, second.width, 2f)
        val hero = compose.onNodeWithTag("tv-hero").fetchSemanticsNode().boundsInRoot
        assertEquals(520f * scale * compose.density.density, hero.height, 2f)
    }

    @Test fun televisionSkyRespectsMotionAndVisibility() {
        compose.mainClock.autoAdvance = false
        var active by androidx.compose.runtime.mutableStateOf(true)
        var motion by androidx.compose.runtime.mutableStateOf(true)
        val weather = state.copy(weather = "Denver · 49° · Partly Cloudy · H:55° L:38°", weatherPhase = "day")
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalHomeMotion provides motion, LocalHomeVisible provides active) {
                HomeWeatherSky(weather, androidx.compose.ui.Modifier.size(960.dp, 300.dp).testTag("sky"))
            }
        }
        fun frame() = compose.onNodeWithTag("sky").captureToImage().asAndroidBitmap()
        val moving = frame()
        compose.mainClock.advanceTimeBy(10_000)
        assertFalse("Visible sky should animate", moving.sameAs(frame()))
        compose.runOnUiThread { active = false }
        compose.mainClock.advanceTimeByFrame()
        val hidden = frame()
        compose.mainClock.advanceTimeBy(10_000)
        assertTrue("Hidden sky must stop", hidden.sameAs(frame()))
        compose.runOnUiThread { active = true; motion = false }
        compose.mainClock.advanceTimeByFrame()
        val reduced = frame()
        compose.mainClock.advanceTimeBy(10_000)
        assertTrue("Reduced motion sky must stay still", reduced.sameAs(frame()))
    }

    @Test fun televisionHomeIncludesWeatherSky() {
        compose.mainClock.autoAdvance = false
        compose.setContent { NativeHomeScreen(state.copy(weather = "Denver · 49° · Partly Cloudy", weatherPhase = "day"),
            television = true, onLaunch = {}, onSettings = {}) }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("tv-weather-sky").assertIsDisplayed()
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val output = java.io.File(context.getExternalFilesDir(null), "native-step3").apply { mkdirs() }
        java.io.File(output, "native-tv-sky.png").outputStream().use {
            assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val state = HomeState(loading = false, sections = listOf(HomeSection("apps", "Apps & Games", listOf(
        HomeTile("one", "First app", "example.first"), HomeTile("two", "Second app", "example.second"),
    ))))

    @Test fun nativeStartupCompletesAndKeepsTheBrandVisibleBeforeReveal() {
        compose.mainClock.autoAdvance = false
        var completed = false
        compose.setContent { NativeStartupAnimation { completed = true } }
        compose.mainClock.advanceTimeBy(2500)
        compose.onNodeWithContentDescription("Starting OpenPanel").assertIsDisplayed()
        compose.runOnIdle { assertFalse(completed) }
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val output = java.io.File(context.getExternalFilesDir(null), "homewire").apply { mkdirs() }
        java.io.File(output, "tablet-startup.png").outputStream().use {
            assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle { assertTrue(completed) }
    }

    @Test fun longPressPreviewsWithoutLaunching() {
        var launches = 0
        compose.setContent { NativeHomeScreen(state, television = false, onLaunch = { launches++ }, onSettings = {}) }
        compose.onNodeWithContentDescription("Open First app").assertIsDisplayed().performTouchInput { longClick() }
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.onNodeWithText("Second app").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, launches) }
    }

    @Test fun singleTapUsesNativeLaunchPath() {
        val pkg = compose.activity.packageName
        val screen = HomeState(loading = false, sections = listOf(HomeSection("apps", "Apps & Games", listOf(HomeTile(pkg, "OpenPanel", pkg)))))
        Intents.init()
        try {
            Intents.intending(hasComponent(MainActivity::class.java.name))
                .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
            compose.setContent { NativeHomeScreen(screen, television = false, onLaunch = { AppLauncher.launch(compose.activity, it.packageName!!) }, onSettings = {}) }
            compose.onNodeWithContentDescription("Open OpenPanel").performClick()
            Intents.intended(hasComponent(MainActivity::class.java.name))
            Intents.intended(hasFlag(Intent.FLAG_ACTIVITY_NEW_TASK))
        } finally {
            Intents.release()
        }
    }

    @Test fun dpadMovesFocusBetweenTilesAndCenterPreviewsThenLaunches() {
        var launched: String? = null
        compose.setContent { NativeHomeScreen(state, television = true, onLaunch = { launched = it.packageName }, onSettings = {}) }
        compose.onNode(hasText("First app") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(hasText("First app") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNode(hasText("Second app") and hasClickAction()).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.onNode(hasText("Second app") and hasClickAction()).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("example.second", launched) }
    }

    @Test fun previewSurvivesStateRestoration() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { NativeHomeScreen(state, television = false, onLaunch = {}, onSettings = {}) }
        compose.onNodeWithText("First app").performTouchInput { longClick() }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Close").assertIsDisplayed()
    }

    @Test fun televisionSettingsHeaderOpensWithRealDpadInput() {
        var opens = 0
        compose.setContent { NativeHomeScreen(state, television = true, onLaunch = {}, onSettings = { opens++ }) }
        compose.waitForIdle()
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
        device.pressDPadUp()
        device.waitForIdle()
        assertTrue(com.orgista.openpanel.e2e.E2eSupport.focusNativeControl("Settings"))
        device.pressDPadCenter()
        device.waitForIdle()
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun televisionFirstTileStartsFocusedAndRenders() {
        compose.setContent { NativeHomeScreen(state, television = true, onLaunch = {}, onSettings = {}) }
        compose.onNodeWithText("Open").assertIsDisplayed()
        compose.onNode(hasText("First app") and hasClickAction()).assertIsFocused()
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(androidx.test.uiautomator.UiDevice.getInstance(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
            .takeScreenshot(java.io.File(context.cacheDir, "native-tv.png")))
    }

    @Test fun televisionDpadTraversesShelvesAndKeepsWeatherAndHeroVisible() {
        val catalog = HomeState(loading = false, weather = "Denver · 49° · Partly Cloudy · H:55° L:38°",
            sections = listOf(
                HomeSection("apps", "Apps & Games", (1..12).map { HomeTile("app$it", "App $it", "example.app$it") }),
                HomeSection("books", "Books", listOf(HomeTile("book", "A book", kind = "library"))),
            ))
        compose.setContent { NativeHomeScreen(catalog, television = true, onLaunch = {}, onSettings = {}) }
        compose.onNode(hasText("App 1") and hasClickAction()).assertIsFocused()
        var previous = "App 1"
        (2..12).forEach { index ->
            compose.onNode(hasText(previous) and hasClickAction()).performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNode(hasText("App $index") and hasClickAction()).assertIsFocused().assertIsDisplayed()
            previous = "App $index"
        }
        compose.onNodeWithTag("tv-hero-title").assertTextEquals("App 12").assertIsDisplayed()
        compose.onNodeWithText("49°").assertIsDisplayed()
        compose.onNode(hasText("App 12") and hasClickAction()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(hasText("A book") and hasClickAction()).assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("tv-hero-title").assertTextEquals("A book").assertIsDisplayed()
        compose.onNodeWithText("49°").assertIsDisplayed()
        compose.onNode(hasText("A book") and hasClickAction()).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasText("A book") and hasClickAction()).assertIsFocused().assertIsDisplayed()
    }

    @Test fun televisionRestoresFocusedTileWhenHomeReappears() {
        var active by androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { NativeHomeScreen(state, television = true, active = active, onLaunch = {}, onSettings = {}) }
        compose.onNode(hasText("First app") and hasClickAction()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNode(hasText("Second app") and hasClickAction()).assertIsFocused()
        compose.runOnIdle { active = false }
        compose.runOnIdle { active = true }
        compose.onNode(hasText("Second app") and hasClickAction()).assertIsFocused()
    }

    @Test fun loadingAndEmptyStatesAreDistinct() {
        var screen by androidx.compose.runtime.mutableStateOf(HomeState())
        compose.setContent { NativeHomeScreen(screen, television = false, onLaunch = {}, onSettings = {}) }
        compose.onNodeWithText("Loading apps").assertIsDisplayed()
        compose.runOnIdle { screen = HomeState(loading = false, standalone = true) }
        compose.onNodeWithText("No apps assigned to this device yet").assertIsDisplayed()
    }
}
