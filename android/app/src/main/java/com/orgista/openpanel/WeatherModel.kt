package com.orgista.openpanel

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject

/** Port of src/app/native/weather.ts: Open-Meteo forecast parsing, cache rules and the derived values Home shows. */
enum class WeatherCondition(val label: String) {
    Clear("Clear"), Partly("Partly Cloudy"), Cloudy("Cloudy"), Fog("Fog"), Drizzle("Drizzle"),
    Rain("Rain"), Heavy("Heavy Rain"), Snow("Snow"), Thunder("Thunderstorm");
    /** Name used in HomeState symbols and glyph lookup. */
    val symbol get() = name.lowercase()
}
enum class SkyPhase(val wire: String) { Day("day"), Night("night"), Dawn("dawn"), Dusk("dusk") }
enum class WeatherUnit(val wire: String) {
    Fahrenheit("fahrenheit"), Celsius("celsius");
    companion object { fun from(value: String?) = values().firstOrNull { it.wire == value } }
}

data class WeatherPlace(val name: String, val region: String, val country: String, val latitude: Double, val longitude: Double) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("region", region).put("country", country)
        .put("latitude", latitude).put("longitude", longitude)
}
data class WeatherReading(val temp: Double, val code: Int, val isDay: Boolean)
data class WeatherHour(val time: Long, val temp: Double, val code: Int, val isDay: Boolean)
data class WeatherDay(val date: Long, val code: Int, val max: Double, val min: Double, val precip: Double, val sunrise: Long, val sunset: Long)
data class Forecast(val offset: Int, val current: WeatherReading, val hourly: List<WeatherHour>, val daily: List<WeatherDay>)
data class WeatherCache(val key: String, val fetchedAt: Long, val forecast: Forecast)

object Weather {
    const val CACHE_KEY = "openpanel.weather.v1"
    const val REFRESH_MS = 30 * 60_000L
    const val RETRY_MS = 60_000L
    const val MAX_AGE_MS = 6 * 3_600_000L
    private const val TWILIGHT_MS = 45 * 60_000L
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L

    fun condition(code: Int): WeatherCondition = when {
        code <= 1 -> WeatherCondition.Clear
        code == 2 -> WeatherCondition.Partly
        code == 45 || code == 48 -> WeatherCondition.Fog
        code in 51..57 -> WeatherCondition.Drizzle
        code == 65 || code == 67 || code == 82 -> WeatherCondition.Heavy
        code in 61..67 || code == 80 || code == 81 -> WeatherCondition.Rain
        code in 71..77 || code == 85 || code == 86 -> WeatherCondition.Snow
        code in 95..99 -> WeatherCondition.Thunder
        else -> WeatherCondition.Cloudy
    }

    fun skyPhase(days: List<WeatherDay>, now: Long): SkyPhase = when {
        days.any { Math.abs(now - it.sunrise) <= TWILIGHT_MS } -> SkyPhase.Dawn
        days.any { Math.abs(now - it.sunset) <= TWILIGHT_MS } -> SkyPhase.Dusk
        days.any { now > it.sunrise && now < it.sunset } -> SkyPhase.Day
        else -> SkyPhase.Night
    }

    fun defaultUnit(locale: String = Locale.getDefault().toLanguageTag()) =
        if (Regex("-US$", RegexOption.IGNORE_CASE).containsMatchIn(locale)) WeatherUnit.Fahrenheit else WeatherUnit.Celsius

    private fun finite(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun text(value: Any?) = (value as? String)?.trim()?.take(80).orEmpty()

    fun normalizePlace(value: JSONObject?): WeatherPlace? {
        value ?: return null
        val name = text(value.opt("name"))
        val lat = finite(value.opt("latitude")); val lon = finite(value.opt("longitude"))
        if (name.isEmpty() || lat == null || lon == null || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null
        return WeatherPlace(name, text(value.opt("region")), text(value.opt("country")), lat, lon)
    }

    fun key(place: WeatherPlace, unit: WeatherUnit) =
        String.format(Locale.ROOT, "%.3f,%.3f,%s", place.latitude, place.longitude, unit.wire)

    private val localTimePattern = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:T(\\d{2}):(\\d{2}))?$")
    private fun localTime(value: Any?, offset: Int): Long? {
        val match = (value as? String)?.let { localTimePattern.find(it) } ?: return null
        val (y, m, d, h, min) = match.destructured
        return try {
            LocalDateTime.of(y.toInt(), m.toInt(), d.toInt(), h.ifEmpty { "0" }.toInt(), min.ifEmpty { "0" }.toInt())
                .toEpochSecond(ZoneOffset.UTC) * 1000 - offset * 1000L
        } catch (_: java.time.DateTimeException) { null }
    }

    private fun columns(source: Any?, keys: List<String>): List<JSONArray>? {
        val record = source as? JSONObject ?: return null
        val values = keys.map { record.opt(it) as? JSONArray ?: return null }
        val length = values[0].length()
        return if (length > 0 && values.all { it.length() == length }) values else null
    }

    fun parseForecast(value: Any?): Forecast? {
        val body = value as? JSONObject ?: return null
        val offset = finite(body.opt("utc_offset_seconds"))?.toInt() ?: return null
        val current = body.opt("current") as? JSONObject ?: return null
        val hourly = columns(body.opt("hourly"), listOf("time", "temperature_2m", "weather_code", "is_day")) ?: return null
        val daily = columns(body.opt("daily"), listOf("time", "weather_code", "temperature_2m_max", "temperature_2m_min", "sunrise", "sunset", "precipitation_probability_max")) ?: return null
        val temp = finite(current.opt("temperature_2m")) ?: return null
        val code = finite(current.opt("weather_code")) ?: return null
        val hours = (0 until hourly[0].length()).map { i ->
            WeatherHour(localTime(hourly[0].opt(i), offset) ?: return null, finite(hourly[1].opt(i)) ?: return null,
                (finite(hourly[2].opt(i)) ?: return null).toInt(), finite(hourly[3].opt(i)) == 1.0)
        }
        val days = (0 until daily[0].length()).map { i ->
            WeatherDay(localTime(daily[0].opt(i), 0) ?: return null, (finite(daily[1].opt(i)) ?: return null).toInt(),
                finite(daily[2].opt(i)) ?: return null, finite(daily[3].opt(i)) ?: return null, finite(daily[6].opt(i)) ?: 0.0,
                localTime(daily[4].opt(i), offset) ?: return null, localTime(daily[5].opt(i), offset) ?: return null)
        }
        return Forecast(offset, WeatherReading(temp, code.toInt(), finite(current.opt("is_day")) == 1.0), hours, days)
    }

    fun loadCache(raw: String?): WeatherCache? = try {
        val value = JSONObject(raw ?: "null")
        val forecast = parseForecast(value.opt("body"))
        val key = value.opt("key") as? String
        val fetchedAt = finite(value.opt("fetchedAt"))
        if (forecast != null && key != null && fetchedAt != null) WeatherCache(key, fetchedAt.toLong(), forecast) else null
    } catch (_: Exception) { null }

    /** Same wire format as the WebView wrote, so an upgrade keeps the stored forecast. */
    fun serializeCache(key: String, fetchedAt: Long, body: JSONObject): String =
        JSONObject().put("key", key).put("fetchedAt", fetchedAt).put("body", body).toString()

    fun fresh(cache: WeatherCache?, key: String, now: Long): WeatherCache? =
        cache?.takeIf { it.key == key && now - it.fetchedAt >= -60_000 && now - it.fetchedAt <= MAX_AGE_MS }

    fun current(cache: WeatherCache, now: Long): WeatherReading {
        val slot = cache.forecast.hourly.firstOrNull { now >= it.time && now < it.time + HOUR_MS }
        return if (now - cache.fetchedAt < HOUR_MS || slot == null) cache.forecast.current else WeatherReading(slot.temp, slot.code, slot.isDay)
    }

    private fun localDay(forecast: Forecast, now: Long): Long {
        val local = now + forecast.offset * 1000L
        return Math.floorDiv(local, DAY_MS) * DAY_MS
    }

    fun upcomingDays(forecast: Forecast, now: Long): List<WeatherDay> {
        val today = localDay(forecast, now)
        return forecast.daily.filter { it.date >= today }
    }

    fun upcomingHours(cache: WeatherCache, now: Long, count: Int = 6): List<WeatherHour> {
        val hourly = cache.forecast.hourly
        val start = hourly.indexOfFirst { it.time + HOUR_MS > now }
        if (start < 0) return emptyList()
        val latest = current(cache, now)
        return listOf(hourly[start].copy(temp = latest.temp, code = latest.code, isDay = latest.isDay)) + hourly.drop(start + 1).take(count - 1)
    }

    /** Worst weather code from now to local midnight; the daily code also covers hours already past. */
    fun restOfDayCode(cache: WeatherCache, now: Long): Int {
        val latest = current(cache, now)
        val today = upcomingDays(cache.forecast, now).firstOrNull() ?: return latest.code
        val end = today.date + DAY_MS - cache.forecast.offset * 1000L
        return cache.forecast.hourly.filter { it.time > now && it.time < end }.fold(latest.code) { worst, hour -> maxOf(worst, hour.code) }
    }

    fun degrees(value: Double) = "${Math.floor(value + 0.5).toLong()}°"

    fun hourLabel(time: Long, offset: Int, locale: Locale = Locale.getDefault()): String {
        val pattern = (DateFormat.getTimeInstance(DateFormat.SHORT, locale) as? SimpleDateFormat)?.toPattern().orEmpty()
        val format = SimpleDateFormat(if (pattern.contains('a')) "h a" else "HH", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return format.format(java.util.Date(time + offset * 1000L))
    }

    fun dayLabel(date: Long, locale: Locale = Locale.getDefault()): String =
        SimpleDateFormat("EEE", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(java.util.Date(date))

    fun greeting(hour: Int) = when (hour) { in 5..11 -> "Good Morning"; in 12..16 -> "Good Afternoon"; in 17..20 -> "Good Evening"; else -> "Good Night" }

    /** The one sentence under the lock-screen greeting (LockGreeting in Weather.tsx). Empty without a forecast. */
    fun lockSentence(cache: WeatherCache, now: Long, hour: Int): String {
        val latest = current(cache, now)
        val days = upcomingDays(cache.forecast, now)
        if (days.isEmpty()) return ""
        val tonightLow = if (hour >= 17) days.getOrNull(1) else if (hour < 5) days[0] else null
        return if (tonightLow != null) "${condition(latest.code).label} tonight. The low will be ${degrees(tonightLow.min)}."
            else "${condition(restOfDayCode(cache, now)).label} today. The high will be ${degrees(days[0].max)}."
    }

    fun forecastUrl(place: WeatherPlace, unit: WeatherUnit): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${place.latitude}&longitude=${place.longitude}" +
        "&current=temperature_2m,apparent_temperature,weather_code,is_day,wind_speed_10m&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max&forecast_days=7&timezone=auto" +
        "&temperature_unit=${unit.wire}&wind_speed_unit=${if (unit == WeatherUnit.Fahrenheit) "mph" else "kmh"}"
}

/** One row of the forecast sheet. */
data class WeatherDayRow(val name: String, val condition: WeatherCondition, val precip: Int?, val min: Double, val max: Double, val low: String, val high: String)
/** Everything the forecast sheet draws, resolved once so the composable stays free of time and locale. */
data class WeatherDetail(val place: String, val temp: String, val condition: WeatherCondition, val range: String, val phase: SkyPhase, val days: List<WeatherDayRow>) {
    val spanLow get() = days.minOfOrNull { it.min } ?: 0.0
    val spanHigh get() = days.maxOfOrNull { it.max } ?: 0.0
}

/** Home weather as the pure result of settings + cache + clock (Weather summary, hour strip, sky, pending). */
data class WeatherHomeView(
    val summary: String = "", val hours: List<String> = emptyList(), val symbols: List<String> = emptyList(),
    val phase: String = "day", val pending: Boolean = false, val detail: WeatherDetail? = null,
)

/** Effective weather preferences: stored Admin settings with accepted managed values on top (managed wins). */
data class WeatherConfig(val place: WeatherPlace, val unit: WeatherUnit) {
    val key get() = Weather.key(place, unit)
    companion object {
        fun resolve(stored: JSONObject, managed: JSONObject): WeatherConfig? {
            fun pref(name: String): Any? = if (managed.has(name)) managed.opt(name) else if (stored.has(name)) stored.opt(name) else null
            val place = Weather.normalizePlace(pref("weatherPlace") as? JSONObject)
            if (place == null || pref("weatherEnabled") != true) return null
            return WeatherConfig(place, WeatherUnit.from(pref("weatherUnit") as? String) ?: Weather.defaultUnit())
        }
    }
}

object WeatherHome {
    private fun symbol(code: Int, night: Boolean): String = when (val c = Weather.condition(code)) {
        WeatherCondition.Clear -> if (night) "moon" else "sun"
        WeatherCondition.Partly -> if (night) "partly-moon" else "partly-sun"
        WeatherCondition.Cloudy -> "cloud"
        else -> c.symbol
    }

    fun view(config: WeatherConfig?, cache: WeatherCache?, settled: Boolean, now: Long, locale: Locale = Locale.getDefault()): WeatherHomeView {
        config ?: return WeatherHomeView()
        val weather = Weather.fresh(cache, config.key, now) ?: return WeatherHomeView(pending = !settled)
        val latest = Weather.current(weather, now)
        val condition = Weather.condition(latest.code)
        val days = Weather.upcomingDays(weather.forecast, now)
        val range = days.firstOrNull()?.let { "H:${Weather.degrees(it.max)} L:${Weather.degrees(it.min)}" }
        val summary = listOfNotNull(config.place.name, Weather.degrees(latest.temp), condition.label, range).joinToString(" · ")
        val hours = Weather.upcomingHours(weather, now)
        val phase = Weather.skyPhase(weather.forecast.daily, now)
        return WeatherHomeView(summary,
            hours.mapIndexed { i, h -> listOf(if (i == 0) "Now" else Weather.hourLabel(h.time, weather.forecast.offset, locale), Weather.degrees(h.temp)).joinToString(" · ") },
            hours.map { symbol(it.code, !it.isDay) }, phase.wire, false,
            WeatherDetail(config.place.name, Weather.degrees(latest.temp), condition, range.orEmpty(), phase,
                days.mapIndexed { i, d -> WeatherDayRow(if (i == 0) "Today" else Weather.dayLabel(d.date, locale), Weather.condition(d.code),
                    d.precip.takeIf { it >= 20 }?.let { Math.floor(it + 0.5).toInt() }, d.min, d.max, Weather.degrees(d.min), Weather.degrees(d.max)) }))
    }
}
