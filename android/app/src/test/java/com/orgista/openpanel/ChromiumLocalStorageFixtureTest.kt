package com.orgista.openpanel

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * Leveldb folders written by a real Android WebView (scripts/e2e-leveldb.sh: 1.1.115 seeded through its own code on
 * the Android 17 emulator, neutral values). `<fixture>.json` is what that page read back from localStorage right
 * before the folder was pulled.
 */
class ChromiumLocalStorageFixtureTest {
    private fun fixture(name: String) = File(javaClass.getResource("/leveldb/$name")!!.toURI())
    private fun expected(name: String): Map<String, String> = JSONObject(javaClass.getResource("/leveldb/$name.json")!!.readText()).let { json ->
        json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun assertPanelValues(name: String, items: Map<String, String>) {
        val expected = expected(name)
        assertTrue(expected.size >= 10)
        for ((key, value) in expected) assertEquals(key, value, items[key])
    }

    @Test fun logOnlyDatabaseFromARealWebView() {
        val result = ChromiumLevelDb(fixture("log-only")).read()
        assertEquals(0, result.damaged)
        assertTrue(result.files.any { it.endsWith(".log") })
        assertPanelValues("log-only", LegacyWebStorage.itemsOf(result.entries, LegacyWebStorage.ORIGIN))
    }

    @Test fun compactedDatabaseWithSnappyTablesAndDeletes() {
        val dir = fixture("with-tables")
        val result = ChromiumLevelDb(dir).read()
        assertEquals(0, result.damaged)
        val tables = result.files.filter { it.endsWith(".ldb") }
        assertTrue("real tables present: ${result.files}", tables.isNotEmpty())
        val items = LegacyWebStorage.itemsOf(result.entries, LegacyWebStorage.ORIGIN)
        assertPanelValues("with-tables", items)
        assertFalse("deleted key stays deleted", items.containsKey("fixture.filler"))
        assertEquals(2_500_000, items["fixture.filler2"]?.length)
        // 2.5 MB of text only fits in these files Snappy-compressed.
        assertTrue(tables.sumOf { File(dir, it).length() } + result.files.filter { it.endsWith(".log") }.sumOf { File(dir, it).length() } < 1_500_000)
    }

    @Test fun realFixtureImportsIntoPanelStore() = runBlocking {
        val root = File("build/leveldb-fixture-tests/${UUID.randomUUID()}")
        fixture("with-tables").copyRecursively(File(root, "app_webview/Default/Local Storage/leveldb"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PanelStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "state.preferences_pb") }),
                scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            LegacyWebStorage.importIfNeeded(store, root, "test")
            val state = store.snapshot()
            assertTrue(state.imported)
            val expected = expected("with-tables")
            assertEquals(expected, state.values.filterKeys { it in expected })
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }
}
