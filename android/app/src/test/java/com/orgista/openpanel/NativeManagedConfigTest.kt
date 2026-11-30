package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test

class NativeManagedConfigTest {
    @Test fun agreesWithTheWebSchemaFixtures() {
        val input = requireNotNull(javaClass.getResourceAsStream("/native-managed-config.json")).bufferedReader().use { it.readText() }
        val cases = org.json.JSONArray(input)
        for (index in 0 until cases.length()) {
            val fixture = cases.getJSONObject(index)
            assertEquals(fixture.getString("name"), fixture.getBoolean("valid"), NativeManagedConfig.parse(fixture.getString("raw")) != null)
        }
    }

    @Test fun readsWireIdentitySeasonsAndUnknownFutureFields() {
        assertNotNull(NativeManagedConfig.parse("""{"version":2,"tablet":{"name":"Panel","icon":"rocket"},"seasons":[{"name":"Winter","from":"12-01","wallpapers":["file:snow.jpg"]}],"future":true}"""))
    }
    @Test fun rejectsMalformedAndWrongTypedPolicyFields() {
        for (raw in listOf("null", "[]", "{}", "{", """{"version":"2"}""")) assertNull(raw, NativeManagedConfig.parse(raw))
        for (field in listOf("tablet", "apps", "timeLimits", "weather", "lockScreen", "admin", "kiosk"))
            assertNull(field, NativeManagedConfig.parse("""{"version":2,"$field":null}"""))
        for (fields in listOf(""""apps":{"allowed":["invalid"]}""", """"tablet":{"name":1}""",
            """"timeLimits":{"weekdayMinutes":"60"}""", """"downtime":{"from":"20:99","until":"07:00"}""",
            """"weather":{"enabled":true}""", """"links":[{"title":"Bad","url":"http://example.org"}]""",
            """"seasons":[{"name":"Bad","from":"02-30","wallpapers":["mist"]}]"""))
            assertNull(fields, NativeManagedConfig.parse("""{"version":2,$fields}"""))
    }
}
