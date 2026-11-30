package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.cancelAndJoin
import java.io.IOException
import java.io.File
import java.util.UUID
import java.util.Properties

class PanelStoreTest {
    @Test fun mappingIsCompleteAndUnique() {
        assertEquals(24, PanelKeys.web.size)
        assertTrue(PanelKeys.web.contains("openpanel.admin.pending.v1"))
        assertTrue(PanelKeys.web.contains("openpanel.youtube.v1"))
        assertThrows(IllegalArgumentException::class.java) {
            PanelImport.merge(emptyMap(), mapOf("unknown" to "bad"), false)
        }
    }

    @Test fun upgradeFixtureSurvivesDataStoreReopenAndStaleReimport() = runBlocking {
        val properties = Properties().apply {
            PanelStoreTest::class.java.getResourceAsStream("/localStorage-1.1.115.properties")!!.use { load(it) }
        }
        val fixture = properties.stringPropertyNames().associateWith { properties.getProperty(it) }
        assertEquals(PanelKeys.web, fixture.keys)
        val directory = File("build/panelstore-tests/${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(directory, "state.preferences_pb")
        val native = MutableStateFlow(NativePanelState("companion", false, null, false, false))
        val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val secondScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val first = PanelStore(PreferenceDataStoreFactory.create(scope = firstScope, produceFile = { file }), firstScope, native)
            assertEquals(fixture, first.importWebState(fixture).values)
            firstScope.coroutineContext[Job]?.cancelAndJoin()
            val restarted = PanelStore(PreferenceDataStoreFactory.create(scope = secondScope, produceFile = { file }), secondScope, native)
            assertTrue(restarted.snapshot().imported)
            assertEquals(NativeSurfacePolicy.betaSurfaces, restarted.snapshot().nativeUi)
            assertEquals(fixture, restarted.snapshot().values)
            assertEquals(fixture, restarted.importWebState(mapOf("openpanel.admin.v1" to "stale"), mapOf("openpanel.admin.v1" to "stale")).values)
        } finally {
            firstScope.coroutineContext[Job]?.cancelAndJoin()
            secondScope.coroutineContext[Job]?.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test fun dataStoreImportIsAtomicAcrossCommitFailureAndRestart() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = MemoryPanelDisk()
            val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("companion", false, null, false, false)))
            val fixture = mapOf("openpanel.admin.v1" to "legacy verifier", "openpanel.earned-time.v1" to "claimed ledger")
            disk.failCommit = true
            try { store.importWebState(fixture); fail("Import must fail") }
            catch (expected: IOException) { assertFalse(store.snapshot().imported) }
            assertTrue(store.snapshot().values.isEmpty())
            assertEquals(fixture, store.importWebState(fixture).values)
            val restarted = PanelStore(disk, scope, MutableStateFlow(NativePanelState("companion", false, null, false, false)))
            assertEquals(fixture, restarted.importWebState(mapOf("openpanel.admin.v1" to "stale"), mapOf("openpanel.admin.v1" to "stale")).values)
            try {
                restarted.updateState(mapOf("openpanel.admin.v1" to null)) { throw IllegalStateException("denied") }
                fail("Unauthorized update must fail")
            } catch (expected: IllegalStateException) { assertEquals(fixture, restarted.snapshot().values) }
            disk.failCommit = true
            try { restarted.updateState(mapOf("openpanel.earned-time.v1" to "lost")) { }; fail("Write must fail") }
            catch (expected: IOException) { assertEquals(fixture, restarted.snapshot().values) }
            assertTrue(restarted.saveError.value)
            restarted.updateState(mapOf("openpanel.earned-time.v1" to "saved")) { }
            assertFalse(restarted.saveError.value)
        } finally { scope.coroutineContext[Job]?.cancel() }
    }

    @Test fun rollbackWritesMergeAgainstAcknowledgedMirror() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(MemoryPanelDisk(), scope, MutableStateFlow(NativePanelState("companion", false, null, false, false)))
            val original = mapOf("openpanel.admin.v1" to "pin", "openpanel.time-limits.v1" to "old")
            store.importWebState(original)
            store.updateState(mapOf("openpanel.time-limits.v1" to "native")) {}
            assertEquals("native", store.importWebState(original, original).values["openpanel.time-limits.v1"])
            assertEquals("rollback", store.importWebState(original + ("openpanel.time-limits.v1" to "rollback"), original).values["openpanel.time-limits.v1"])
            val newer = original + ("openpanel.time-limits.v1" to "newest")
            assertEquals("newest", store.importWebState(newer, newer, writeCounter = 500).values["openpanel.time-limits.v1"])
            assertTrue(store.snapshot().revision > 500)
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun emptyWebMirrorRetainsNativeImportAndSettings() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(MemoryPanelDisk(), scope,
                MutableStateFlow(NativePanelState("standalone", false, "pin", true, false)), MemoryPanelDisk())
            val original = mapOf("openpanel.admin.v1" to "pin", "openpanel.standalone.onboarded.v1" to "1",
                "openpanel.time-usage.v1" to "usage")
            store.importWebState(original)
            for (baseline in listOf(null, original)) {
                val recovered = store.importWebState(emptyMap(), baseline)
                assertTrue(recovered.imported)
                assertEquals(original, recovered.values)
            }
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun missingWebAdminDoesNotCompleteImportWhenNativeVerifierExists() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(MemoryPanelDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, "pin", true, false)))
            assertFalse(store.importWebState(mapOf("openpanel.time-limits.v1" to "limits")).imported)
            val completed = store.importWebState(mapOf("openpanel.admin.v1" to "pin"))
            assertTrue(completed.imported)
            assertEquals("pin", completed.values["openpanel.admin.v1"])
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun usageFlushesToSmallStoreAndSurvivesReimport() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = MemoryPanelDisk()
            val activity = MemoryPanelDisk()
            val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("companion", false, null, false, false)), activity)
            val original = mapOf("openpanel.admin.v1" to "pin", "openpanel.time-usage.v1" to "old usage")
            store.importWebState(original)
            store.updateState(mapOf("openpanel.time-usage.v1" to "new usage")) {}
            assertNull(disk.values.value[androidx.datastore.preferences.core.stringPreferencesKey("openpanel.time-usage.v1")])
            val mirror = original + ("openpanel.time-usage.v1" to "new usage")
            assertEquals("new usage", store.importWebState(mirror, mirror).values["openpanel.time-usage.v1"])
            store.flushActivity()
            assertEquals("new usage", activity.values.value[androidx.datastore.preferences.core.stringPreferencesKey("openpanel.time-usage.v1")])
            assertEquals(BuildConfig.VERSION_NAME, store.snapshot().importedByVersion)
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun unflushedUsageRecoversFromAcknowledgedMirrorAfterProcessStop() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = MemoryPanelDisk()
            val activity = MemoryPanelDisk()
            val native = MutableStateFlow(NativePanelState("companion", false, null, false, false))
            val store = PanelStore(disk, scope, native, activity)
            val original = mapOf("openpanel.admin.v1" to "pin", "openpanel.time-usage.v1" to "old usage")
            store.importWebState(original)
            val acknowledged = store.updateState(mapOf("openpanel.time-usage.v1" to "latest usage")) {}
            val mirror = original + ("openpanel.time-usage.v1" to "latest usage")
            val restarted = PanelStore(disk, scope, native, activity)
            assertEquals("latest usage", restarted.importWebState(mirror, mirror, writeCounter = acknowledged.revision).values["openpanel.time-usage.v1"])
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun lifecycleFlushWaitsForActivityLoad() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val activity = MemoryPanelDisk()
            val counterKey = androidx.datastore.preferences.core.longPreferencesKey("revision")
            activity.values.value = androidx.datastore.preferences.core.mutablePreferencesOf(counterKey to 99L)
            val allowRead = kotlinx.coroutines.CompletableDeferred<Unit>()
            val delayed = object : DataStore<Preferences> by activity {
                override val data = kotlinx.coroutines.flow.flow {
                    allowRead.await()
                    emit(activity.values.value)
                }
            }
            val store = PanelStore(MemoryPanelDisk(), scope,
                MutableStateFlow(NativePanelState("companion", false, null, false, false)), delayed)
            val flushing = scope.launch { store.flushActivity() }
            assertFalse(flushing.isCompleted)
            assertEquals(99L, activity.values.value[counterKey])
            allowRead.complete(Unit)
            flushing.join()
            assertEquals(99L, activity.values.value[counterKey])
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun latePauseUsageIsDurableBeforeAcknowledgement() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = MemoryPanelDisk()
            val activity = MemoryPanelDisk()
            val native = MutableStateFlow(NativePanelState("companion", false, null, false, false))
            val store = PanelStore(disk, scope, native, activity)
            store.importWebState(mapOf("openpanel.admin.v1" to "pin"))
            store.setActivityPaused(true)
            store.flushActivity()
            store.updateState(mapOf("openpanel.time-usage.v1" to "final pause sample")) {}
            assertEquals("final pause sample", activity.values.value[androidx.datastore.preferences.core.stringPreferencesKey("openpanel.time-usage.v1")])
            activity.failCommit = true
            try {
                store.updateState(mapOf("openpanel.time-usage.v1" to "rejected")) {}
                fail("Paused writes must report persistence failure")
            } catch (expected: IOException) {
                assertEquals("final pause sample", store.snapshot().values["openpanel.time-usage.v1"])
            }
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun staleAcknowledgedActivityMirrorDoesNotReplaceNewerNativeUsage() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(MemoryPanelDisk(), scope,
                MutableStateFlow(NativePanelState("companion", false, null, false, false)), MemoryPanelDisk())
            val original = mapOf("openpanel.admin.v1" to "pin", "openpanel.time-usage.v1" to "old usage")
            val acknowledged = store.importWebState(original).revision
            store.updateState(mapOf("openpanel.time-usage.v1" to "newer native usage")) {}
            store.flushActivity()
            assertEquals("newer native usage", store.importWebState(original, original, writeCounter = acknowledged).values["openpanel.time-usage.v1"])
            val legacy = original + ("openpanel.time-usage.v1" to "new rollback usage")
            assertEquals("new rollback usage", store.importWebState(legacy, original, writeCounter = acknowledged).values["openpanel.time-usage.v1"])
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun reupgradeKeepsLargestUsageForTheSameDay() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = PanelStore(MemoryPanelDisk(), scope,
                MutableStateFlow(NativePanelState("companion", false, null, false, false)), MemoryPanelDisk())
            val key = "openpanel.time-usage.v1"
            fun usage(day: String, used: Long, extra: Long = 0) = """{"day":"$day","usedMs":$used,"extraMs":$extra,"endedForDay":false}"""
            val original = mapOf("openpanel.admin.v1" to "pin", key to usage("2026-10-26", 100_000))
            val acknowledged = store.importWebState(original).revision
            // Native usage ran ahead of the throttled rollback mirror, then 1.1.115 granted extra time from the stale mirror.
            store.updateState(mapOf(key to usage("2026-10-26", 175_000))) {}
            store.flushActivity()
            val rollback = original + (key to usage("2026-10-26", 130_000, 900_000))
            assertEquals(usage("2026-10-26", 175_000, 900_000), store.importWebState(rollback, original, writeCounter = acknowledged).values[key])
            // A larger web ledger for the same day wins over native.
            val later = original + (key to usage("2026-10-26", 179_000, 900_000))
            assertEquals(usage("2026-10-26", 179_000, 900_000), store.importWebState(later, original, writeCounter = acknowledged).values[key])
            // A record from an earlier day never replaces today's usage; single-digit months and days compare numerically.
            assertEquals(usage("2026-10-26", 1_000), PanelImport.newestUsage(usage("2026-9-30", 500_000), usage("2026-10-26", 1_000)))
            assertEquals(usage("2026-10-26", 1_000), PanelImport.newestUsage(usage("2026-10-26", 1_000), usage("2026-10-3", 500_000)))
            assertEquals("old usage", PanelImport.newestUsage("old usage", usage("2026-10-26", 1_000)))
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun corruptMainStoreHonorsActivityDeletionFromRollbackMirror() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val activity = MemoryPanelDisk()
            val native = MutableStateFlow(NativePanelState("companion", false, null, false, false))
            val original = mapOf("openpanel.admin.v1" to "pin", "openpanel.time-usage.v1" to "removed usage")
            val store = PanelStore(MemoryPanelDisk(), scope, native, activity)
            store.importWebState(original)
            val recovered = PanelStore(MemoryPanelDisk(), scope, native, activity)
            assertNull(recovered.importWebState(original - "openpanel.time-usage.v1", original).values["openpanel.time-usage.v1"])
            assertNull(PanelStore(MemoryPanelDisk(), scope, native, activity).snapshot().values["openpanel.time-usage.v1"])
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun corruptActivityPreservesKnownUsageOrExhaustsTodayAndRecordsDiagnostic() = runBlocking {
        for (known in listOf<String?>(null, SessionTime.encodeUsage(SessionTime.initialUsage(System.currentTimeMillis()).copy(usedMs = 42_000)))) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val directory = File("build/panelstore-tests/${UUID.randomUUID()}").apply { mkdirs() }
            try {
                val main = MemoryPanelDisk()
                if (known != null) main.values.value = androidx.datastore.preferences.core.mutablePreferencesOf(
                    androidx.datastore.preferences.core.stringPreferencesKey("openpanel.time-usage.v1") to known)
                val file = File(directory, "activity.preferences_pb").apply { writeBytes(byteArrayOf(15)) }
                val activity = PreferenceDataStoreFactory.create(scope = scope,
                    corruptionHandler = ReplaceFileCorruptionHandler { PanelStore.corruptActivityPreferences() }, produceFile = { file })
                val store = PanelStore(main, scope, MutableStateFlow(NativePanelState("companion", false, null, false, false)), activity)
                val recovered = store.snapshot()
                val usage = SessionTime.decodeUsage(recovered.values["openpanel.time-usage.v1"], System.currentTimeMillis())
                if (known != null) assertTrue(usage.usedMs >= 42_000L)
                else assertEquals("limit", SessionTime.status(SessionLimits(1, 1), usage, SessionEarned(), usage.now).reason)
                assertTrue(recovered.values.getValue("openpanel.diagnostics.v1").contains("Activity storage was corrupt"))
                store.flushActivity()
                val restarted = PanelStore(main, scope, store.native, activity)
                assertEquals(usage.usedMs, SessionTime.decodeUsage(restarted.snapshot().values["openpanel.time-usage.v1"], usage.now).usedMs)
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
                directory.deleteRecursively()
            }
        }
    }

    @Test fun corruptStoreRequiresAndAcceptsRetainedWebMirror() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val directory = File("build/panelstore-tests/${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val file = File(directory, "state.preferences_pb").apply { writeBytes(byteArrayOf(15)) }
            var recovered = false
            val disk = PreferenceDataStoreFactory.create(scope = scope,
                corruptionHandler = ReplaceFileCorruptionHandler { recovered = true; emptyPreferences() }, produceFile = { file })
            val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("standalone", false, "pin", true, false)))
            assertFalse(store.snapshot().imported)
            assertTrue(recovered)
            val mirror = mapOf("openpanel.admin.v1" to "pin", "openpanel.time-limits.v1" to "rollback limits")
            assertEquals(mirror, store.importWebState(mirror, mirror).values)
            assertTrue(store.snapshot().imported)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test fun gateWaitsForLoadedStoreBeforeHome() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(PanelState())
            val gate = SessionGate(state, scope) { GateInputs(onboarding = !it.loaded || !it.imported) }
            val observer = scope.launch { gate.surface.collect() }
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Onboarding, gate.surface.value)
            state.value = PanelState(loaded = true, imported = true)
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Home, gate.surface.value)
            observer.cancelAndJoin()
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun gateDoesNotEvaluateWithoutObservers() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var evaluations = 0
            val state = MutableStateFlow(PanelState(loaded = true, imported = true))
            SessionGate(state, scope) { evaluations++; GateInputs() }
            state.value = state.value.copy(revision = 1)
            kotlinx.coroutines.yield()
            assertEquals(0, evaluations)
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun gateCoversAllCombinations() {
        for (bits in 0 until 64) {
            val flags = (0..5).map { bits and (1 shl it) != 0 }
            val expected = when {
                flags[0] -> SessionSurface.Onboarding
                flags[2] -> SessionSurface.Admin
                flags[1] -> SessionSurface.Pin
                flags[4] -> SessionSurface.TimeLock
                flags[3] -> SessionSurface.Sleep
                flags[5] -> SessionSurface.Quiz
                else -> SessionSurface.Home
            }
            assertEquals("Gate inputs $bits", expected, SessionGate.decide(GateInputs(flags[0], flags[1], flags[2], flags[3], flags[4], flags[5])))
        }
    }

    @Test fun unreadableActivityStoreNeverHoldsSnapshotOrImport() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val native = MutableStateFlow(NativePanelState("companion", false, null, false, false))
            val store = PanelStore(MemoryPanelDisk(), scope, native, UnreadableDisk())
            val usage = """{"day":"2026-10-26","usedMs":5}"""
            val snapshot = kotlinx.coroutines.withTimeout(10_000) { store.snapshot() }
            assertFalse(snapshot.imported)
            val imported = kotlinx.coroutines.withTimeout(10_000) {
                store.importWebState(mapOf("openpanel.time-usage.v1" to usage, "openpanel.appMode.v1" to "companion"))
            }
            val recovered = SessionTime.decodeUsage(imported.values["openpanel.time-usage.v1"], System.currentTimeMillis())
            assertEquals("limit", SessionTime.status(SessionLimits(1, 1), recovered, SessionEarned(), recovered.now).reason)
            assertTrue(imported.values.getValue("openpanel.diagnostics.v1").contains("unreadable"))
            assertEquals("companion", imported.values["openpanel.appMode.v1"])
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun pendingRecordPromotionIsFlagsOffSafe() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val salt = NativePinCrypto.salt()
            val hash = NativePinCrypto.derive("1234", salt)
            val pending = "{\"record\":{\"salt\":\"$salt\",\"pinHash\":\"$hash\",\"question\":\"Q\",\"answerHash\":\"A\"},\"previous\":null}"
            val mismatchedPending = "{\"record\":{\"salt\":\"$salt\",\"pinHash\":\"otherhash\",\"question\":\"Q\",\"answerHash\":\"A\"},\"previous\":null}"
            val native = MutableStateFlow(NativePanelState("standalone", false, hash, true, false))

            val storeNoAdmin = PanelStore(MemoryPanelDisk(), scope, native, MemoryPanelDisk())

            val stateMismatched = storeNoAdmin.importWebState(mapOf("openpanel.admin.pending.v1" to mismatchedPending))
            assertNull(stateMismatched.values["openpanel.admin.v1"])
            assertFalse(stateMismatched.imported)

            val storeEmptyVerifier = PanelStore(MemoryPanelDisk(), scope, MutableStateFlow(native.value.copy(verifier = null)), MemoryPanelDisk())
            val stateEmptyVerifier = storeEmptyVerifier.importWebState(mapOf("openpanel.admin.pending.v1" to pending))
            assertNull(stateEmptyVerifier.values["openpanel.admin.v1"])
            assertFalse(stateEmptyVerifier.imported)

            val existingAdmin = "{\"salt\":\"$salt\",\"pinHash\":\"existing\",\"question\":\"Q\",\"answerHash\":\"A\"}"
            val storeExistingAdmin = PanelStore(MemoryPanelDisk(), scope, native, MemoryPanelDisk())
            val stateExistingAdmin = storeExistingAdmin.importWebState(mapOf("openpanel.admin.v1" to existingAdmin, "openpanel.admin.pending.v1" to pending))
            assertEquals(existingAdmin, stateExistingAdmin.values["openpanel.admin.v1"])

            val storeMatching = PanelStore(MemoryPanelDisk(), scope, native, MemoryPanelDisk())
            val stateMatching = storeMatching.importWebState(mapOf("openpanel.admin.pending.v1" to pending))
            assertNotNull(stateMatching.values["openpanel.admin.v1"])
            assertNull(stateMatching.values["openpanel.admin.pending.v1"])
            assertEquals("{\"failed\":0,\"lockedUntil\":0}", stateMatching.values["openpanel.admin.throttle.v1"])
            assertTrue(stateMatching.imported)
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }
}

private class UnreadableDisk : DataStore<Preferences> {
    var writes = 0
    override val data: Flow<Preferences> = kotlinx.coroutines.flow.flow { throw IOException("activity store unreadable") }
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        writes++
        throw IOException("activity store unreadable")
    }
}

private class MemoryPanelDisk : DataStore<Preferences> {
    val values = MutableStateFlow(emptyPreferences())
    var failCommit = false
    override val data: Flow<Preferences> = values
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        val next = transform(values.value)
        if (failCommit) { failCommit = false; throw IOException("fixture disk full") }
        values.value = next
        return next
    }
}
