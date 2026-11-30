package com.orgista.openpanel

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.File
import java.util.UUID

class LegacyWebStorageTest {
    private fun root() = File("build/legacy-web-storage-tests/${UUID.randomUUID()}").apply { mkdirs() }

    private fun utf16(text: String) = byteArrayOf(0) + text.toByteArray(Charsets.UTF_16LE)
    private fun latin1(text: String) = byteArrayOf(1) + text.toByteArray(Charsets.ISO_8859_1)
    private fun key(origin: String, name: String, encode: (String) -> ByteArray = ::latin1) =
        "_$origin\u0000".toByteArray(Charsets.ISO_8859_1) + encode(name)

    /** One Chromium-shaped log file: a single write batch of put/delete records. */
    private fun writeLog(dir: File, sequence: Long, vararg ops: Pair<ByteArray, ByteArray?>) {
        val batch = ByteArrayOutputStream().apply {
            fun fixed(value: Long, bytes: Int) { for (i in 0 until bytes) write(((value ushr (8 * i)) and 0xff).toInt()) }
            fun prefixed(value: ByteArray) { var n = value.size; while (n >= 0x80) { write((n and 0x7f) or 0x80); n = n ushr 7 }; write(n); write(value) }
            fixed(sequence, 8); fixed(ops.size.toLong(), 4)
            for ((k, v) in ops) if (v == null) { write(0); prefixed(k) } else { write(1); prefixed(k); prefixed(v) }
        }.toByteArray()
        val body = byteArrayOf(1) + batch
        val record = ByteArrayOutputStream().apply {
            val crc = Crc32c.mask(Crc32c.of(body, 0, body.size))
            for (i in 0 until 4) write(((crc ushr (8 * i)) and 0xff).toInt())
            write(batch.size and 0xff); write(batch.size ushr 8)
            write(body)
        }.toByteArray()
        dir.mkdirs()
        File(dir, "%06d.log".format(sequence)).writeBytes(record)
    }

    private fun <T> withStore(verifier: String? = null, everSet: Boolean = verifier != null, block: suspend (PanelStore) -> T): T = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File(root(), "state.preferences_pb")
        try {
            val native = MutableStateFlow(NativePanelState("standalone", false, verifier, everSet, false))
            block(PanelStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }), scope, native))
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    private val admin = """{"salt":"000102030405060708090a0b0c0d0e0f","pinHash":"942eed8586f04aa8cc4b14537eb02bb601b671749b6f95c07a2d2261f83e75a7","question":"Fixture question","answerHash":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}"""

    @Test fun browsingCleanupRunsOnceAndRetriesAnIncompleteCleanup() = runBlocking {
        var done = false
        var clears = 0
        suspend fun cleanup(fail: Boolean = false) = LegacyWebStorage.cleanupIfNeeded(done, { done = true }) {
            clears++
            if (fail) throw IOException("cleanup unavailable")
        }
        try { cleanup(true); fail("Cleanup must report failure") } catch (_: IOException) { }
        assertFalse(done)
        cleanup()
        cleanup()
        assertTrue(done)
        assertEquals(2, clears)
    }

    @Test fun decodesBothChromiumStringFormats() {
        assertEquals("Ünïcödé ✓", LegacyWebStorage.decode(utf16("Ünïcödé ✓")))
        assertEquals("plain", LegacyWebStorage.decode(latin1("plain")))
        assertEquals("legacy", LegacyWebStorage.decode("legacy".toByteArray(Charsets.UTF_16LE)))
        assertEquals("", LegacyWebStorage.decode(ByteArray(0)))
        assertNull(LegacyWebStorage.decode(byteArrayOf(0x41, 0x42, 0x43)))
    }

    @Test fun readsOnlyTheAppOriginAndPanelKeys() = withStore { store ->
        val data = root()
        val dir = File(data, "app_webview/Default/Local Storage/leveldb")
        writeLog(dir, 1,
            "VERSION".toByteArray() to "1".toByteArray(),
            key(LegacyWebStorage.ORIGIN, "openpanel.admin.v1") to latin1(admin),
            key(LegacyWebStorage.ORIGIN, "openpanel.quizzes.v1", ::utf16) to utf16("""[{"name":"Quiz ✓"}]"""),
            key(LegacyWebStorage.ORIGIN, "unrelated.key") to latin1("ignored"),
            key("https://example.org", "openpanel.time-limits.v1") to latin1("other origin"),
        )
        val found = LegacyWebStorage.importIfNeeded(store, data, "test")
        assertNotNull(found)
        val state = store.snapshot()
        assertTrue(state.imported)
        assertEquals("test", state.importedByVersion)
        assertEquals(mapOf("openpanel.admin.v1" to admin, "openpanel.quizzes.v1" to """[{"name":"Quiz ✓"}]"""), state.values)
    }

    @Test fun olderWebViewLayoutWithoutProfileFolderIsRead() = withStore { store ->
        val data = root()
        writeLog(File(data, "app_webview/Local Storage/leveldb"), 1, key(LegacyWebStorage.ORIGIN, "openpanel.admin.v1") to latin1(admin))
        assertNotNull(LegacyWebStorage.importIfNeeded(store, data, "test"))
        assertEquals(admin, store.snapshot().values["openpanel.admin.v1"])
    }

    @Test fun mirrorMetadataSuppliesBaselineAndWriteCounter() = runBlocking {
        val data = root()
        val mirror = """{"values":{"openpanel.time-limits.v1":"old","unknown":"x"},"writeCounter":42,"importedByVersion":"1.1.117"}"""
        writeLog(File(data, "app_webview/Default/Local Storage/leveldb"), 1,
            key(LegacyWebStorage.ORIGIN, "openpanel.admin.v1") to latin1(admin),
            key(LegacyWebStorage.ORIGIN, "openpanel.time-limits.v1") to latin1("new"),
            key(LegacyWebStorage.ORIGIN, "panel.mirror.v1") to latin1(mirror))
        val snapshot = LegacyWebStorage.snapshot(data)!!
        assertEquals(mapOf("openpanel.time-limits.v1" to "old"), snapshot.baseline)
        assertEquals(42L, snapshot.writeCounter)
        assertEquals(setOf("openpanel.admin.v1", "openpanel.time-limits.v1"), snapshot.values.keys)
    }

    @Test fun completedImportIsNeverReplaced() = withStore { store ->
        store.importWebState(mapOf("openpanel.admin.v1" to admin, "openpanel.time-limits.v1" to "native"))
        val data = root()
        writeLog(File(data, "app_webview/Default/Local Storage/leveldb"), 1,
            key(LegacyWebStorage.ORIGIN, "openpanel.admin.v1") to latin1("stale"),
            key(LegacyWebStorage.ORIGIN, "openpanel.time-limits.v1") to latin1("stale"))
        assertNull(LegacyWebStorage.importIfNeeded(store, data, "test"))
        // Even a call that raced past the first check leaves the completed import alone.
        store.importWebState(mapOf("openpanel.time-limits.v1" to "stale"), onlyIfNotImported = true)
        assertEquals("native", store.snapshot().values["openpanel.time-limits.v1"])
        assertEquals(admin, store.snapshot().values["openpanel.admin.v1"])
    }

    @Test fun importIsIdempotentAcrossRepeatedStarts() = withStore { store ->
        val data = root()
        writeLog(File(data, "app_webview/Default/Local Storage/leveldb"), 1,
            key(LegacyWebStorage.ORIGIN, "openpanel.admin.v1") to latin1(admin),
            key(LegacyWebStorage.ORIGIN, "openpanel.earned-time.v1") to latin1("""{"minutes":12}"""))
        LegacyWebStorage.importIfNeeded(store, data, "test")
        val first = store.snapshot()
        assertNull(LegacyWebStorage.importIfNeeded(store, data, "test"))
        assertEquals(first.values, store.snapshot().values)
        assertEquals(first.revision, store.snapshot().revision)
    }

    @Test fun missingAdminWithNativeVerifierStaysUnimportedLikeTheWebImport() = withStore(verifier = "aa") { store ->
        val data = root()
        writeLog(File(data, "app_webview/Default/Local Storage/leveldb"), 1,
            key(LegacyWebStorage.ORIGIN, "openpanel.time-limits.v1") to latin1("limits"))
        LegacyWebStorage.importIfNeeded(store, data, "test")
        assertFalse(store.snapshot().imported)
        assertEquals("limits", store.snapshot().values["openpanel.time-limits.v1"])
    }

    @Test fun damagedReadIsRepeatedBeforeImportingAndReportsLoss() = withStore { store ->
        var reads = 0
        val data = root()
        val first = LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin), null, 0, 2, data)
        val second = first.copy(values = first.values + ("openpanel.quizzes.v1" to "[]"), damaged = 1)
        LegacyWebStorage.importIfNeeded(store, data, "test") { if (++reads == 1) first else second }
        assertEquals(2, reads)
        assertTrue(store.snapshot().imported)
        assertEquals("[]", store.snapshot().values["openpanel.quizzes.v1"])
        val diagnostics = store.snapshot().values.getValue("openpanel.diagnostics.v1")
        assertTrue(diagnostics.contains("damaged blocks/records=1"))
    }

    @Test fun cleanSecondReadFinalizesWithoutLossWarning() = withStore { store ->
        var reads = 0
        val data = root()
        val found = LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin), null, 0, 1, data)
        LegacyWebStorage.importIfNeeded(store, data, "test") { found.copy(damaged = if (++reads == 1) 1 else 0) }
        assertEquals(2, reads)
        assertTrue(store.snapshot().imported)
        assertNull(store.snapshot().values["openpanel.diagnostics.v1"])
    }

    @Test fun missingAdminRetriesThenAllowsLegacyAuthenticationWithoutChangingVerifier() = withStore(NativePinCrypto.legacy("1234")) { store ->
        val recovery = store.legacyImport
        repeat(2) {
            recovery.run(store, root(), false, {}) { null }
            assertFalse(store.snapshot().imported)
        }
        recovery.run(store, root(), false, {}) { null }
        assertTrue(store.snapshot().imported)
        assertEquals(NativePinCrypto.legacy("1234"), store.native.value.verifier)
        assertFalse(recovery.resetRequired.value)
    }

    @Test fun unreadableFilesRetryThenRecoverOnlyAnUnsaltedNativeGate() = withStore(NativePinCrypto.legacy("1234")) { store ->
        repeat(3) { store.legacyImport.run(store, root(), false, {}) { throw java.io.IOException("unreadable") } }
        assertTrue(store.snapshot().imported)
        assertTrue(store.snapshot().values.getValue("openpanel.diagnostics.v1").contains("unreadable"))
    }

    @Test fun lostSaltOrUnknownGateRequiresDeviceManagerReset() = withStore("a".repeat(64)) { store ->
        repeat(3) { store.legacyImport.run(store, root(), false, {}) { null } }
        assertFalse(store.snapshot().imported)
        assertTrue(store.legacyImport.resetRequired.value)
        assertEquals("a".repeat(64), store.native.value.verifier)
    }

    @Test fun unreadableFilesWithoutNativeGateNeverSilentlyUnlock() = withStore { store ->
        repeat(3) { store.legacyImport.run(store, root(), false, {}) { throw java.io.IOException("unreadable") } }
        assertFalse(store.snapshot().imported)
        assertTrue(store.legacyImport.resetRequired.value)
    }

    @Test fun laterRetryImportsARecoveredDatabase() = withStore { store ->
        store.legacyImport.run(store, root(), false, {}) { throw java.io.IOException("unreadable") }
        store.legacyImport.run(store, root(), false, {}) { LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin), null, 0, 0, root()) }
        assertTrue(store.snapshot().imported)
        assertFalse(store.legacyImport.resetRequired.value)
    }

    @Test fun nativeDoneFlagPreventsReimportAfterStoreReset() = withStore { store ->
        var marked = false
        store.legacyImport.run(store, root(), true, { marked = true }) { error("must not reread legacy files") }
        assertTrue(store.snapshot().imported)
        assertTrue(marked)
        assertTrue(store.snapshot().values.isEmpty())
    }

    @Test fun freshInstallConfirmsImportAndWritesNativeMarker() = withStore { store ->
        var marked = false
        store.legacyImport.run(store, root(), false, { marked = true }) { null }
        assertTrue(store.snapshot().imported)
        assertTrue(marked)
    }

    @Test fun secondReadFailureDoesNotConfirmOrMarkTheImport() = withStore { store ->
        var reads = 0
        var marked = false
        store.legacyImport.run(store, root(), false, { marked = true }) {
            if (++reads == 2) throw java.io.IOException("second read failed")
            LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin), null, 0, 1, root())
        }
        assertFalse(store.snapshot().imported)
        assertFalse(marked)
    }

    @Test fun unreadableSaltedGateCannotBeRecoveredOrMarkedDone() = withStore("a".repeat(64)) { store ->
        var marked = false
        repeat(3) { store.legacyImport.run(store, root(), false, { marked = true }) { throw java.io.IOException("unreadable") } }
        assertFalse(store.snapshot().imported)
        assertFalse(marked)
        assertTrue(store.legacyImport.resetRequired.value)
    }

    @Test fun cleanSecondReadReportsKeysItCouldNotRecover() = withStore { store ->
        var reads = 0
        val first = LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin, "openpanel.quizzes.v1" to "[]"), null, 0, 1, root())
        LegacyWebStorage.importIfNeeded(store, root(), "test") {
            if (++reads == 1) first else first.copy(values = first.values - "openpanel.quizzes.v1", damaged = 0)
        }
        assertTrue(store.snapshot().imported)
        assertTrue(store.snapshot().values.getValue("openpanel.diagnostics.v1").contains("keys absent on second read=openpanel.quizzes.v1"))
    }

    @Test fun malformedAdminWithSaltedGateRequiresReset() = withStore("a".repeat(64)) { store ->
        repeat(3) {
            store.legacyImport.run(store, root(), false, {}) {
                LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to "{bad json}"), null, 0, 0, root())
            }
        }
        assertFalse(store.snapshot().imported)
        assertTrue(store.legacyImport.resetRequired.value)
    }

    @Test fun importedUnsaltedAdminWithJsonNullSaltStillAuthenticates() = withStore(NativePinCrypto.legacy("1234")) { store ->
        var gate: String? = NativePinCrypto.legacy("1234")
        val record = """{"salt":null,"pinHash":"$gate","question":"Pet?","answerHash":"${NativePinCrypto.legacy("rex")}"}"""
        store.importWebState(mapOf("openpanel.admin.v1" to record))
        val pin = NativePinRepository(store, { gate }, { gate = it; true }, { 0L }, { 0L }, { 60_000L })
        assertTrue(pin.verifyAdmin("1234"))
        assertTrue(pin.adminSessionActive())
    }

    @Test fun previouslySetButLostNativeGateCannotSilentlyUnlock() = withStore(everSet = true) { store ->
        repeat(3) { store.legacyImport.run(store, root(), true, {}) { error("completed import must not reread") } }
        assertFalse(store.snapshot().imported)
        assertTrue(store.legacyImport.resetRequired.value)
    }

    @Test fun adminHashWithLostSaltRequiresManagerReset() = withStore("942eed8586f04aa8cc4b14537eb02bb601b671749b6f95c07a2d2261f83e75a7") { store ->
        repeat(3) {
            store.legacyImport.run(store, root(), false, {}) {
                LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to org.json.JSONObject(admin).apply { remove("salt") }.toString()), null, 0, 0, root())
            }
        }
        assertFalse(store.snapshot().imported)
        assertTrue(store.legacyImport.resetRequired.value)
    }

    @Test fun nativeWriteFailuresDoNotUseUpTheFailedReadBudget() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val disk = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            val prefs = MutableStateFlow<androidx.datastore.preferences.core.Preferences>(androidx.datastore.preferences.core.emptyPreferences())
            var reject = true
            override val data = prefs
            override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences): androidx.datastore.preferences.core.Preferences {
                if (reject) throw java.io.IOException("native write failed")
                return transform(prefs.value).also { prefs.value = it }
            }
        }
        try {
            val native = MutableStateFlow(NativePanelState("standalone", false, NativePinCrypto.legacy("1234"), true, false))
            val store = PanelStore(disk, scope, native)
            repeat(3) {
                try {
                    store.legacyImport.run(store, root(), false, {}) { LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin), null, 0, 0, root()) }
                    org.junit.Assert.fail("Native write must fail")
                } catch (_: java.io.IOException) { }
            }
            disk.reject = false
            store.legacyImport.run(store, root(), false, {}) { throw java.io.IOException("one source read failed") }
            assertFalse(store.snapshot().imported)
            assertFalse(store.legacyImport.resetRequired.value)
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun losingAdminOnACleanSecondReadCannotUnlockAnUnknownGate() = withStore { store ->
        var reads = 0
        repeat(3) {
            store.legacyImport.run(store, root(), false, {}) {
                if (++reads == 1) LegacyWebStorage.Snapshot(mapOf("openpanel.admin.v1" to admin), null, 0, 1, root())
                else LegacyWebStorage.Snapshot(mapOf("openpanel.quizzes.v1" to "[]"), null, 0, 0, root())
            }
        }
        assertFalse(store.snapshot().imported)
        assertTrue(store.legacyImport.resetRequired.value)
    }

    @Test fun uncertainAdminSurvivesRestartEvenWhenLegacyFilesBecomeEmpty() = withStore { store ->
        var persisted = false
        store.legacyImport.run(store, root(), false, {}, markAdminUncertain = { persisted = true }) { throw java.io.IOException("unreadable") }
        assertTrue(persisted)
        val restarted = LegacyImportRecovery()
        repeat(3) { restarted.run(store, root(), false, {}, adminUncertain = persisted) { null } }
        assertFalse(store.snapshot().imported)
        assertTrue(restarted.resetRequired.value)
    }

    @Test fun nothingToImportLeavesTheStoreUntouched() = withStore { store ->
        val data = root()
        assertNull(LegacyWebStorage.importIfNeeded(store, data, "test")) // no WebView data at all
        val dir = File(data, "app_webview/Default/Local Storage/leveldb").apply { mkdirs() }
        File(dir, "LOCK").writeBytes(ByteArray(0))
        assertNull(LegacyWebStorage.importIfNeeded(store, data, "test")) // empty database folder
        writeLog(dir, 1, key(LegacyWebStorage.ORIGIN, "unrelated") to latin1("x"))
        assertNull(LegacyWebStorage.importIfNeeded(store, data, "test")) // no panel keys
        File(dir, "000002.log").writeBytes(ByteArray(64) { 0x5a }) // garbage log
        try {
            LegacyWebStorage.importIfNeeded(store, data, "test")
            org.junit.Assert.fail("Damaged storage without a recoverable gate must remain closed")
        } catch (_: java.io.IOException) { }
        assertFalse(store.snapshot().imported)
        assertTrue(store.snapshot().values.isEmpty())
        assertEquals(setOf("000001.log", "000002.log", "LOCK"), dir.list()!!.toSet()) // files are never changed
    }
}
