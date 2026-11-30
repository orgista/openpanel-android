package com.orgista.openpanel

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeAdminRepositoryTest {
    @Test fun everySurfaceIsNativeWithoutASwitch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = AdminMemoryDisk()
            val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            val surfaces = setOf("home", "pin", "timelock", "quiz", "settings", "admin", "onboarding", "youtube")
            assertEquals(surfaces, store.snapshot().nativeUi)
            assertEquals(surfaces, PanelStore(disk, scope, store.native).snapshot().nativeUi)
            assertFalse(NativeAdminRepository::class.java.methods.any { it.name.startsWith("setNativeScreens") })
        } finally { scope.cancel() }
    }

    @Test fun preferencesRejectWrongTypesAndOversizedValues() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(AdminMemoryDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(emptyMap())
            val repo = NativeAdminRepository(store, { true })
            for ((field, value) in listOf("tabletName" to 42, "tabletName" to "x".repeat(25),
                "hiddenAppIds" to "app", "hiddenAppIds" to org.json.JSONArray().put(12), "autoplayNext" to "true")) {
                try { repo.setPreference(field, value); fail("Accepted invalid $field") } catch (expected: IllegalArgumentException) { }
            }
            assertNull(store.snapshot().values["openpanel.adminSettings.v1"])
        } finally { scope.cancel() }
    }

    @Test fun managedChannelsStillAllowAddingVideos() = runBlocking {
        val previous = ManagedSettingsFile.acceptedContents()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            ManagedSettingsFile.accept("""{"version":2,"youtubeChannels":["@learning"]}""")
            val store = PanelStore(AdminMemoryDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(emptyMap())
            val repo = NativeAdminRepository(store, { true })
            repo.addYouTube("https://youtu.be/abcdefghijk", "Video")
            assertTrue(store.snapshot().values.getValue("openpanel.youtube.v2").contains("video:abcdefghijk"))
            try { repo.addYouTube("https://youtube.com/@local", "Channel"); fail("Managed channels") } catch (expected: IllegalArgumentException) { }
        } finally { ManagedSettingsFile.accept(previous); scope.cancel() }
    }

    @Test fun concurrentRepositoriesPreserveBothPreferenceEdits() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val disk = AdminMemoryDisk()
        try {
            val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(emptyMap())
            val first = NativeAdminRepository(store, { true })
            val second = NativeAdminRepository(store, { true })
            disk.started = CompletableDeferred()
            disk.release = CompletableDeferred()
            val one = launch { first.setPreference("tabletName", "Tablet") }
            disk.started!!.await()
            val two = launch(start = CoroutineStart.UNDISPATCHED) { second.setPreference("autoplayNext", true) }
            disk.release!!.complete(Unit)
            joinAll(one, two)
            val saved = JSONObject(store.snapshot().values.getValue("openpanel.adminSettings.v1"))
            assertEquals("Tablet", saved.getString("tabletName"))
            assertTrue(saved.getBoolean("autoplayNext"))
        } finally { scope.cancel() }
    }

    @Test fun writesRequireLiveNativeAdminSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = AdminMemoryDisk()
            val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            val salt = "000102030405060708090a0b0c0d0e0f"
            val verifier = NativePinCrypto.derive("9876", salt)
            store.importWebState(mapOf("openpanel.adminSettings.v1" to "{\"unknownFutureSetting\":42}",
                "openpanel.admin.v1" to JSONObject().put("salt", salt).put("pinHash", verifier).put("question", "Fixture").put("answerHash", verifier).toString()))
            var elapsed = 0L
            val pin = NativePinRepository(store, { verifier }, { true }, elapsed = { elapsed }, now = { 0L }, timeoutMs = { 1_000L })
            val repo = NativeAdminRepository(store, pin)
            try { repo.setPreference("autoplayNext", true); fail("No native session") } catch (expected: SecurityException) { }
            assertFalse(JSONObject(store.snapshot().values.getValue("openpanel.adminSettings.v1")).has("autoplayNext"))
            assertTrue(pin.verifyAdmin("9876"))
            repo.setPreference("autoplayNext", true)
            val saved = JSONObject(store.snapshot().values.getValue("openpanel.adminSettings.v1"))
            assertTrue(saved.getBoolean("autoplayNext"))
            assertEquals(42, saved.getInt("unknownFutureSetting"))
            elapsed = 1_001L
            try { repo.setLimit("weekdayMinutes", 30); fail("Expired native session") } catch (expected: SecurityException) { }
            assertNull(store.snapshot().values["openpanel.time-limits.v1"])
        } finally { scope.cancel() }
    }

    @Test fun youtubeSourcesUseWebSerializationAndRequireSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(AdminMemoryDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(emptyMap())
            var active = true
            val repo = NativeAdminRepository(store, { active })
            repo.addYouTube("https://youtu.be/abcdefghijk", "Numbers")
            val saved = org.json.JSONArray(store.snapshot().values.getValue("openpanel.youtube.v2")).getJSONObject(0)
            assertEquals("video:abcdefghijk", saved.getString("id"))
            assertEquals("abcdefghijk", saved.getString("sourceId"))
            repo.setVideoReward(saved.getString("id"), 15)
            assertEquals(15, JSONObject(store.snapshot().values.getValue("openpanel.video-rewards.v1")).getInt("video:abcdefghijk"))
            active = false
            try { repo.removeYouTube(saved.getString("id")); fail("Expired native session") } catch (expected: SecurityException) { }
            assertEquals(1, org.json.JSONArray(store.snapshot().values.getValue("openpanel.youtube.v2")).length())
        } finally { scope.cancel() }
    }

    @Test fun managedChannelsReplaceLocalChannelsAndKeepVideos() {
        val video = requireNotNull(NativeAdminContentPolicy.youtube("https://youtu.be/abcdefghijk", "Video"))
        val localChannel = requireNotNull(NativeAdminContentPolicy.youtube("https://youtube.com/@learning", "Local channel"))
        val local = org.json.JSONArray().put(video).put(localChannel)
        val managedChannel = JSONObject(localChannel.toString()).put("id", "managed:channel").put("title", "Managed channel")
        val managed = NativeAdminContentPolicy.sources(local, listOf(managedChannel))
        assertEquals(2, managed.length())
        assertEquals(video.getString("id"), managed.getJSONObject(0).getString("id"))
        assertEquals("managed:channel", managed.getJSONObject(1).getString("id"))
        assertEquals(1, NativeAdminContentPolicy.sources(local, emptyList()).length())
        assertEquals(local.toString(), NativeAdminContentPolicy.sources(local, null).toString())
    }

    @Test fun sourceParserRejectsOtherHostsAndSupportsChannelsPlaylists() {
        assertNull(NativeAdminContentPolicy.youtube("https://example.com/watch?v=abcdefghijk", "Wrong"))
        assertNull(NativeAdminContentPolicy.youtube("https://youtube.com/watch?v=short", "Wrong"))
        assertEquals("playlist", NativeAdminContentPolicy.youtube("https://youtube.com/playlist?list=PLabcdefghijk", "List")?.getString("kind"))
        assertEquals("user_uploads", NativeAdminContentPolicy.youtube("https://youtube.com/@learning", "Learning")?.getString("listType"))
    }

    @Test fun managedWireAliasesRejectLocalAdminWrites() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val previous = ManagedSettingsFile.acceptedContents()
        try {
            ManagedSettingsFile.accept("""{"version":2,"tablet":{"name":"Managed"},"kiosk":{"youtubeAutoplay":true},"downtime":{"from":"20:00","until":"07:00"},"volumeCap":20}""")
            val store = PanelStore(AdminMemoryDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(mapOf("openpanel.adminSettings.v1" to "{}"))
            val repo = NativeAdminRepository(store, { true })
            assertEquals("Managed", repo.managedSection("tablet").getString("tabletName"))
            assertEquals(20, repo.managedSection("kiosk").getInt("volumeLimitPercent"))
            try { repo.setPreference("autoplayNext", false); fail("Managed kiosk value") } catch (expected: IllegalArgumentException) { }
            try { repo.setPreference("tabletName", "Local"); fail("Managed identity") } catch (expected: IllegalArgumentException) { }
            try { repo.setLimit("start", "21:00"); fail("Managed downtime") } catch (expected: IllegalArgumentException) { }
            assertEquals("{}", store.snapshot().values["openpanel.adminSettings.v1"])
        } finally { ManagedSettingsFile.accept(previous); scope.cancel() }
    }

    @Test fun limitsValidateBeforeWritingAndPreserveOtherDays() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(AdminMemoryDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
            store.importWebState(mapOf("openpanel.time-limits.v1" to "{\"weekendMinutes\":75}"))
            val repo = NativeAdminRepository(store, { true })
            repo.setLimit("weekdayMinutes", 45)
            assertEquals(75, JSONObject(store.snapshot().values.getValue("openpanel.time-limits.v1")).getInt("weekendMinutes"))
            try { repo.setLimit("start", "99:90"); fail("Invalid clock") } catch (expected: IllegalArgumentException) { }
            try { repo.setPreference("pinHash", "fake"); fail("Credential writes use PIN repository") } catch (expected: IllegalArgumentException) { }
        } finally { scope.cancel() }
    }
}

private class AdminMemoryDisk : DataStore<Preferences> {
    private val values = MutableStateFlow(emptyPreferences())
    override val data = values
    var started: CompletableDeferred<Unit>? = null
    var release: CompletableDeferred<Unit>? = null
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        started?.complete(Unit)
        release?.await()
        return transform(values.value).also { values.value = it }
    }
}
