package com.orgista.openpanel

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject

/** Same fixture as src/app/native/weather.fixture.ts: 48 hourly slots from 2026-11-11, two days, UTC-5, Fahrenheit. */
object WeatherFixture {
    private fun array(values: List<Any?>) = JSONArray().also { a -> values.forEach { a.put(it ?: JSONObject.NULL) } }
    val afternoon: Long = LocalDateTime.of(2026, 11, 11, 19, 0).toEpochSecond(ZoneOffset.UTC) * 1000

    fun body(hourCodes: (Int) -> Int = { 61 }): JSONObject {
        val hours = (0 until 48).map { "2026-11-%02dT%02d:00".format(11 + it / 24, it % 24) }
        return JSONObject().put("utc_offset_seconds", -18000)
            .put("current", JSONObject().put("time", "2026-11-11T14:00").put("temperature_2m", 54.4).put("apparent_temperature", 50)
                .put("weather_code", 3).put("is_day", 1).put("wind_speed_10m", 4))
            .put("hourly", JSONObject().put("time", array(hours)).put("temperature_2m", array(hours.indices.map { 40 + it % 24 }))
                .put("weather_code", array(hours.indices.map(hourCodes)))
                .put("is_day", array(hours.indices.map { if (it % 24 in 7 until 17) 1 else 0 }))
                .put("precipitation_probability", array(hours.map { null })))
            .put("daily", JSONObject().put("time", array(listOf("2026-11-11", "2026-11-12"))).put("weather_code", array(listOf(3, 71)))
                .put("temperature_2m_max", array(listOf(61, 45))).put("temperature_2m_min", array(listOf(48, 30)))
                .put("sunrise", array(listOf("2026-11-11T06:45", "2026-11-12T06:46"))).put("sunset", array(listOf("2026-11-11T16:40", "2026-11-12T16:39")))
                .put("precipitation_probability_max", array(listOf(10, 60))))
    }

    fun parsed(hourCodes: (Int) -> Int = { 61 }) = Weather.parseForecast(body(hourCodes))!!
    fun cache(forecast: Forecast = parsed(), fetchedAt: Long = afternoon) = WeatherCache("k", fetchedAt, forecast)
    val denver = WeatherPlace("Denver", "Colorado", "United States", 39.7392, -104.9903)
}
