package com.orgista.openpanel

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WeatherRepositoryTest {
    private val adminSettings = "openpanel.adminSettings.v1"
    private fun settings(enabled: Boolean = true, unit: String = "fahrenheit") = JSONObject().put("weatherEnabled", enabled)
        .put("weatherPlace", WeatherFixture.denver.toJson()).put("weatherUnit", unit).toString()

    private class Rig(val store: PanelStore, val scope: CoroutineScope, val directory: File) {
        var now = WeatherFixture.afternoon
        var managed = JSONObject()
        var calls = 0
        var response: () -> String = { WeatherFixture.body().toString() }
        val repository = WeatherRepository(store, { now }, { _, _ -> calls++; response() }, { managed })
    }

    private fun rig(block: suspend Rig.() -> Unit) = runBlocking {
        val directory = File("build/weather-tests/${UUID.randomUUID()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PanelStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(directory, "state.preferences_pb") }), scope,
                MutableStateFlow(NativePanelState("companion", false, null, false, false)))
            store.importWebState(mapOf(adminSettings to settings()))
            Rig(store, scope, directory).block()
        } finally { scope.coroutineContext[Job]?.cancelAndJoin(); directory.deleteRecursively() }
    }

    @Test fun fetchesOnceStoresTheWebCompatibleCacheAndSkipsWithinThirtyMinutes() = rig {
        assertTrue(repository.view(store.snapshot()).pending)
        repository.refresh(store.snapshot())
        assertEquals(1, calls)
        val panel = store.snapshot()
        val stored = Weather.loadCache(panel.values[Weather.CACHE_KEY])!!
        assertEquals("39.739,-104.990,fahrenheit", stored.key); assertEquals(now, stored.fetchedAt)
        assertEquals(48, JSONObject(panel.values[Weather.CACHE_KEY]!!).getJSONObject("body").getJSONObject("hourly").getJSONArray("time").length())
        repository.view(panel, java.util.Locale.US).let { assertEquals("Denver · 54° · Cloudy · H:61° L:48°", it.summary); assertFalse(it.pending) }
        now += 29 * 60_000
        repository.refresh(store.snapshot())
        assertEquals(1, calls)
        now += 2 * 60_000
        repository.refresh(store.snapshot())
        assertEquals(2, calls)
    }

    @Test fun anAlreadyStoredFreshForecastIsUsedWithoutFetching() = rig {
        store.updateState(mapOf(Weather.CACHE_KEY to Weather.serializeCache("39.739,-104.990,fahrenheit", now - 10 * 60_000, WeatherFixture.body()))) { }
        repository.refresh(store.snapshot())
        assertEquals(0, calls)
        assertFalse(repository.view(store.snapshot()).pending)
        assertTrue(repository.view(store.snapshot()).summary.isNotEmpty())
    }

    @Test fun changingUnitOrPlaceFetchesAgainAndHidesTheOldForecast() = rig {
        repository.refresh(store.snapshot())
        store.updateState(mapOf(adminSettings to settings(unit = "celsius"))) { }
        val panel = store.snapshot()
        assertEquals("", repository.view(panel).summary)
        assertTrue(repository.view(panel).pending)
        repository.refresh(panel)
        assertEquals(2, calls)
        assertEquals("39.739,-104.990,celsius", Weather.loadCache(store.snapshot().values[Weather.CACHE_KEY])!!.key)
    }

    @Test fun disabledOrPlacelessWeatherNeverFetchesOrShows() = rig {
        store.updateState(mapOf(adminSettings to settings(enabled = false))) { }
        repository.refresh(store.snapshot())
        assertEquals(0, calls)
        assertEquals(WeatherHomeView(), repository.view(store.snapshot()))
        store.updateState(mapOf(adminSettings to "{}")) { }
        repository.refresh(store.snapshot())
        assertEquals(0, calls)
    }

    @Test fun managedWeatherOverridesTheStoredChoice() = rig {
        managed = JSONObject().put("weatherUnit", "celsius")
        repository.refresh(store.snapshot())
        assertEquals("39.739,-104.990,celsius", Weather.loadCache(store.snapshot().values[Weather.CACHE_KEY])!!.key)
        managed = JSONObject().put("weatherEnabled", false)
        assertEquals(WeatherHomeView(), repository.view(store.snapshot()))
    }

    @Test fun aFailedFetchSettlesPendingLogsADiagnosticAndRetriesAfterOneMinute() = rig {
        response = { throw IOException("offline") }
        repository.refresh(store.snapshot())
        assertEquals(1, calls)
        assertFalse("pending ends after the first attempt", repository.view(store.snapshot()).pending)
        assertEquals("", repository.view(store.snapshot()).summary)
        val ring = JSONArray(store.snapshot().values["openpanel.diagnostics.v1"]!!)
        assertEquals(1, ring.length())
        assertEquals("Weather update failed", ring.getJSONObject(0).getString("message"))
        assertEquals("warning", ring.getJSONObject(0).getString("level"))
        assertTrue(ring.getJSONObject(0).getString("details").contains("offline"))
        now += 59_000
        repository.refresh(store.snapshot())
        assertEquals(1, calls)
        now += 2_000
        response = { WeatherFixture.body().toString() }
        repository.refresh(store.snapshot())
        assertEquals(2, calls)
        assertTrue(repository.view(store.snapshot()).summary.isNotEmpty())
    }

    @Test fun anUnreadableBodyIsAFailureAndNeverCached() = rig {
        response = { """{"current":{}}""" }
        repository.refresh(store.snapshot())
        assertNull(store.snapshot().values[Weather.CACHE_KEY])
        assertTrue(store.snapshot().values["openpanel.diagnostics.v1"]!!.contains("Unreadable forecast"))
        response = { "not json" }
        now += 61_000
        repository.refresh(store.snapshot())
        assertNull(store.snapshot().values[Weather.CACHE_KEY])
        assertEquals(2, JSONArray(store.snapshot().values["openpanel.diagnostics.v1"]!!).length())
    }

    @Test fun staleForecastStaysVisibleUntilSixHoursWhileARefreshIsTried() = rig {
        repository.refresh(store.snapshot())
        now += 2 * 3_600_000
        response = { throw IOException("offline") }
        repository.refresh(store.snapshot())
        assertTrue(repository.view(store.snapshot()).summary.isNotEmpty())
        now += 4 * 3_600_000 + 1
        assertEquals("", repository.view(store.snapshot()).summary)
    }
}
