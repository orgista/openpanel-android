package com.orgista.openpanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeAdminAppPolicyTest {
    @Test fun nativeCatalogMatchesSharedWebFixtures() {
        val fixtures = JSONObject(requireNotNull(javaClass.getResourceAsStream("/native-admin-apps.json")).bufferedReader().use { it.readText() })
        val cases = fixtures.getJSONArray("cases")
        for (index in 0 until cases.length()) {
            val fixture = cases.getJSONObject(index)
            fun strings(key: String): Set<String> = fixture.optJSONArray(key)?.let { values ->
                (0 until values.length()).map { values.getString(it) }.toSet()
            } ?: emptySet()
            val inputs = fixtures.getJSONArray("installed")
            val installed = (0 until inputs.length()).map { i -> inputs.getJSONObject(i).let {
                HomeApp(it.getString("packageName"), it.getString("label"), it.getBoolean("system"), it.getBoolean("permitted") && !fixture.getBoolean("emptyLockTaskPolicy"))
            } }
            val rows = NativeAdminAppPolicy.rows(installed, fixture.getString("mode") == "standalone",
                fixture.getBoolean("arborManaged"), fixture.getBoolean("debug"), strings("hidden"),
                if (fixture.isNull("managedAllowed")) null else strings("managedAllowed"), strings("managedHidden"))
            assertEquals(fixture.getString("name"), strings("shown"), rows.filter { it.allowed }.map { it.app.packageName }.toSet())
            assertEquals(fixture.getString("name"), strings("available"), rows.filter { !it.allowed }.map { it.app.packageName }.toSet())
            rows.forEach { row ->
                assertEquals(fixture.getString("name"), !fixture.isNull("managedAllowed") || row.app.packageName in strings("managedHidden"), row.managed)
            }
        }
    }
}
