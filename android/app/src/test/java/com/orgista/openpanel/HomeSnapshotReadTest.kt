package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test

class HomeSnapshotReadTest {
    private val ready = PanelState(imported = true, loaded = true, values = mapOf(
        "openpanel.appMode.v1" to "companion", "openpanel.admin.v1" to "{}"))

    @Test fun nativeEligibilityRequiresLoadedConfiguredHomeAndNoCover() {
        assertTrue(HomeSnapshot.native(ready, SessionSurface.Home, false, false).getBoolean("home"))
        for (gate in SessionSurface.entries.filter { it != SessionSurface.Home })
            assertFalse(HomeSnapshot.native(ready, gate, false, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(ready.copy(imported = false), SessionSurface.Home, false, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(ready.copy(loaded = false), SessionSurface.Home, false, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(ready.copy(values = emptyMap()), SessionSurface.Home, false, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(ready, SessionSurface.Home, true, false).getBoolean("home"))
        assertFalse(HomeSnapshot.native(ready, SessionSurface.Home, false, true).getBoolean("home"))
    }

    @Test fun modeAndManagedStartupMustBeConfiguredBeforeHome() {
        fun allowed(values: Map<String, String>, managed: Boolean = true) = HomeSnapshot.native(
            ready.copy(values = values), SessionSurface.Home, false, false, managed).getBoolean("home")
        assertFalse(allowed(ready.values, false))
        assertFalse(allowed(ready.values + ("openpanel.appMode.v1" to "unknown")))
        assertFalse(allowed(ready.values + ("openpanel.admin.v1" to "")))
        val standalone = ready.values + ("openpanel.appMode.v1" to "standalone")
        assertFalse(allowed(standalone))
        assertFalse(allowed(standalone + ("openpanel.standalone.onboarded.v1" to "0")))
        assertTrue(allowed(standalone + ("openpanel.standalone.onboarded.v1" to "1")))
        assertThrows(org.json.JSONException::class.java) {
            HomeSnapshot.native(ready.copy(values = ready.values + ("openpanel.adminSettings.v1" to "{")), SessionSurface.Home, false, false)
        }
    }

    @Test fun allParentStateComesFromTheStoreAndOptionalObjectsDefaultEmpty() {
        val input = ready.values + mapOf("openpanel.time-limits.v1" to """{"weekdayMinutes":60}""",
            "openpanel.time-usage.v1" to """{"usedMs":1}""", "openpanel.earned-time.v1" to """{"minutes":5}""",
            "openpanel.kid-pin.v1" to "fixture")
        val snapshot = HomeSnapshot.native(ready.copy(values = input), SessionSurface.Home, false, false)
        assertEquals(60, snapshot.getJSONObject("limits").getInt("weekdayMinutes"))
        assertEquals(1, snapshot.getJSONObject("usage").getInt("usedMs"))
        assertEquals(5, snapshot.getJSONObject("earned").getInt("minutes"))
        assertEquals("companion", snapshot.getString("appMode"))
        assertTrue(snapshot.getBoolean("configured"))
        assertTrue(snapshot.getBoolean("childPinConfigured"))
        val defaults = HomeSnapshot.native(ready, SessionSurface.Home, false, false)
        for (key in listOf("settings", "limits", "usage", "earned")) assertEquals(0, defaults.getJSONObject(key).length())
        assertFalse(defaults.getBoolean("childPinConfigured"))
    }

    @Test fun nativeSnapshotUsesStoreWithoutAnyJavascriptCallback() {
        val state = ready.copy(values = ready.values + ("openpanel.adminSettings.v1" to """{"wallpaperId":"dawn"}"""))
        val snapshot = HomeSnapshot.native(state, SessionSurface.Home, false, false)
        assertEquals("dawn", snapshot.getJSONObject("settings").getString("wallpaperId"))
        assertFalse(snapshot.has("shelves"))
        assertFalse(snapshot.has("artworkUrl"))
    }
}
