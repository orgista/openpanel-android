package com.orgista.openpanel

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeManagedPreferencesTest {
    @Test fun acceptedSettingsAreParsedOnlyWhenContentsChange() {
        val previous = ManagedSettingsFile.acceptedContents()
        try {
            val contents = """{"version":2,"tablet":{"name":"One"}}"""
            ManagedSettingsFile.accept(contents)
            val first = ManagedSettingsFile.acceptedSettings()
            ManagedSettingsFile.accept(contents)
            assertSame(first, ManagedSettingsFile.acceptedSettings())
            ManagedSettingsFile.accept("""{"version":2,"tablet":{"name":"Two"}}""")
            assertNotSame(first, ManagedSettingsFile.acceptedSettings())
            assertEquals("Two", ManagedSettingsFile.acceptedSettings()!!.getJSONObject("tablet").getString("name"))
        } finally { ManagedSettingsFile.accept(previous) }
    }

    @Test fun versionTwoMapsWireSectionsToPreferenceKeys() {
        val raw = JSONObject("""{"version":2,"tablet":{"name":"  Room One  ","icon":"rocket","color":"#597a96"},"lockScreen":{"enabled":false,"clockStyle":"analog","background":"black"},"weather":{"enabled":true,"unit":"celsius","place":{"name":"  Paris  ","region":" Île-de-France ","country":" France ","latitude":48.86,"longitude":2.35}}}""")
        val managed = NativeManagedPreferences.tablet(raw)
        assertEquals("Room One", managed.getString("tabletName"))
        assertEquals("rocket", managed.getString("tabletIcon"))
        assertEquals("#597a96", managed.getString("tabletColor"))
        assertFalse(managed.getBoolean("lockScreenEnabled"))
        assertEquals("analog", managed.getString("clockStyle"))
        assertEquals("black", managed.getString("lockBackground"))
        assertTrue(managed.getBoolean("weatherEnabled"))
        assertEquals("celsius", managed.getString("weatherUnit"))
        val place = managed.getJSONObject("weatherPlace")
        assertEquals("Paris", place.getString("name"))
        assertEquals("Île-de-France", place.getString("region"))
        assertEquals("France", place.getString("country"))
        assertEquals(48.86, place.getDouble("latitude"), 0.0)
        assertEquals(2.35, place.getDouble("longitude"), 0.0)
        assertEquals(9, managed.length())
    }

    @Test fun weatherPlaceDetailFollowsTheWebStringNormalization() {
        val managed = NativeManagedPreferences.tablet(JSONObject().put("version", 2).put("weather", JSONObject().put("place",
            JSONObject().put("name", " Town ").put("region", 42).put("country", "X".repeat(90)).put("latitude", 1.0).put("longitude", 2.0))))
        val place = managed.getJSONObject("weatherPlace")
        assertEquals("Town", place.getString("name"))
        assertEquals("", place.getString("region"))
        assertEquals("X".repeat(80), place.getString("country"))
    }

    @Test fun versionOneOnlyManagesItsLegacyTabletFields() {
        val managed = NativeManagedPreferences.tablet(JSONObject("""{"version":1,"tablet":{"name":" Legacy ","wallpaperId":"slate"},"lockScreen":{"enabled":false},"weather":{"unit":"fahrenheit"}}"""))
        assertEquals(1, managed.length())
        assertEquals("Legacy", managed.getString("tabletName"))
    }

    @Test fun missingValuesStayUnmanagedRatherThanTakingDefaults() {
        assertEquals(0, NativeManagedPreferences.tablet(null).length())
        assertEquals(0, NativeManagedPreferences.tablet(JSONObject("""{"version":2,"tablet":{},"lockScreen":{},"weather":{}}""")).length())
        val managed = NativeManagedPreferences.tablet(JSONObject("""{"version":2,"weather":{"enabled":false}}"""))
        assertEquals(1, managed.length())
        assertFalse(managed.getBoolean("weatherEnabled"))
        assertFalse(managed.has("weatherPlace"))
    }
}
