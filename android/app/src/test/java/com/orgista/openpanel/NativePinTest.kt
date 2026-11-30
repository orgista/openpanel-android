package com.orgista.openpanel

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class NativePinTest {
    @Test fun saltedVerifierMatchesWebCryptoAndLegacyStillVerifies() {
        val salt = "000102030405060708090a0b0c0d0e0f"
        assertEquals("942eed8586f04aa8cc4b14537eb02bb601b671749b6f95c07a2d2261f83e75a7", NativePinCrypto.derive("1234", salt))
        assertTrue(NativePinCrypto.matches(NativePinRecord(null, NativePinCrypto.legacy("1234")), "1234"))
        assertFalse(NativePinCrypto.matches(NativePinRecord(null, NativePinCrypto.legacy("1234")), "4321"))
        assertFalse(NativePinCrypto.matches(NativePinRecord("bad salt", "bad"), "1234"))
    }

    @Test fun missingAdminOnlyAcceptsTheLegacyNativePinAndKeepsTheGate() = runBlocking {
        val disk = MemoryPins().apply { admin = null }
        val gate = NativePinCrypto.legacy("1234")
        val auth = NativePinRepository(disk, { gate }, { 0L }, { 0L }, { 60_000L })
        assertFalse(auth.verifyAdmin("4321"))
        assertFalse(auth.adminSessionActive())
        assertTrue(auth.verifyAdmin("1234"))
        assertTrue(auth.adminSessionActive())
        assertNull(disk.admin)
    }

    @Test fun missingSaltCannotBeReplacedWithAnUnsaltedCheck() = runBlocking {
        val disk = MemoryPins().apply { admin = null }
        val gate = NativePinCrypto.derive("1234", "000102030405060708090a0b0c0d0e0f")
        val auth = NativePinRepository(disk, { gate }, { 0L }, { 0L }, { 60_000L })
        assertFalse(NativePinCrypto.isLegacyVerifier(gate))
        assertFalse(auth.verifyAdmin("1234"))
        assertFalse(auth.adminSessionActive())
        assertNull(disk.admin)
    }

    @Test fun adminSixthMissLocksAndBackoffSurvivesNewRepository() = runBlocking {
        val disk = MemoryPins()
        var now = 1_000_000L
        val auth = repository(disk, { now })
        repeat(5) { assertFalse(auth.verifyAdmin("0000")) }
        assertEquals(0L, auth.lockoutRemaining(NativePinKind.Admin))
        assertFalse(auth.verifyAdmin("0000"))
        assertEquals(30_000L, auth.lockoutRemaining(NativePinKind.Admin))
        val restarted = repository(disk, { now })
        assertFalse(restarted.verifyAdmin("9876"))
        assertEquals(6, disk.throttles.getValue(NativePinKind.Admin).failed)
        now += 30_000
        assertFalse(restarted.verifyAdmin("0000"))
        assertEquals(60_000L, restarted.lockoutRemaining(NativePinKind.Admin))
        repeat(6) { now += restarted.lockoutRemaining(NativePinKind.Admin); restarted.verifyAdmin("0000") }
        assertEquals(900_000L, restarted.lockoutRemaining(NativePinKind.Admin))
        now += 900_000
        assertTrue(restarted.verifyAdmin("9876"))
        assertEquals(0, disk.throttles.getValue(NativePinKind.Admin).failed)
    }

    @Test fun kidFifthMissLocksForMinuteAndKeepsAdminBudgetSeparate() = runBlocking {
        val disk = MemoryPins()
        var now = 1_000_000L
        val auth = repository(disk, { now })
        (1..12).map { async { auth.verifyKid("0000") } }.awaitAll()
        assertEquals(5, disk.throttles.getValue(NativePinKind.Kid).failed)
        assertEquals(60_000L, auth.lockoutRemaining(NativePinKind.Kid))
        assertTrue(auth.verifyAdmin("9876"))
        now += 59_999
        assertFalse(auth.verifyKid("1234"))
        now++
        assertFalse(auth.verifyKid("0000"))
        assertEquals(6, disk.throttles.getValue(NativePinKind.Kid).failed)
        assertEquals(120_000L, auth.lockoutRemaining(NativePinKind.Kid))
        repeat(4) { now += auth.lockoutRemaining(NativePinKind.Kid); assertFalse(auth.verifyKid("0000")) }
        assertEquals(900_000L, auth.lockoutRemaining(NativePinKind.Kid))
        now += 900_000L
        assertTrue(auth.verifyKid("1234"))
        assertNull(disk.throttles[NativePinKind.Kid])
        assertFalse(auth.verifyKid("9876"))
    }

    @Test fun bothLockoutsIgnoreWallClockChangesAndSurviveProcessAndBootChanges() = runBlocking {
        for (kind in NativePinKind.entries) {
            val disk = MemoryPins()
            var wall = 1_000_000L
            var elapsed = 100_000L
            var boot = 1
            fun auth() = NativePinRepository(disk, { disk.admin?.pinHash }, { elapsed }, { wall }, { 300_000L }, boot = { boot })
            val first = auth()
            repeat(if (kind == NativePinKind.Admin) 6 else 5) {
                if (kind == NativePinKind.Admin) first.verifyAdmin("0000") else first.verifyKid("0000")
            }
            val delay = first.lockoutRemaining(kind)
            wall += 86_400_000L
            elapsed += 10_000L
            assertEquals(delay - 10_000L, auth().lockoutRemaining(kind))
            wall = 0L
            assertEquals(delay - 10_000L, auth().lockoutRemaining(kind))
            boot++
            elapsed = 500_000L
            val rebooted = auth()
            assertEquals(delay - 10_000L, rebooted.lockoutRemaining(kind))
            elapsed += delay - 10_000L
            assertEquals(0L, rebooted.lockoutRemaining(kind))
        }
    }

    @Test fun sessionExpiresOnInactivityOrVerifierChangeAndNoSessionOnFailedWrite() = runBlocking {
        val disk = MemoryPins()
        var now = 0L
        var nativeVerifier = disk.admin!!.pinHash
        val auth = NativePinRepository(disk, { nativeVerifier }, { now }, { now }, { 60_000L })
        assertTrue(auth.verifyAdmin("9876"))
        now = 59_999
        assertTrue(auth.adminSessionActive())
        // A grant from a PIN prompt is not renewed by activity until the Admin panel promotes it.
        auth.touchAdminSession()
        now += 2
        assertFalse(auth.adminSessionActive())
        now = 0
        assertTrue(auth.verifyAdmin("9876"))
        auth.allowRenewal()
        now = 59_999
        auth.touchAdminSession()
        now += 59_999
        assertTrue(auth.adminSessionActive())
        now++
        assertFalse(auth.adminSessionActive())
        assertTrue(auth.verifyAdmin("9876"))
        nativeVerifier = "changed"
        assertFalse(auth.adminSessionActive())
        nativeVerifier = disk.admin!!.pinHash
        disk.failWrite = true
        try { auth.verifyAdmin("9876"); fail("Persistence failure must fail closed") } catch (expected: IOException) { }
        assertFalse(auth.adminSessionActive())
    }

    @Test fun kidChangesNeedNativeSessionAndRejectAdminCollision() = runBlocking {
        val disk = MemoryPins()
        val auth = repository(disk)
        try { auth.setKidPin("4321"); fail("Admin required") } catch (expected: AdminAuthRequired) { }
        assertTrue(auth.verifyAdmin("9876"))
        try { auth.setKidPin("9876"); fail("PIN collision") } catch (expected: IllegalArgumentException) { }
        try { auth.setKidPin("12"); fail("Four digits required") } catch (expected: IllegalArgumentException) { }
        auth.setKidPin("4321")
        assertFalse(auth.verifyKid("1234"))
        assertTrue(auth.verifyKid("4321"))
        auth.removeKidPin()
        assertFalse(auth.verifyKid("4321"))
    }

    @Test fun adminSetupChangeClearAndRecoveryStayNativeAndJournalled() = runBlocking {
        val disk = MemoryPins().apply { admin = null }
        var gate: String? = null
        var gateWorks = true
        val auth = NativePinRepository(disk, { gate }, { 0L }, { 0L }, { 300_000L }) { value -> gateWorks.also { if (it) gate = value } }
        try { auth.setupAdmin("1234", "Pet?", "Rex"); fail("Kid PIN collision") } catch (expected: IllegalArgumentException) { }
        auth.setupAdmin("2468", "Pet?", "  Rex   the Dog ")
        assertEquals(disk.admin!!.pinHash, gate)
        assertNull(disk.pending)
        assertTrue(auth.adminSessionActive())
        auth.clearAdminSession()
        try { auth.setupAdmin("1357", "Pet?", "Rex"); fail("Replacing Admin needs a session") } catch (expected: AdminAuthRequired) { }
        assertFalse(auth.verifyAdminAnswer("rex"))
        assertTrue(auth.verifyAdminAnswer("REX THE\tdog"))
        auth.changeAdminPin("1357")
        assertEquals(disk.admin!!.pinHash, gate)
        assertEquals("Pet?", disk.admin!!.question)
        auth.clearAdminSession()
        assertFalse(auth.verifyAdmin("2468"))
        assertTrue(auth.verifyAdmin("1357"))
        gateWorks = false
        try { auth.changeAdminPin("9999"); fail("Gate refusal") } catch (expected: AdminPinNotSaved) { }
        assertNull(disk.pending)
        assertTrue(auth.verifyAdmin("1357"))
        gateWorks = true
        auth.clearAdmin()
        assertNull(disk.admin)
        assertNull(gate)
    }

    @Test fun interruptedChangeFinishesFromJournalAndDriftedGateIsRepaired() = runBlocking {
        val disk = MemoryPins()
        val salt = "000102030405060708090a0b0c0d0e0f"
        val next = NativeAdminRecord(salt, NativePinCrypto.derive("2468", salt), "Pet?", NativePinCrypto.derive("rex", salt))
        var gate: String? = next.pinHash
        disk.pending = NativeAdminPending(next, disk.admin!!.pinHash)
        val auth = NativePinRepository(disk, { gate }, { 0L }, { 0L }, { 300_000L }) { value -> gate = value; true }
        assertTrue(auth.verifyAdmin("2468"))
        assertEquals(next, disk.admin)
        assertNull(disk.pending)
        // A gate that missed the mirror (empty) is repaired by a correct PIN, as the web did.
        gate = null
        assertTrue(auth.verifyAdmin("2468"))
        assertEquals(next.pinHash, gate)
        // A gate holding some other verifier is repaired from the PanelStore record by a correct PIN or answer.
        gate = "other"
        assertTrue(auth.verifyAdmin("2468"))
        assertEquals(next.pinHash, gate)
        gate = "other"
        assertTrue(auth.verifyAdminAnswer("Rex"))
        assertEquals(next.pinHash, gate)
        // A wrong PIN never touches the gate.
        gate = "other"
        assertFalse(auth.verifyAdmin("1111"))
        assertEquals("other", gate)
    }

    @Test fun correctPinWhoseGateCannotBeRepairedIsNotReportedAsWrong() = runBlocking {
        val disk = MemoryPins()
        val salt = "000102030405060708090a0b0c0d0e0f"
        disk.admin = NativeAdminRecord(salt, NativePinCrypto.derive("2468", salt), "Pet?", NativePinCrypto.derive("rex", salt))
        val auth = NativePinRepository(disk, { "other" }, { 0L }, { 0L }, { 300_000L }) { false }
        try { auth.verifyAdmin("2468"); fail("Gate repair failure must be its own error") } catch (expected: AdminPinNotSaved) { }
        assertFalse(auth.adminSessionActive())
        assertEquals(0, disk.throttles[NativePinKind.Admin]?.failed ?: 0)
    }

    private fun repository(disk: MemoryPins, now: () -> Long = { 0L }) = NativePinRepository(
        disk, { disk.admin?.pinHash }, now, now, { 300_000L })

    private class MemoryPins : NativePinPersistence {
        var admin: NativeAdminRecord? = NativeAdminRecord(null, NativePinCrypto.legacy("9876"), "Pet?", NativePinCrypto.legacy("rex"))
        var pending: NativeAdminPending? = null
        val records = mutableMapOf(
            NativePinKind.Kid to NativePinRecord("000102030405060708090a0b0c0d0e0f", NativePinCrypto.derive("1234", "000102030405060708090a0b0c0d0e0f")),
        )
        val throttles = mutableMapOf<NativePinKind, NativePinThrottle>()
        var failWrite = false
        override suspend fun record(kind: NativePinKind) = if (kind == NativePinKind.Admin) admin?.let { NativePinRecord(it.salt, it.pinHash) } else records[kind]
        override suspend fun admin() = admin
        override suspend fun pending() = pending
        override suspend fun savePending(pending: NativeAdminPending?) { this.pending = pending }
        override suspend fun saveAdmin(record: NativeAdminRecord?) {
            admin = record; pending = null
            if (record == null) throttles.remove(NativePinKind.Admin) else throttles[NativePinKind.Admin] = NativePinThrottle()
        }
        override suspend fun throttle(kind: NativePinKind) = throttles[kind] ?: NativePinThrottle()
        override suspend fun saveThrottle(kind: NativePinKind, throttle: NativePinThrottle?) {
            if (failWrite) throw IOException("disk unavailable")
            if (throttle == null) throttles.remove(kind) else throttles[kind] = throttle
        }
        override suspend fun saveKid(record: NativePinRecord?) { if (record == null) records.remove(NativePinKind.Kid) else records[NativePinKind.Kid] = record }
    }
}
