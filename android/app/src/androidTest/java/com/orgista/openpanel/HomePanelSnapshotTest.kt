package com.orgista.openpanel

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomePanelSnapshotTest {
    @Test fun malformedParentSettingsRejectTheProjection() {
        val panel = PanelState(imported = true, loaded = true,
            values = mapOf("openpanel.adminSettings.v1" to "{"))
        assertThrows(org.json.JSONException::class.java) {
            HomeSnapshot.withPanel(org.json.JSONObject().put("home", true), panel)
        }
    }

    @Test fun parentSettingsComeFromPanelStoreAndWaitForImport() {
        val web = org.json.JSONObject().put("home", true)
            .put("settings", org.json.JSONObject().put("tabletName", "Stale"))
        assertFalse(HomeSnapshot.withPanel(web, PanelState()).optBoolean("home"))
        val panel = PanelState(imported = true, loaded = true, values = mapOf(
            "openpanel.adminSettings.v1" to "{\"tabletName\":\"Current\",\"hiddenAppIds\":[\"game\"]}",
            "openpanel.time-limits.v1" to "{\"earnedCapMinutes\":30}",
            "openpanel.appMode.v1" to "standalone",
            "openpanel.standalone.onboarded.v1" to "1",
        ))
        val fresh = HomeSnapshot.withPanel(web, panel)
        assertTrue(fresh.optBoolean("home"))
        assertTrue(fresh.optBoolean("configured"))
        assertEquals("Current", fresh.getJSONObject("settings").getString("tabletName"))
        assertEquals("game", fresh.getJSONObject("settings").getJSONArray("hiddenAppIds").getString(0))
        assertEquals(30, fresh.getJSONObject("limits").getInt("earnedCapMinutes"))
        assertFalse(fresh.optBoolean("childPinConfigured"))
    }

}
