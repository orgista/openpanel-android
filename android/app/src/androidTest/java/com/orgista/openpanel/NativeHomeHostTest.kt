package com.orgista.openpanel

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeHomeHostTest {
    @Test fun nativeStatusAndWeatherComeFromNativeStateWithoutAnyDomProjection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val panel = PanelState(imported = true, loaded = true, values = mapOf(
            "openpanel.appMode.v1" to "companion", "openpanel.admin.v1" to "{}", "openpanel.adminSettings.v1" to """{"wallpaperId":"slate","weatherEnabled":false}"""))
        val status = NativeHomeStatus(context)
        val snapshot = status.apply(HomeSnapshot.native(panel, SessionSurface.Home, false, false))
        assertTrue(snapshot.getBoolean("home"))
        assertEquals("slate", snapshot.getJSONObject("settings").getString("wallpaperId"))
        assertFalse("Weather is read from the native repository, not the snapshot", snapshot.has("weather"))
        assertTrue(snapshot.getString("wifi").startsWith("Wi-Fi"))
        assertTrue(snapshot.getString("bluetooth").startsWith("Bluetooth"))
        val tv = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        assertEquals(!tv, snapshot.getBoolean("showTimeSummary"))
        assertTrue(snapshot.getString("battery").isEmpty() || !tv && snapshot.getString("battery").startsWith("Battery "))
        val state = HomeRepository(context).read(snapshot, panel)
        assertEquals("", state.weather)
        assertTrue(state.weatherHours.isEmpty())
        assertFalse(state.weatherPending)
        assertNull(state.weatherDetail)
        assertEquals(snapshot.getString("wifi"), state.wifi)
        assertEquals(snapshot.getString("bluetooth"), state.bluetooth)
        assertEquals(snapshot.getString("battery"), state.battery)
    }

    @Test fun unlimitedTimeDoesNotAddAHomeSummaryUnlessTimeWasEarnedToday() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = HomeRepository(context)
        val calendar = java.util.Calendar.getInstance()
        val day = "${calendar.get(java.util.Calendar.YEAR)}-${calendar.get(java.util.Calendar.MONTH)}-${calendar.get(java.util.Calendar.DAY_OF_MONTH)}"
        val values = mapOf("openpanel.time-limits.v1" to "{}", "openpanel.time-usage.v1" to """{"day":"$day","usedMs":60000}""",
            "openpanel.earned-time.v1" to """{"day":"$day","minutes":0}""")
        val panel = PanelState(imported = true, loaded = true, values = values)
        val snapshot = HomeSnapshot.withPanel(JSONObject().put("showTimeSummary", true), panel)
        assertEquals("", repository.read(snapshot, panel).timeSummary)
        snapshot.getJSONObject("earned").put("minutes", 5)
        assertEquals("Today 1 min · Earned today 5 min", repository.read(snapshot, panel).timeSummary)
    }

    @Test fun unchangedPackagesReuseIconsAfterCatalogInvalidation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = HomeRepository(instrumentation.targetContext)
        val snapshot = JSONObject().put("appMode", "standalone")
        val fixture = instrumentation.context.packageName
        val first = repository.read(snapshot).sections.flatMap { it.tiles }.first { it.packageName == fixture }.icon
        assertNotNull(first)
        repository.invalidateCatalog()
        val second = repository.read(snapshot).sections.flatMap { it.tiles }.first { it.packageName == fixture }.icon
        assertSame(first, second)
    }

    @Test fun nativeCoverAndPinHideHomeWithoutAnyWebSurfaceSignal() {
        val panel = PanelState(imported = true, loaded = true, values = mapOf(
            "openpanel.appMode.v1" to "companion", "openpanel.admin.v1" to "{}"))
        assertTrue(HomeSnapshot.native(panel, SessionSurface.Home, false, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(panel, SessionSurface.Home, false, true).getBoolean("home"))
        assertFalse(HomeSnapshot.native(panel, SessionSurface.Home, true, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(panel, SessionSurface.Onboarding, false, false).getBoolean("home"))
    }
}
