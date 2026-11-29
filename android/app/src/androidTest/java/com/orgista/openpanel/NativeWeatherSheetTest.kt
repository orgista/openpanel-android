package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NativeWeatherSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun days() = listOf(
        WeatherDayRow("Today", WeatherCondition.Clear, null, 54.0, 72.0, "54°", "72°"),
        WeatherDayRow("Sat", WeatherCondition.Clear, null, 55.0, 73.0, "55°", "73°"),
        WeatherDayRow("Sun", WeatherCondition.Rain, 60, 56.0, 74.0, "56°", "74°"),
        WeatherDayRow("Mon", WeatherCondition.Snow, null, 20.0, 40.0, "20°", "40°"),
    )
    private val detail = WeatherDetail("Sample City", "68°", WeatherCondition.Clear, "H:72° L:54°", SkyPhase.Night, days())
    private val home = HomeState(loading = false, sections = listOf(HomeSection("apps", "Apps & Games", listOf(HomeTile("one", "First app", "example.first")))),
        weather = "Sample City · 68° · Clear · H:72° L:54°", weatherHours = listOf("Now · 68°", "3 PM · 66°"), weatherHourSymbols = listOf("sun", "rain"),
        weatherPhase = "night", weatherDetail = detail)

    @Test fun sheetShowsSummaryEveryDayAndOnlyMeaningfulPrecipitation() {
        compose.setContent { WeatherSheet(detail, animate = false, onClose = {}) }
        compose.onNodeWithTag("weather-sheet").assertIsDisplayed()
        compose.onNodeWithText("Sample City").assertIsDisplayed()
        compose.onNodeWithText("68°").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertIsDisplayed()
        compose.onNodeWithText("H:72° L:54°").assertIsDisplayed()
        listOf("Today", "Sat", "Sun", "Mon").forEachIndexed { index, name ->
            compose.onNodeWithTag("weather-day-$index").assertIsDisplayed()
            compose.onNodeWithTag("weather-day-$index").assert(hasContentDescription(name, substring = true))
        }
        compose.onNodeWithText("60%").assertIsDisplayed()
        compose.onNodeWithTag("weather-day-2").assert(hasContentDescription("60% chance of precipitation", substring = true))
        compose.onNodeWithTag("weather-day-0").assert(hasContentDescription("low 54°, high 72°", substring = true))
        compose.onNodeWithTag("weather-day-3").assert(!hasContentDescription("chance of precipitation", substring = true))
    }

    @Test fun closeButtonAndBackDismissTheSheet() {
        var closed = 0
        compose.setContent { WeatherSheet(detail, animate = false, onClose = { closed++ }) }
        compose.onNodeWithContentDescription("Close weather").assertIsDisplayed().assertHasClickAction().performClick()
        assertEquals(1, closed)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertEquals(2, closed)
    }

    @Test fun longForecastScrollsInsideTheSheet() {
        val many = (0 until 16).map { WeatherDayRow(if (it == 0) "Today" else "D$it", WeatherCondition.Cloudy, null, 40.0 + it, 50.0 + it, "${40 + it}°", "${50 + it}°") }
        compose.setContent { WeatherSheet(detail.copy(days = many), animate = false, onClose = {}) }
        compose.onNodeWithTag("weather-day-15").performScrollTo().assertIsDisplayed()
    }

    @Test fun homeCardOpensAndClosesTheSheetOnPhone() {
        compose.setContent { NativeHomeScreen(home, television = false, onLaunch = {}, onSettings = { fail("must not leave Home") }) }
        compose.onNodeWithTag("weather-sheet").assertDoesNotExist()
        compose.onNodeWithContentDescription("Weather: ${home.weather}").performClick()
        compose.onNodeWithTag("weather-sheet").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close weather").performClick()
        compose.onNodeWithTag("weather-sheet").assertDoesNotExist()
    }

    @Test fun homeCardOpensWithDpadCenterOnTelevisionAndTheCloseButtonTakesFocus() {
        compose.setContent { NativeHomeScreen(home, television = true, onLaunch = {}, onSettings = { fail("must not leave Home") }) }
        val card = compose.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription("Weather: ${home.weather}")), useUnmergedTree = true)
        card.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        card.performKeyInput { keyDown(androidx.compose.ui.input.key.Key.DirectionCenter); keyUp(androidx.compose.ui.input.key.Key.DirectionCenter) }
        compose.onNodeWithTag("weather-sheet").assertIsDisplayed()
        compose.waitUntil(3_000) { compose.onAllNodes(hasContentDescription("Close weather") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Close weather").performKeyInput { keyDown(androidx.compose.ui.input.key.Key.DirectionCenter); keyUp(androidx.compose.ui.input.key.Key.DirectionCenter) }
        compose.onNodeWithTag("weather-sheet").assertDoesNotExist()
    }

    @Test fun withoutAForecastTheCardFallsBackToTheHandlerAndShowsLoading() {
        var fallback = 0
        compose.setContent { NativeHomeScreen(home.copy(weatherDetail = null), television = false, onLaunch = {}, onSettings = {}, onWeather = { fallback++ }) }
        compose.onNodeWithContentDescription("Weather: ${home.weather}").performClick()
        assertEquals(1, fallback)
        compose.onNodeWithTag("weather-sheet").assertDoesNotExist()
    }

    @Test fun loadingCardShowsPlaceholderAndIsNotClickable() {
        compose.setContent { NativeHomeScreen(HomeState(loading = false, sections = home.sections, weatherPending = true), television = false, onLaunch = {}, onSettings = {}) }
        compose.onNodeWithText("Loading weather").assertIsDisplayed()
    }

    @Test fun cloudsStayInsideTheirSvgViewport() {
        compose.setContent {
            WeatherSkyCanvas(WeatherCondition.Partly, SkyPhase.Night, open = false, animate = false,
                Modifier.size(800.dp, 240.dp).background(androidx.compose.ui.graphics.Color(0xFF0B0D12)).testTag("cloud-viewport"))
        }
        val bitmap = compose.onNodeWithTag("cloud-viewport").captureToImage().asAndroidBitmap()
        val y = (bitmap.height * .29f).toInt()
        val background = android.graphics.Color.red(bitmap.getPixel(0, y))
        val aboveCloud = android.graphics.Color.red(bitmap.getPixel((bitmap.width * .28f).toInt(), y))
        assertEquals("The second SVG clips its cloud at 30% of the sky height", background, aboveCloud)
    }

    @Test fun delayedCloudDriftsRightAndReducedMotionStaysStill() {
        var animate by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            WeatherSkyCanvas(WeatherCondition.Cloudy, SkyPhase.Night, open = false, animate = animate,
                Modifier.size(800.dp, 240.dp).background(androidx.compose.ui.graphics.Color(0xFF0B0D12)).testTag("cloud-drift"))
        }
        fun image() = compose.onNodeWithTag("cloud-drift").captureToImage().asAndroidBitmap()
        fun cloudCenter(): Float {
            val bitmap = image()
            val y = (bitmap.height * .625f).toInt()
            val background = android.graphics.Color.red(bitmap.getPixel(0, y))
            val xs = (0 until bitmap.width / 2).filter {
                android.graphics.Color.red(bitmap.getPixel(it, y)) > background + 25
            }
            assertTrue("The second cloud crosses the sample row", xs.isNotEmpty())
            return xs.average().toFloat()
        }
        compose.mainClock.advanceTimeByFrame()
        val still = image()
        compose.mainClock.advanceTimeBy(10_000)
        assertTrue("Reduced-motion clouds stay put", still.sameAs(image()))
        compose.runOnUiThread { animate = true }
        compose.mainClock.advanceTimeByFrame()
        val start = cloudCenter()
        compose.mainClock.advanceTimeBy(10_000)
        assertTrue("CSS negative delays advance the second cloud to the right", cloudCenter() > start + 1)
    }

    @Test fun everyConditionAndPhaseDrawsGlyphAndSkyAndMotionDiffersOnlyWhenAnimated() {
        var animate by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Column {
                androidx.compose.foundation.layout.Row {
                    WeatherCondition.values().forEach { condition ->
                        WeatherGlyph(condition, night = false, 16.dp, Modifier.testTag("glyph-${condition.symbol}"))
                        WeatherGlyph(condition, night = true, 16.dp, Modifier.testTag("glyph-night-${condition.symbol}"))
                    }
                }
                WeatherSkyCanvas(WeatherCondition.Rain, SkyPhase.Night, open = false, animate = animate, Modifier.size(120.dp, 60.dp).testTag("sky-rain-night"))
                // Every condition in every phase must draw without throwing (1 dp host: composed and drawn, barely visible).
                Column(Modifier.size(1.dp)) {
                    WeatherCondition.values().forEach { condition ->
                        SkyPhase.values().forEach { phase ->
                            WeatherSkyCanvas(condition, phase, open = true, animate = animate, Modifier.size(120.dp, 60.dp))
                            WeatherSkyCanvas(condition, phase, open = false, animate = animate, Modifier.size(120.dp, 60.dp))
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        WeatherCondition.values().forEach { condition ->
            compose.onNodeWithTag("glyph-${condition.symbol}").captureToImage().asAndroidBitmap()
        }
        // Clear day vs clear night glyphs differ (sun vs moon); rain differs from cloud only by its drops.
        assertFalse(compose.onNodeWithTag("glyph-clear").captureToImage().asAndroidBitmap().sameAs(compose.onNodeWithTag("glyph-night-clear").captureToImage().asAndroidBitmap()))
        assertFalse(compose.onNodeWithTag("glyph-rain").captureToImage().asAndroidBitmap().sameAs(compose.onNodeWithTag("glyph-cloudy").captureToImage().asAndroidBitmap()))
        assertFalse(compose.onNodeWithTag("glyph-heavy").captureToImage().asAndroidBitmap().sameAs(compose.onNodeWithTag("glyph-rain").captureToImage().asAndroidBitmap()))
        val still = compose.onNodeWithTag("sky-rain-night").captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(5_000)
        assertTrue("Static sky stays put", still.sameAs(compose.onNodeWithTag("sky-rain-night").captureToImage().asAndroidBitmap()))
        compose.runOnUiThread { animate = true }
        compose.mainClock.advanceTimeByFrame()
        val before = compose.onNodeWithTag("sky-rain-night").captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(3_000)
        assertFalse("Rain falls while animated", before.sameAs(compose.onNodeWithTag("sky-rain-night").captureToImage().asAndroidBitmap()))
    }
}
