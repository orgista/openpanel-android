package com.orgista.openpanel

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Home card sky: the condition comes from the third part of the summary line, the phase from [HomeState.weatherPhase]. */
@Composable
fun HomeWeatherSky(state: HomeState, modifier: Modifier) {
    val label = state.weather.split(" · ").getOrNull(2).orEmpty()
    val condition = WeatherCondition.values().firstOrNull { it.label == label } ?: WeatherCondition.Cloudy
    val phase = SkyPhase.values().firstOrNull { it.wire == state.weatherPhase } ?: SkyPhase.Day
    WeatherSkyCanvas(condition, phase, open = true, animate = LocalHomeMotion.current && LocalHomeVisible.current, modifier)
}

/** Hour-strip glyph for a snapshot symbol: sun, moon, partly-sun, partly-moon, cloud, or a condition name. */
@Composable
fun HomeWeatherGlyph(symbol: String, modifier: Modifier) {
    val night = symbol.endsWith("moon")
    val condition = when (symbol) {
        "sun", "moon" -> WeatherCondition.Clear
        "partly-sun", "partly-moon" -> WeatherCondition.Partly
        "cloud" -> WeatherCondition.Cloudy
        else -> WeatherCondition.values().firstOrNull { it.symbol == symbol } ?: WeatherCondition.Cloudy
    }
    WeatherGlyph(condition, night, 24.dp, modifier)
}
