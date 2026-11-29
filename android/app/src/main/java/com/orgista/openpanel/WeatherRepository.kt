package com.orgista.openpanel

import android.util.Log
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native owner of the forecast (port of useWeather.ts): fetches Open-Meteo, keeps the cache in PanelStore under
 * `openpanel.weather.v1` (same wire format the WebView wrote) and answers what Home should show.
 * Home calls [refresh] from its minute tick and on every state change; the 30 minute and 1 minute rules live here.
 */
class WeatherRepository(
    private val store: PanelStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fetch: (WeatherPlace, WeatherUnit) -> String = ::fetchBody,
    private val managed: () -> JSONObject = { NativeManagedPreferences.tablet(ManagedSettingsFile.acceptedSettings()) },
) {
    private val mutex = Mutex()
    @Volatile private var settledKey: String? = null
    private var lastFailure: Long? = null
    private var sequence = 0

    fun config(panel: PanelState): WeatherConfig? =
        WeatherConfig.resolve(runCatching { JSONObject(panel.values[ADMIN_SETTINGS] ?: "{}") }.getOrDefault(JSONObject()), managed())

    fun view(panel: PanelState, locale: Locale = Locale.getDefault()): WeatherHomeView {
        val config = config(panel)
        return WeatherHome.view(config, Weather.loadCache(panel.values[Weather.CACHE_KEY]), config != null && settledKey == config.key, clock(), locale)
    }

    /** Fetches when the stored forecast is missing, for another place/unit, or older than 30 minutes. Never throws. */
    suspend fun refresh(panel: PanelState) {
        val config = config(panel) ?: return
        val key = config.key
        if (!mutex.tryLock()) return
        try {
            val now = clock()
            val stored = Weather.loadCache(panel.values[Weather.CACHE_KEY])
            if (stored?.key == key && Math.abs(now - stored.fetchedAt) < Weather.REFRESH_MS) { settledKey = key; return }
            if (lastFailure?.let { now - it < Weather.RETRY_MS } == true) return
            try {
                val body = JSONObject(fetch(config.place, config.unit))
                if (Weather.parseForecast(body) == null) throw IllegalStateException("Unreadable forecast")
                store.updateState(mapOf(Weather.CACHE_KEY to Weather.serializeCache(key, clock(), body))) { }
                lastFailure = null
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                lastFailure = now
                runCatching { Log.w("OpenPanel", "Weather update failed", error) }
                diagnostic(panel, error.message ?: error.toString())
            } finally { settledKey = key }
        } finally { mutex.unlock() }
    }

    private suspend fun diagnostic(panel: PanelState, message: String) {
        try {
            val ring = runCatching { JSONArray(panel.values[DIAGNOSTICS] ?: "[]") }.getOrDefault(JSONArray())
            val entry = JSONObject().put("id", "weather-${clock()}-${sequence++}").put("timestamp", clock()).put("level", "warning")
                .put("message", "Weather update failed").put("details", JSONObject().put("message", message).toString().take(1_200))
            val next = JSONArray((0 until ring.length()).map { ring.get(it) }.plus(entry).takeLast(200))
            store.updateState(mapOf(DIAGNOSTICS to next.toString())) { }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { /* the log line above remains */ }
    }

    private companion object {
        const val ADMIN_SETTINGS = "openpanel.adminSettings.v1"
        const val DIAGNOSTICS = "openpanel.diagnostics.v1"
    }
}

/** Blocking Open-Meteo request; callers run it on an IO dispatcher. */
fun fetchBody(place: WeatherPlace, unit: WeatherUnit): String {
    val connection = URI(Weather.forecastUrl(place, unit)).toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8_000; connection.readTimeout = 8_000
        if (connection.responseCode != 200) throw IllegalStateException("Forecast unavailable")
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally { connection.disconnect() }
}
