package com.orgista.openpanel

import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WeatherModelTest {
    private val afternoon = WeatherFixture.afternoon

    @Test fun mapsWmoCodesToTheSmallConditionSet() {
        val expected = mapOf(
            WeatherCondition.Clear to listOf(0, 1), WeatherCondition.Partly to listOf(2), WeatherCondition.Cloudy to listOf(3, 10),
            WeatherCondition.Fog to listOf(45, 48), WeatherCondition.Drizzle to listOf(51, 53, 55, 56, 57),
            WeatherCondition.Rain to listOf(61, 63, 66, 80, 81), WeatherCondition.Heavy to listOf(65, 67, 82),
            WeatherCondition.Snow to listOf(71, 73, 75, 77, 85, 86), WeatherCondition.Thunder to listOf(95, 96, 99))
        expected.forEach { (condition, codes) -> codes.forEach { assertEquals("code $it", condition, Weather.condition(it)) } }
        assertEquals(setOf("Clear", "Partly Cloudy", "Cloudy", "Fog", "Drizzle", "Rain", "Heavy Rain", "Snow", "Thunderstorm"), WeatherCondition.values().map { it.label }.toSet())
    }

    @Test fun skyUsesDayNightAndFortyFiveMinuteTwilightAroundLocalSunriseAndSunset() {
        val days = WeatherFixture.parsed().daily
        val sunrise = java.time.LocalDateTime.of(2026, 11, 11, 11, 45).toEpochSecond(java.time.ZoneOffset.UTC) * 1000
        val sunset = java.time.LocalDateTime.of(2026, 11, 11, 21, 40).toEpochSecond(java.time.ZoneOffset.UTC) * 1000
        val minute = 60_000L
        assertEquals(SkyPhase.Dawn, Weather.skyPhase(days, sunrise - 44 * minute))
        assertEquals(SkyPhase.Dawn, Weather.skyPhase(days, sunrise + 45 * minute))
        assertEquals(SkyPhase.Night, Weather.skyPhase(days, sunrise - 46 * minute))
        assertEquals(SkyPhase.Day, Weather.skyPhase(days, sunrise + 46 * minute))
        assertEquals(SkyPhase.Dusk, Weather.skyPhase(days, sunset - 30 * minute))
        assertEquals(SkyPhase.Night, Weather.skyPhase(days, sunset + 46 * minute))
    }

    @Test fun defaultsToFahrenheitOnlyForEnUs() {
        assertEquals(WeatherUnit.Fahrenheit, Weather.defaultUnit("en-US"))
        assertEquals(WeatherUnit.Celsius, Weather.defaultUnit("en-GB"))
        assertEquals(WeatherUnit.Celsius, Weather.defaultUnit(""))
    }

    @Test fun acceptsAValidResponseAndReadsLocalTimesWithThePlacesOffset() {
        val forecast = WeatherFixture.parsed()
        assertEquals(WeatherReading(54.4, 3, true), forecast.current)
        assertEquals(48, forecast.hourly.size)
        assertEquals(afternoon, forecast.hourly[14].time)
        assertEquals(-18000, forecast.offset)
        forecast.daily[1].let { assertEquals(71, it.code); assertEquals(45.0, it.max, 0.0); assertEquals(30.0, it.min, 0.0); assertEquals(60.0, it.precip, 0.0) }
        assertEquals(10.0, forecast.daily[0].precip, 0.0)
        assertEquals(afternoon - (7 * 60 + 15) * 60_000L, forecast.daily[0].sunrise)
        assertFalse(forecast.hourly[0].isDay)
        assertTrue(forecast.hourly[8].isDay)
    }

    @Test fun rejectsMissingMismatchedOrNonNumericData() {
        fun edit(change: (JSONObject) -> Unit) = WeatherFixture.body().also(change)
        val bad = listOf<Any?>(null, "x", JSONObject(), edit { it.remove("current") }, edit { it.put("utc_offset_seconds", "0") },
            edit { it.getJSONObject("hourly").put("temperature_2m", org.json.JSONArray(listOf(1))) },
            edit { it.getJSONObject("daily").put("sunrise", org.json.JSONArray(listOf("soon", "later"))) },
            edit { it.getJSONObject("daily").put("temperature_2m_max", org.json.JSONArray().put(JSONObject.NULL).put(45)) },
            edit { it.getJSONObject("hourly").put("time", org.json.JSONArray()) },
            edit { it.getJSONObject("current").put("temperature_2m", "hot") },
            edit { it.getJSONObject("hourly").getJSONArray("time").put(3, "2026-13-45T99:00") },
            edit { it.getJSONObject("daily").remove("precipitation_probability_max") })
        bad.forEachIndexed { index, value -> assertNull("case $index", Weather.parseForecast(value)) }
    }

    @Test fun missingPrecipitationCountsAsZero() {
        val body = WeatherFixture.body().also { it.getJSONObject("daily").getJSONArray("precipitation_probability_max").put(0, JSONObject.NULL) }
        assertEquals(0.0, Weather.parseForecast(body)!!.daily[0].precip, 0.0)
    }

    @Test fun keepsTheCacheOnlyForTheSamePlaceAndUnitAndHidesItAfterSixHours() {
        val key = Weather.key(WeatherPlace("A", "", "", 40.1234, -74.5), WeatherUnit.Fahrenheit)
        assertEquals("40.123,-74.500,fahrenheit", key)
        val cache = Weather.loadCache(Weather.serializeCache(key, afternoon, WeatherFixture.body()))!!
        assertEquals(2, cache.forecast.daily.size)
        assertSame(cache, Weather.fresh(cache, key, afternoon + Weather.MAX_AGE_MS))
        assertNull(Weather.fresh(cache, key, afternoon + Weather.MAX_AGE_MS + 1))
        assertNull(Weather.fresh(cache, key.replace("fahrenheit", "celsius"), afternoon))
        assertNull(Weather.fresh(cache, key, afternoon - 61_000))
        assertNotNull(Weather.fresh(cache, key, afternoon - 60_000))
        assertNull(Weather.loadCache(JSONObject().put("key", key).put("fetchedAt", afternoon).put("body", JSONObject().put("current", JSONObject())).toString()))
        assertNull(Weather.loadCache("{"))
        assertNull(Weather.loadCache(null))
    }

    @Test fun readsACacheTheWebViewWrote() {
        val webWritten = """{"key":"39.739,-104.990,fahrenheit","fetchedAt":${afternoon},"body":${WeatherFixture.body()}}"""
        assertEquals(48, Weather.loadCache(webWritten)!!.forecast.hourly.size)
    }

    @Test fun listsTheNextHoursAndMovesToTheHourlyForecastOnceTheCurrentReadingIsOld() {
        val cache = WeatherFixture.cache()
        val hours = Weather.upcomingHours(cache, afternoon + 20 * 60_000)
        assertEquals(6, hours.size)
        assertEquals(afternoon, hours[0].time); assertEquals(54.4, hours[0].temp, 0.0); assertEquals(3, hours[0].code)
        assertEquals(55.0, hours[1].temp, 0.0); assertEquals(61, hours[1].code)
        Weather.current(cache, afternoon + 2 * 3_600_000).let { assertEquals(56.0, it.temp, 0.0); assertEquals(61, it.code) }
        assertEquals(1, Weather.upcomingDays(cache.forecast, afternoon + 24 * 3_600_000).size)
        assertEquals(2, Weather.upcomingDays(cache.forecast, afternoon).size)
        assertTrue(Weather.upcomingHours(cache, afternoon + 80 * 3_600_000).isEmpty())
    }

    @Test fun describesTheRestOfTodayNotHoursAlreadyPastOrTomorrow() {
        val codes = { index: Int -> if (index < 12) 45 else if (index < 24) 3 else 71 }
        val cache = WeatherFixture.cache(WeatherFixture.parsed(codes))
        assertEquals(3, Weather.restOfDayCode(cache, afternoon))
        val storm = WeatherFixture.cache(WeatherFixture.parsed { if (it == 20) 61 else codes(it) })
        assertEquals(61, Weather.restOfDayCode(storm, afternoon))
    }

    @Test fun labelsHoursAndDaysInUtcShiftedByTheOffsetAndRoundsHalfUp() {
        assertEquals("2 PM", Weather.hourLabel(afternoon, -18000, Locale.US).replace(' ', ' '))
        assertEquals("14", Weather.hourLabel(afternoon, -18000, Locale.GERMANY))
        assertEquals("Sat", Weather.dayLabel(java.time.LocalDate.of(2026, 11, 14).atStartOfDay().toEpochSecond(java.time.ZoneOffset.UTC) * 1000, Locale.US))
        assertEquals("54°", Weather.degrees(54.4)); assertEquals("55°", Weather.degrees(54.5)); assertEquals("0°", Weather.degrees(-0.4)); assertEquals("-1°", Weather.degrees(-0.6))
    }

    @Test fun normalizesPlacesLikeTheWeb() {
        val place = Weather.normalizePlace(JSONObject().put("name", "  Denver ").put("region", "Colorado").put("country", "US").put("latitude", 39.7).put("longitude", -105.0))
        assertEquals(WeatherPlace("Denver", "Colorado", "US", 39.7, -105.0), place)
        assertNull(Weather.normalizePlace(null))
        assertNull(Weather.normalizePlace(JSONObject().put("name", " ").put("latitude", 1).put("longitude", 1)))
        assertNull(Weather.normalizePlace(JSONObject().put("name", "X").put("latitude", 91).put("longitude", 1)))
        assertNull(Weather.normalizePlace(JSONObject().put("name", "X").put("latitude", 1).put("longitude", 181)))
        assertNull(Weather.normalizePlace(JSONObject().put("name", "X").put("latitude", "1").put("longitude", 1)))
        assertEquals(80, Weather.normalizePlace(JSONObject().put("name", "n".repeat(120)).put("latitude", 1).put("longitude", 1))!!.name.length)
    }

    @Test fun buildsTheOpenMeteoRequestForBothUnits() {
        val f = Weather.forecastUrl(WeatherFixture.denver, WeatherUnit.Fahrenheit)
        assertTrue(f.startsWith("https://api.open-meteo.com/v1/forecast?latitude=39.7392&longitude=-104.9903&current=temperature_2m,"))
        assertTrue(f.endsWith("&forecast_days=7&timezone=auto&temperature_unit=fahrenheit&wind_speed_unit=mph"))
        assertTrue(Weather.forecastUrl(WeatherFixture.denver, WeatherUnit.Celsius).endsWith("&temperature_unit=celsius&wind_speed_unit=kmh"))
    }

    @Test fun lockSentenceDescribesTodayByDayAndTonightFromEvening() {
        val cache = WeatherFixture.cache()
        assertEquals("Rain today. The high will be 61°.", Weather.lockSentence(cache, afternoon, 14))
        assertEquals("Cloudy tonight. The low will be 30°.", Weather.lockSentence(cache, afternoon, 18))
        assertEquals("Cloudy tonight. The low will be 48°.", Weather.lockSentence(cache, afternoon, 3))
        assertEquals("", Weather.lockSentence(cache, afternoon + 80 * 3_600_000, 14))
        assertEquals("Good Morning", Weather.greeting(5)); assertEquals("Good Afternoon", Weather.greeting(12))
        assertEquals("Good Evening", Weather.greeting(17)); assertEquals("Good Night", Weather.greeting(21)); assertEquals("Good Night", Weather.greeting(4))
    }

    // Preferences: stored Admin settings with managed values on top.
    private fun stored(vararg pairs: Pair<String, Any?>) = JSONObject().also { o -> pairs.forEach { o.put(it.first, it.second) } }
    private val denverJson = WeatherFixture.denver.toJson()

    @Test fun configNeedsEnabledAndAPlaceAndManagedValuesWin() {
        assertNull(WeatherConfig.resolve(JSONObject(), JSONObject()))
        assertNull(WeatherConfig.resolve(stored("weatherEnabled" to true), JSONObject()))
        assertNull(WeatherConfig.resolve(stored("weatherPlace" to denverJson), JSONObject()))
        assertNull(WeatherConfig.resolve(stored("weatherEnabled" to true, "weatherPlace" to JSONObject().put("name", "").put("latitude", 1).put("longitude", 1)), JSONObject()))
        val local = stored("weatherEnabled" to true, "weatherPlace" to denverJson, "weatherUnit" to "celsius")
        assertEquals(WeatherConfig(WeatherFixture.denver, WeatherUnit.Celsius), WeatherConfig.resolve(local, JSONObject()))
        assertEquals(WeatherUnit.Fahrenheit, WeatherConfig.resolve(local, stored("weatherUnit" to "fahrenheit"))!!.unit)
        assertNull(WeatherConfig.resolve(local, stored("weatherEnabled" to false)))
        val oslo = WeatherPlace("Oslo", "", "Norway", 59.9, 10.7)
        assertEquals(oslo, WeatherConfig.resolve(local, stored("weatherPlace" to oslo.toJson()))!!.place)
        assertEquals(Weather.defaultUnit(), WeatherConfig.resolve(stored("weatherEnabled" to true, "weatherPlace" to denverJson, "weatherUnit" to "kelvin"), JSONObject())!!.unit)
    }

    private val config = WeatherConfig(WeatherFixture.denver, WeatherUnit.Fahrenheit)

    @Test fun homeViewIsEmptyWhenOffPendingWhileLoadingAndFullOnceFetched() {
        assertEquals(WeatherHomeView(), WeatherHome.view(null, null, false, afternoon))
        assertEquals(WeatherHomeView(pending = true), WeatherHome.view(config, null, false, afternoon))
        assertEquals(WeatherHomeView(), WeatherHome.view(config, null, true, afternoon))
        val stale = WeatherCache(config.key, afternoon, WeatherFixture.parsed())
        assertEquals(WeatherHomeView(), WeatherHome.view(config, stale, true, afternoon + Weather.MAX_AGE_MS + 1))
        assertEquals(WeatherHomeView(), WeatherHome.view(config, stale.copy(key = "other"), true, afternoon))
    }

    @Test fun homeViewMatchesTheSnapshotTheWebViewProduced() {
        val cache = WeatherCache(config.key, afternoon, WeatherFixture.parsed())
        val view = WeatherHome.view(config, cache, true, afternoon + 20 * 60_000, Locale.US)
        assertEquals("Denver · 54° · Cloudy · H:61° L:48°", view.summary)
        assertEquals(listOf("Now · 54°", "3 PM · 55°", "4 PM · 56°", "5 PM · 57°", "6 PM · 58°", "7 PM · 59°"), view.hours.map { it.replace(' ', ' ') })
        assertEquals(listOf("cloud", "rain", "rain", "rain", "rain", "rain"), view.symbols)
        assertEquals("day", view.phase)
        assertFalse(view.pending)
    }

    @Test fun nightHoursUseMoonSymbolsAndSkyPhaseFollowsTheClock() {
        val clear = WeatherFixture.parsed { 0 }.let { it.copy(current = it.current.copy(code = 0, isDay = false)) }
        val view = WeatherHome.view(config, WeatherFixture.cache(clear).copy(key = config.key), true, afternoon, Locale.US)
        assertEquals(listOf("moon", "sun", "sun", "moon", "moon", "moon"), view.symbols)
        val partly = WeatherFixture.parsed { 2 }
        val later = afternoon + 12 * 3_600_000
        val symbols = WeatherHome.view(config, WeatherFixture.cache(partly, later).copy(key = config.key), true, later, Locale.US).symbols
        assertEquals("cloud", symbols.first())
        assertTrue(symbols.drop(1).all { it == "partly-moon" || it == "partly-sun" })
        assertTrue(symbols.drop(1).any { it == "partly-moon" } && symbols.size == 6)
        assertEquals("night", WeatherHome.view(config, WeatherFixture.cache().copy(key = config.key, fetchedAt = afternoon + 5 * 3_600_000), true, afternoon + 5 * 3_600_000, Locale.US).phase)
    }

    @Test fun detailListsTodayThenWeekdaysWithPrecipitationFromTwentyPercent() {
        val body = WeatherFixture.body()
        val cache = WeatherCache(config.key, afternoon, Weather.parseForecast(body)!!)
        val detail = WeatherHome.view(config, cache, true, afternoon, Locale.US).detail!!
        assertEquals("Denver", detail.place); assertEquals("54°", detail.temp); assertEquals(WeatherCondition.Cloudy, detail.condition)
        assertEquals("H:61° L:48°", detail.range)
        assertEquals(listOf("Today", "Thu"), detail.days.map { it.name })
        assertEquals(listOf(null, 60), detail.days.map { it.precip })
        assertEquals(listOf("48°", "30°"), detail.days.map { it.low }); assertEquals(listOf("61°", "45°"), detail.days.map { it.high })
        assertEquals(30.0, detail.spanLow, 0.0); assertEquals(61.0, detail.spanHigh, 0.0)
        assertEquals(WeatherCondition.Snow, detail.days[1].condition)
        val tomorrow = WeatherHome.view(config, cache.copy(fetchedAt = afternoon + 24 * 3_600_000), true, afternoon + 24 * 3_600_000, Locale.US).detail!!
        assertEquals(listOf("Today"), tomorrow.days.map { it.name })
    }
}
