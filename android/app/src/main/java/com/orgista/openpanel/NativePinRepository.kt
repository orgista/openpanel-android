package com.orgista.openpanel

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class NativePinKind { Admin, Kid }
data class NativePinRecord(val salt: String?, val pinHash: String)
data class NativePinThrottle(val failed: Int = 0, val lockedUntil: Long = 0,
    val clockFloor: Long = 0, val elapsedAt: Long = -1, val boot: Int = -1)
/** The web's admin record: the PIN and the recovery answer share one salt. */
data class NativeAdminRecord(val salt: String?, val pinHash: String, val question: String, val answerHash: String)
/** Journal of a credential change, written before the native verifier (same format as the web's pending record). */
data class NativeAdminPending(val record: NativeAdminRecord?, val previous: String?)

interface NativePinPersistence {
    suspend fun record(kind: NativePinKind): NativePinRecord?
    suspend fun throttle(kind: NativePinKind): NativePinThrottle
    suspend fun saveThrottle(kind: NativePinKind, throttle: NativePinThrottle?)
    suspend fun saveKid(record: NativePinRecord?)
    suspend fun admin(): NativeAdminRecord?
    suspend fun pending(): NativeAdminPending?
    suspend fun savePending(pending: NativeAdminPending?)
    /** Saves the record, resets its throttle and clears the journal in one write. */
    suspend fun saveAdmin(record: NativeAdminRecord?)
}

class AdminPinNotSaved : java.io.IOException("Could not save the PIN on this device.")

/** Verification and its durable attempt budget are serialized, including across native screens. */
class NativePinRepository constructor(
    private val persistence: NativePinPersistence,
    private val nativeVerifier: () -> String?,
    private val elapsed: () -> Long,
    private val now: () -> Long,
    private val timeoutMs: () -> Long,
    private val boot: () -> Int = { 0 },
    /** Writes the kiosk gate's verifier (null clears it); false when it was not saved. */
    private val saveVerifier: (String?) -> Boolean = { false },
) {
    constructor(
        store: PanelStore,
        nativeVerifier: () -> String?,
        saveVerifier: (String?) -> Boolean,
        elapsed: () -> Long = { SystemClock.elapsedRealtime() },
        now: () -> Long = { System.currentTimeMillis() },
        timeoutMs: () -> Long = { inactivityTimeout(store.state.value) },
        boot: () -> Int = { 0 },
    ) : this(PanelPinPersistence(store), nativeVerifier, elapsed, now, timeoutMs, boot, saveVerifier)

    private val mutex = Mutex()
    /** Only a grant promoted by the open Admin panel is renewed by activity; others lapse on the timeout. */
    private data class AdminSession(val verifier: String, val lastActivity: Long, val renewable: Boolean = false)
    @Volatile private var session: AdminSession? = null

    fun adminSessionActive(): Boolean {
        val current = session ?: return false
        val age = elapsed() - current.lastActivity
        val valid = age >= 0 && age < timeoutMs() &&
            BridgeAccessPolicy.constantTimeEquals(current.verifier, nativeVerifier())
        if (!valid) session = null
        return valid
    }

    fun touchAdminSession() {
        if (adminSessionActive() && session?.renewable == true) session = session?.copy(lastActivity = elapsed())
    }

    fun allowRenewal() {
        if (adminSessionActive()) session = session?.copy(renewable = true, lastActivity = elapsed())
    }

    fun clearAdminSession() { session = null }

    suspend fun lockoutRemaining(kind: NativePinKind): Long = mutex.withLock {
        val throttle = advanceThrottle(persistence.throttle(kind))
        if (throttle.lockedUntil > 0) persistence.saveThrottle(kind, throttle)
        (throttle.lockedUntil - throttle.clockFloor).coerceAtLeast(0)
    }

    private fun advanceThrottle(throttle: NativePinThrottle): NativePinThrottle {
        val monotonic = elapsed()
        val currentBoot = boot()
        // A reboot keeps the last persisted floor; wall-clock edits never spend the remaining lockout.
        val time = if (throttle.elapsedAt < 0) now().coerceAtLeast(throttle.clockFloor)
            else throttle.clockFloor + if (throttle.boot == currentBoot) (monotonic - throttle.elapsedAt).coerceAtLeast(0) else 0
        return throttle.copy(clockFloor = time, elapsedAt = monotonic, boot = currentBoot)
    }

    suspend fun verifyAdmin(pin: String): Boolean = mutex.withLock {
        session = null
        recoverPending()
        val admin = persistence.admin()
        if (admin == null) {
            val verifier = nativeVerifier()?.takeIf { it.isNotEmpty() } ?: return@withLock false
            val record = NativePinRecord(null, verifier)
            if (!verify(NativePinKind.Admin, record) { NativePinCrypto.matches(record, pin) }) return@withLock false
            if (!BridgeAccessPolicy.constantTimeEquals(verifier, nativeVerifier())) return@withLock false
            session = AdminSession(verifier, elapsed())
            return@withLock true
        }
        val record = NativePinRecord(admin.salt, admin.pinHash)
        if (!verify(NativePinKind.Admin, record) { NativePinCrypto.matches(record, pin) }) return@withLock false
        repairGate(admin.pinHash)
        var verifier = admin.pinHash
        if (admin.salt.isNullOrEmpty()) {
            // Upgrade a legacy verifier like the web; a refusal only postpones it.
            val salt = NativePinCrypto.salt()
            val upgraded = admin.copy(salt = salt, pinHash = withContext(Dispatchers.Default) { NativePinCrypto.derive(pin, salt) })
            if (BridgeAccessPolicy.constantTimeEquals(admin.pinHash, nativeVerifier()) && commit(upgraded)) verifier = upgraded.pinHash
        }
        // A partially saved credential must never authenticate against a different native gate.
        if (!BridgeAccessPolicy.constantTimeEquals(verifier, nativeVerifier())) throw AdminPinNotSaved()
        session = AdminSession(verifier, elapsed())
        true
    }

    /** The recovery answer shares the Admin attempt budget, as on the web. */
    suspend fun verifyAdminAnswer(answer: String): Boolean = mutex.withLock {
        session = null
        recoverPending()
        val admin = persistence.admin() ?: return@withLock false
        val normalized = normalizeAnswer(answer)
        var legacyMatch = false
        val ok = verify(NativePinKind.Admin, NativePinRecord(admin.salt, admin.pinHash)) {
            if (admin.salt.isNullOrEmpty()) BridgeAccessPolicy.constantTimeEquals(admin.answerHash, NativePinCrypto.legacy(normalized))
            else BridgeAccessPolicy.constantTimeEquals(admin.answerHash, NativePinCrypto.derive(normalized, admin.salt)) ||
                BridgeAccessPolicy.constantTimeEquals(admin.answerHash, NativePinCrypto.legacy(normalized)).also { legacyMatch = it }
        }
        if (!ok) return@withLock false
        if (legacyMatch && !admin.salt.isNullOrEmpty()) {
            persistence.saveAdmin(admin.copy(answerHash = withContext(Dispatchers.Default) { NativePinCrypto.derive(normalized, admin.salt) }))
        }
        repairGate(admin.pinHash)
        if (!BridgeAccessPolicy.constantTimeEquals(admin.pinHash, nativeVerifier())) throw AdminPinNotSaved()
        session = AdminSession(admin.pinHash, elapsed())
        true
    }

    /**
     * The kiosk gate can drift from the PanelStore record (an interrupted mirror, a rollback). A correct PIN or
     * recovery answer for the record proves Admin, so the gate is brought back to the record; failure to save is
     * reported as AdminPinNotSaved, never as a wrong PIN.
     */
    private fun repairGate(recordHash: String) {
        if (!BridgeAccessPolicy.constantTimeEquals(recordHash, nativeVerifier()) && !saveVerifier(recordHash)) throw AdminPinNotSaved()
    }

    suspend fun verifyKid(pin: String): Boolean = mutex.withLock {
        val record = persistence.record(NativePinKind.Kid) ?: return@withLock false
        verify(NativePinKind.Kid, record) { !record.salt.isNullOrEmpty() && NativePinCrypto.matches(record, pin) }
    }

    /** First setup needs an empty gate; replacing an existing Admin needs a native session. */
    suspend fun setupAdmin(pin: String, question: String, answer: String, renewable: Boolean = false) = mutex.withLock {
        recoverPending()
        requireAdmin(adminSessionActive() || persistence.admin() == null && nativeVerifier().isNullOrEmpty())
        require(pin.matches(Regex("[0-9]{4}"))) { "Use four digits." }
        require(normalizeAnswer(answer).length >= 2) { "Enter a recovery answer." }
        rejectKidCollision(pin)
        val record = withContext(Dispatchers.Default) {
            val salt = NativePinCrypto.salt()
            NativeAdminRecord(salt, NativePinCrypto.derive(pin, salt), question.take(200), NativePinCrypto.derive(normalizeAnswer(answer), salt))
        }
        if (!commit(record)) throw AdminPinNotSaved()
        session = AdminSession(record.pinHash, elapsed(), renewable || session?.renewable == true)
    }

    /** Changes the PIN after a PIN or recovery-answer grant; the question and answer stay. */
    suspend fun changeAdminPin(pin: String) = mutex.withLock {
        requireAdmin(adminSessionActive())
        require(pin.matches(Regex("[0-9]{4}"))) { "Use four digits." }
        val admin = requireNotNull(persistence.admin()) { "Admin is not set up." }
        rejectKidCollision(pin)
        val salt = admin.salt ?: NativePinCrypto.salt()
        val record = admin.copy(salt = salt, pinHash = withContext(Dispatchers.Default) { NativePinCrypto.derive(pin, salt) })
        requireAdmin(adminSessionActive())
        if (!commit(record)) throw AdminPinNotSaved()
        session = AdminSession(record.pinHash, elapsed(), session?.renewable == true)
    }

    suspend fun clearAdmin() = mutex.withLock {
        requireAdmin(adminSessionActive())
        if (!commit(null)) throw AdminPinNotSaved()
        session = null
    }

    private suspend fun rejectKidCollision(pin: String) {
        val kid = persistence.record(NativePinKind.Kid)
        require(kid == null || !withContext(Dispatchers.Default) { NativePinCrypto.matches(kid, pin) }) {
            "Use a different PIN from the kid PIN."
        }
    }

    /** Journal, then the kiosk gate, then the record; recoverPending finishes or drops an interrupted change. */
    private suspend fun commit(record: NativeAdminRecord?): Boolean {
        persistence.savePending(NativeAdminPending(record, nativeVerifier()))
        if (!saveVerifier(record?.pinHash)) {
            persistence.savePending(null)
            return false
        }
        persistence.saveAdmin(record)
        return true
    }

    suspend fun recoverPendingChange() = mutex.withLock { recoverPending() }

    private suspend fun recoverPending() {
        val pending = persistence.pending() ?: return
        val gate = nativeVerifier().orEmpty()
        if (BridgeAccessPolicy.constantTimeEquals(gate, pending.record?.pinHash.orEmpty())) persistence.saveAdmin(pending.record)
        else persistence.savePending(null)
    }

    private suspend fun verify(kind: NativePinKind, record: NativePinRecord, check: () -> Boolean): Boolean {
        val throttle = advanceThrottle(persistence.throttle(kind))
        val time = throttle.clockFloor
        if (throttle.lockedUntil > time) { persistence.saveThrottle(kind, throttle); return false }
        val matches = withContext(Dispatchers.Default) {
            try { (kind == NativePinKind.Admin || !record.salt.isNullOrEmpty()) && check() }
            catch (error: java.security.GeneralSecurityException) { false }
            catch (error: IllegalArgumentException) { false }
        }
        if (matches) {
            persistence.saveThrottle(kind, if (kind == NativePinKind.Kid) null else NativePinThrottle())
            return true
        }
        val failed = (throttle.failed.toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val free = if (kind == NativePinKind.Admin) 5 else 4
        val delay = when {
            failed <= free -> 0L
            else -> ((if (kind == NativePinKind.Kid) 60_000L else 30_000L) shl
                (failed - free - 1).coerceAtMost(5)).coerceAtMost(900_000L)
        }
        persistence.saveThrottle(kind, throttle.copy(failed = failed, lockedUntil = if (delay > 0) time + delay else 0))
        return false
    }

    suspend fun setKidPin(pin: String) = mutex.withLock {
        requireAdmin(adminSessionActive())
        require(pin.matches(Regex("[0-9]{4}"))) { "Use four digits." }
        val admin = persistence.record(NativePinKind.Admin)
        require(admin == null || !withContext(Dispatchers.Default) { NativePinCrypto.matches(admin, pin) }) {
            "Use a different PIN from Admin."
        }
        val record = withContext(Dispatchers.Default) {
            val salt = NativePinCrypto.salt()
            NativePinRecord(salt, NativePinCrypto.derive(pin, salt))
        }
        requireAdmin(adminSessionActive())
        persistence.saveKid(record)
    }

    suspend fun removeKidPin() = mutex.withLock {
        requireAdmin(adminSessionActive())
        persistence.saveKid(null)
    }

    companion object {
        // Matches JavaScript's trim(), toLowerCase() and \s, which include Unicode spaces.
        private val spaces = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
        fun normalizeAnswer(answer: String) = answer.replace(spaces, " ").trim().lowercase()

        private fun inactivityTimeout(state: PanelState): Long {
            val local = parse(state.values["openpanel.adminSettings.v1"]).optDouble("inactivityTimeoutMinutes", 8.0)
            val managed = parse(ManagedSettingsFile.acceptedContents()).optJSONObject("kiosk")
            val minutes = managed?.optDouble("screenSaverMinutes", local) ?: local
            return (if (minutes.isFinite()) kotlin.math.floor(minutes + .5).toLong().coerceIn(1, 60) else 8L) * 60_000
        }
    }
}

object NativePinCrypto {
    private const val ITERATIONS = 210_000
    fun salt(): String = hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
    fun legacy(pin: String): String = hex(MessageDigest.getInstance("SHA-256").digest(pin.toByteArray(Charsets.UTF_8)))
    fun isLegacyVerifier(verifier: String?): Boolean {
        if (verifier == null || !verifier.matches(Regex("[0-9a-f]{64}"))) return false
        val expected = verifier.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256")
        return (0..9999).any { pin ->
            MessageDigest.isEqual(expected, digest.digest(pin.toString().padStart(4, '0').toByteArray(Charsets.UTF_8)))
        }
    }

    fun matches(record: NativePinRecord, pin: String): Boolean = try {
        val actual = if (record.salt.isNullOrEmpty()) legacy(pin) else derive(pin, record.salt)
        BridgeAccessPolicy.constantTimeEquals(record.pinHash, actual)
    } catch (error: java.security.GeneralSecurityException) { false }
    catch (error: IllegalArgumentException) { false }

    fun derive(pin: String, salt: String): String {
        require(salt.length == 32 && salt.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
        val bytes = salt.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val spec = PBEKeySpec(pin.toCharArray(), bytes, ITERATIONS, 256)
        return try {
            try { hex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded) }
            catch (error: java.security.NoSuchAlgorithmException) { hex(deriveLegacyAndroid(pin, bytes)) }
        } finally { spec.clearPassword() }
    }

    // Android 7 does not provide PBKDF2WithHmacSHA256, but does provide HmacSHA256.
    private fun deriveLegacyAndroid(pin: String, salt: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pin.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        var block = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val result = block.copyOf()
        repeat(ITERATIONS - 1) {
            block = mac.doFinal(block)
            result.indices.forEach { index -> result[index] = (result[index].toInt() xor block[index].toInt()).toByte() }
        }
        block.fill(0)
        return result
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
}

private class PanelPinPersistence(private val store: PanelStore) : NativePinPersistence {
    private companion object {
        const val ADMIN = "openpanel.admin.v1"
        const val PENDING = "openpanel.admin.pending.v1"
    }
    private fun recordKey(kind: NativePinKind) = if (kind == NativePinKind.Admin) "openpanel.admin.v1" else "openpanel.kid-pin.v1"
    private fun throttleKey(kind: NativePinKind) = if (kind == NativePinKind.Admin) "openpanel.admin.throttle.v1" else "openpanel.kid-pin.throttle.v1"
    override suspend fun record(kind: NativePinKind): NativePinRecord? {
        val value = store.snapshot().values[recordKey(kind)] ?: return null
        val record = parse(value)
        val hash = record.optString("pinHash")
        return NativePinRecord(record.takeUnless { it.isNull("salt") }?.optString("salt")?.ifEmpty { null }, hash)
    }
    override suspend fun throttle(kind: NativePinKind): NativePinThrottle {
        val record = parse(store.snapshot().values[throttleKey(kind)])
        return NativePinThrottle(record.optInt("failed").coerceAtLeast(0), record.optLong("lockedUntil"),
            record.optLong("clockFloor"), record.optLong("elapsedAt", -1), record.optInt("boot", -1))
    }
    override suspend fun saveThrottle(kind: NativePinKind, throttle: NativePinThrottle?) {
        store.updateState(mapOf(throttleKey(kind) to throttle?.let {
            JSONObject().put("failed", it.failed).put("lockedUntil", it.lockedUntil)
                .put("clockFloor", it.clockFloor).put("elapsedAt", it.elapsedAt).put("boot", it.boot).toString()
        })) {}
    }
    override suspend fun admin(): NativeAdminRecord? = adminRecord(store.snapshot().values[ADMIN]?.let(::parse))
    override suspend fun pending(): NativeAdminPending? {
        val raw = store.snapshot().values[PENDING] ?: return null
        val value = parse(raw)
        return NativeAdminPending(adminRecord(value.optJSONObject("record")), value.optString("previous").ifEmpty { null })
    }
    override suspend fun savePending(pending: NativeAdminPending?) {
        store.updateState(mapOf(PENDING to pending?.let {
            JSONObject().put("record", it.record?.let(::encode) ?: JSONObject.NULL).put("previous", it.previous ?: JSONObject.NULL).toString()
        })) {}
    }
    override suspend fun saveAdmin(record: NativeAdminRecord?) {
        store.updateState(mapOf(ADMIN to record?.let { encode(it).toString() }, PENDING to null,
            "openpanel.admin.throttle.v1" to record?.let { JSONObject().put("failed", 0).put("lockedUntil", 0).toString() })) {}
    }
    private fun adminRecord(value: JSONObject?): NativeAdminRecord? {
        val hash = value?.optString("pinHash").orEmpty()
        if (value == null || hash.isEmpty()) return null
        return NativeAdminRecord(value.takeUnless { it.isNull("salt") }?.optString("salt")?.ifEmpty { null }, hash, value.optString("question"), value.optString("answerHash"))
    }
    private fun encode(record: NativeAdminRecord) = JSONObject().put("salt", record.salt ?: JSONObject.NULL)
        .put("pinHash", record.pinHash).put("question", record.question).put("answerHash", record.answerHash)
    override suspend fun saveKid(record: NativePinRecord?) {
        store.updateState(mapOf("openpanel.kid-pin.v1" to record?.let {
            JSONObject().put("salt", it.salt).put("pinHash", it.pinHash).toString()
        }, "openpanel.kid-pin.throttle.v1" to null)) {}
    }
}

private fun parse(value: String?): JSONObject = try { JSONObject(value ?: "{}") }
catch (error: org.json.JSONException) { JSONObject() }
