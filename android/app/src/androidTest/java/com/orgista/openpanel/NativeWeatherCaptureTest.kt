package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Renders Home with a forecast in each look and saves screenshots to files/weather-lane for side-by-side review with docs/reference/webview-ui. */
class NativeWeatherCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val output: File get() = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "weather-lane").apply { mkdirs() }

    private fun forecastState(condition: WeatherCondition, phase: SkyPhase, code: Int = 61): HomeState {
        val config = WeatherConfig(WeatherFixture2.place, WeatherUnit.Fahrenheit)
        val night = phase == SkyPhase.Night
        val body = WeatherFixture2.body(code, night)
        val now = WeatherFixture2.now(phase)
        val view = WeatherHome.view(config, WeatherCache(config.key, now, Weather.parseForecast(body)!!), true, now, java.util.Locale.US)
        assertEquals(phase.wire, view.phase)
        assertEquals(condition, view.detail?.condition)
        return HomeState(loading = false, sections = listOf(HomeSection("apps", "Apps & Games", (1..8).map { HomeTile("app$it", "App $it", "example.app$it") })),
            tabletName = "Sample Tablet", weather = view.summary, weatherHours = view.hours, weatherHourSymbols = view.symbols, weatherPhase = view.phase, weatherDetail = view.detail)
    }

    private fun shoot(name: String) {
        compose.mainClock.advanceTimeBy(3_000)
        Thread.sleep(600)
        assertTrue(device.takeScreenshot(File(output, "$name.png")))
    }

    private fun scenario(name: String, condition: WeatherCondition, phase: SkyPhase, code: Int, television: Boolean?) {
        compose.mainClock.autoAdvance = false
        compose.setContent { NativeHomeScreen(forecastState(condition, phase, code), television, onLaunch = {}, onSettings = {}) }
        compose.mainClock.advanceTimeBy(600)
        shoot("$name-home")
        compose.mainClock.advanceTimeBy(10_000)
        shoot("$name-home-motion")
        if (television == true) compose.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription("Weather", substring = true)), useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        else compose.onNodeWithContentDescription("Weather", substring = true).performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("weather-sheet").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(600)
        shoot("$name-sheet")
    }

    @Test fun clearNight() = scenario("clear-night-${tag()}", WeatherCondition.Clear, SkyPhase.Night, 0, tv())
    @Test fun clearDay() = scenario("clear-day-${tag()}", WeatherCondition.Clear, SkyPhase.Day, 0, tv())
    @Test fun rainDay() = scenario("rain-day-${tag()}", WeatherCondition.Rain, SkyPhase.Day, 61, tv())
    @Test fun heavyDusk() = scenario("heavy-dusk-${tag()}", WeatherCondition.Heavy, SkyPhase.Dusk, 65, tv())
    @Test fun snowDay() = scenario("snow-day-${tag()}", WeatherCondition.Snow, SkyPhase.Day, 73, tv())
    @Test fun thunderNight() = scenario("thunder-night-${tag()}", WeatherCondition.Thunder, SkyPhase.Night, 95, tv())
    @Test fun fogDawn() = scenario("fog-dawn-${tag()}", WeatherCondition.Fog, SkyPhase.Dawn, 45, tv())
    @Test fun cloudyDay() = scenario("cloudy-day-${tag()}", WeatherCondition.Cloudy, SkyPhase.Day, 3, tv())
    @Test fun partlyDay() = scenario("partly-day-${tag()}", WeatherCondition.Partly, SkyPhase.Day, 2, tv())
    @Test fun partlyNight() = scenario("partly-night-${tag()}", WeatherCondition.Partly, SkyPhase.Night, 2, tv())
    @Test fun rainNight() = scenario("rain-night-${tag()}", WeatherCondition.Rain, SkyPhase.Night, 61, tv())
    @Test fun snowNight() = scenario("snow-night-${tag()}", WeatherCondition.Snow, SkyPhase.Night, 73, tv())
    @Test fun cloudyNight() = scenario("cloudy-night-${tag()}", WeatherCondition.Cloudy, SkyPhase.Night, 3, tv())

    @Test fun skyReferenceMatrix() {
        var sky by mutableStateOf(WeatherCondition.Clear to SkyPhase.Day)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(sky) {
                WeatherSkyCanvas(sky.first, sky.second, open = true, animate = true,
                    Modifier.size(1600.dp, 522.dp).background(Color(0xFF0B0D12)).testTag("sky-reference"))
            }
        }
        for (condition in listOf(WeatherCondition.Clear, WeatherCondition.Partly, WeatherCondition.Cloudy, WeatherCondition.Rain, WeatherCondition.Snow)) {
            for (phase in listOf(SkyPhase.Day, SkyPhase.Night)) {
                compose.runOnUiThread { sky = condition to phase }
                compose.mainClock.advanceTimeByFrame()
                compose.mainClock.advanceTimeByFrame()
                compose.mainClock.advanceTimeBy(3_600)
                fun save(suffix: String) {
                    val bitmap = compose.onNodeWithTag("sky-reference").captureToImage().asAndroidBitmap()
                    File(output, "sky-${condition.symbol}-${phase.wire}$suffix.png").outputStream().use {
                        assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                save("")
                compose.mainClock.advanceTimeBy(13_000)
                save("-motion")
            }
        }
    }

    private fun args() = InstrumentationRegistry.getArguments()
    private fun tag() = args().getString("layout", "tablet")
    private fun tv(): Boolean? = if (tag() == "tv") true else false
}

/** Fixture for the capture test: one forecast day shape with the clock set inside the wanted sky phase. */
object WeatherFixture2 {
    val place = WeatherPlace("Sample City", "", "", 39.7, -105.0)
    private fun hours() = (0 until 48).map { "2026-11-%02dT%02d:00".format(11 + it / 24, it % 24) }
    fun body(code: Int, night: Boolean): org.json.JSONObject {
        val h = hours()
        fun arr(values: List<Any>) = org.json.JSONArray().also { a -> values.forEach { a.put(it) } }
        return org.json.JSONObject().put("utc_offset_seconds", 0)
            .put("current", org.json.JSONObject().put("temperature_2m", 68.0).put("weather_code", code).put("is_day", if (night) 0 else 1))
            .put("hourly", org.json.JSONObject().put("time", arr(h)).put("temperature_2m", arr(h.indices.map { 60 + it % 12 })).put("weather_code", arr(h.indices.map { code }))
                .put("is_day", arr(h.indices.map { if (it % 24 in 7 until 17) 1 else 0 })))
            .put("daily", org.json.JSONObject().put("time", arr((11..17).map { "2026-11-$it" })).put("weather_code", arr(listOf(code, 0, 61, 0, 3, 71, 0)))
                .put("temperature_2m_max", arr((72..78).toList())).put("temperature_2m_min", arr((54..60).toList()))
                .put("sunrise", arr((11..17).map { "2026-11-${it}T06:45" })).put("sunset", arr((11..17).map { "2026-11-${it}T16:40" }))
                .put("precipitation_probability_max", arr(listOf(10, 5, 60, 0, 25, 80, 0))))
    }
    /** A moment on 2026-11-11 (UTC offset 0) inside the requested phase. */
    fun now(phase: SkyPhase): Long = java.time.LocalDateTime.of(2026, 11, 11, when (phase) {
        SkyPhase.Day -> 12; SkyPhase.Night -> 22; SkyPhase.Dawn -> 6; SkyPhase.Dusk -> 16 }, if (phase == SkyPhase.Dusk) 30 else 50).toEpochSecond(java.time.ZoneOffset.UTC) * 1000
}
