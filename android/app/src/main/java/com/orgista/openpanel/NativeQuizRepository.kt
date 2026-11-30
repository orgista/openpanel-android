package com.orgista.openpanel

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import kotlin.random.Random

/** The native and rollback web UI share the same session and earned-time records. */
class NativeQuizRepository(private val store: PanelStore) {
    private val mutex = Mutex()

    suspend fun sets(): List<NativeQuizSet> = sets(store.snapshot())

    /** Like the web's getQuizzes: any invalid set, an extra key or unreadable JSON means no quizzes, never an exception. */
    fun sets(state: PanelState): List<NativeQuizSet> = tolerant(emptyList()) {
        val managed = tolerant(null) { ManagedSettingsFile.acceptedContents()?.let { JSONObject(it) } }
        val array = managed?.optJSONArray("quizzes") ?: JSONArray(state.values[QUIZZES] ?: "[]")
        if (array.length() > 20) emptyList() else (0 until array.length()).map { decodeSet(array.getJSONObject(it)) }
    }

    private inline fun <T> tolerant(fallback: T, block: () -> T): T = try { block() }
        catch (error: org.json.JSONException) { fallback }
        catch (error: IllegalArgumentException) { fallback }
        catch (error: IllegalStateException) { fallback }
        catch (error: ClassCastException) { fallback }

    suspend fun active(): NativeQuizSession? = decodeState(store.snapshot()).active?.takeUnless { it.finished }

    suspend fun start(set: NativeQuizSet): NativeQuizSession = mutex.withLock {
        val previous = store.snapshot()
        require(set in sets(previous)) { "Open the quiz again." }
        val next = NativeQuizRules.start(decodeState(previous), set, false, Random.Default, sessionId())
        persist(previous, next)
        requireNotNull(next.active)
    }

    /** Null when there are no valid quiz sets; the break then waits for a parent. */
    suspend fun resumeBreak(generation: Long): NativeQuizSession? = mutex.withLock {
        val previous = store.snapshot()
        val state = decodeState(previous)
        val active = state.breakActive
        if (active != null && previous.values[BREAK_SESSION] == "$generation:${active.id}") return@withLock active
        val set = sets(previous).firstOrNull() ?: return@withLock null
        val next = NativeQuizRules.start(state, set, true, Random.Default, sessionId())
        val session = requireNotNull(next.breakActive)
        persist(previous, next, extra = mapOf(BREAK_SESSION to "$generation:${session.id}"))
        session
    }

    suspend fun answer(id: String, answer: Int, cap: Int, now: Long, questionIndex: Int): NativeQuizSession = mutex.withLock {
        val previous = store.snapshot()
        val result = NativeQuizRules.answer(decodeState(previous), decodeLedger(previous, now), id, answer, cap, now, questionIndex)
        persist(previous, result.state, result.ledger)
        result.session
    }

    suspend fun abandon() = mutex.withLock {
        val previous = store.snapshot()
        persist(previous, NativeQuizRules.abandon(decodeState(previous), false))
    }

    /** Only a finished assignment or native admin authorization may clear the mandatory break. */
    suspend fun completeBreak(generation: Long, authorizeAdmin: (() -> Unit)? = null) = mutex.withLock {
        val previous = store.snapshot()
        val state = decodeState(previous)
        val active = state.breakActive ?: error("Open the quiz again.")
        check(previous.values[BREAK_SESSION] == "$generation:${active.id}") { "Open the quiz again." }
        if (!active.finished) requireNotNull(authorizeAdmin) { "Admin authorization required" }.invoke()
        val clock = QuizBreakClock.current() ?: error("Quiz clock unavailable")
        check(clock.generation() == generation) { "Quiz assignment changed" }
        // The generation makes a crash between clock completion and cleanup safe on restart.
        clock.complete()
        persist(previous, NativeQuizRules.abandon(state, true), extra = mapOf(BREAK_SESSION to null))
    }

    suspend fun clearDisabledBreak() = mutex.withLock {
        val previous = store.snapshot()
        val state = decodeState(previous)
        if (state.breakActive != null || previous.values[BREAK_SESSION] != null) {
            persist(previous, NativeQuizRules.abandon(state, true), extra = mapOf(BREAK_SESSION to null))
        }
    }

    suspend fun canStart(cap: Int, now: Long): Boolean {
        val state = store.snapshot()
        return NativeQuizRules.canStart(sets(state), cap, decodeLedger(state, now))
    }

    private suspend fun persist(previous: PanelState, state: NativeQuizState, ledger: NativeEarnedTime? = null,
        extra: Map<String, String?> = emptyMap()) {
        val patch = mutableMapOf<String, String?>(STATE to encodeState(state).toString())
        if (ledger != null) patch[EARNED] = JSONObject().put("day", ledger.day).put("minutes", ledger.minutes)
            .put("awardedMinutes", ledger.awardedMinutes).put("claims", JSONArray(ledger.claims)).toString()
        patch.putAll(extra)
        store.updateState(patch) { current ->
            // A competing writer must retry from its newest ledger, never overwrite a reward.
            check(listOf(STATE, EARNED, BREAK_SESSION).all { current.values[it] == previous.values[it] }) { "Quiz state changed" }
        }
    }

    private fun decodeState(state: PanelState): NativeQuizState {
        val value = tolerant(JSONObject()) { JSONObject(state.values[STATE] ?: "{}") }
        return NativeQuizState(value.optInt("wrongStreak", 0).coerceIn(0, 3), value.optBoolean("requirePerfect"),
            value.optJSONObject("active")?.let { tolerant(null) { decodeSession(it) } },
            value.optJSONObject("breakActive")?.let { tolerant(null) { decodeSession(it) } })
    }

    private fun decodeSet(value: JSONObject): NativeQuizSet {
        require(value.keys().asSequence().all { it in setOf("name", "reward", "questions") })
        val questions = value.getJSONArray("questions")
        val set = NativeQuizSet(value.getString("name"), integer(value, "reward"), (0 until questions.length()).map { index ->
            val question = questions.getJSONObject(index)
            require(question.keys().asSequence().all { it in setOf("q", "answers", "correct") })
            val answers = question.getJSONArray("answers")
            NativeQuizQuestion(question.getString("q"), (0 until answers.length()).map { answers.getString(it) }, integer(question, "correct"))
        })
        require(NativeQuizRules.valid(set)) { "Check the questions and answers." }
        return set
    }

    private fun decodeSession(value: JSONObject): NativeQuizSession {
        val set = decodeSet(JSONObject().put("name", value.getString("name")).put("reward", value.get("reward"))
            .put("questions", value.getJSONArray("questions")))
        require(set.questions.size <= 5)
        val array = value.getJSONArray("answers")
        val answers = (0 until array.length()).map { index ->
            val answer = array.getInt(index)
            require(index < set.questions.size && answer in set.questions[index].answers.indices)
            answer
        }
        val earned = if (value.isNull("earnedMinutes")) null else integer(value, "earnedMinutes").also { require(it in 0..60) }
        require(earned == null || answers.size == set.questions.size)
        return NativeQuizSession(value.getString("id"), set.name, set.reward, set.questions, answers,
            value.getBoolean("requiresPerfect"), earned)
    }

    private fun encodeState(state: NativeQuizState): JSONObject = JSONObject()
        .put("wrongStreak", state.wrongStreak).put("requirePerfect", state.requirePerfect).apply {
            state.active?.let { put("active", encodeSession(it)) }
            state.breakActive?.let { put("breakActive", encodeSession(it)) }
        }

    private fun encodeSession(session: NativeQuizSession): JSONObject = JSONObject().put("id", session.id)
        .put("name", session.name).put("reward", session.reward).put("requiresPerfect", session.requiresPerfect)
        .put("earnedMinutes", session.earnedMinutes ?: JSONObject.NULL).put("answers", JSONArray(session.answers))
        .put("questions", JSONArray(session.questions.map { question -> JSONObject().put("q", question.q)
            .put("answers", JSONArray(question.answers)).put("correct", question.correct) }))

    private fun decodeLedger(state: PanelState, now: Long): NativeEarnedTime {
        val empty = NativeEarnedTime.empty(now)
        return try {
            val value = JSONObject(state.values[EARNED] ?: return empty)
            val day = value.getString("day")
            val minutes = integer(value, "minutes")
            val awarded = integer(value, "awardedMinutes")
            val claims = value.getJSONArray("claims")
            if (day != empty.day || minutes < 0 || awarded < minutes) empty
            else NativeEarnedTime(day, minutes, awarded, (0 until claims.length()).map { claims.getString(it) })
        } catch (_: org.json.JSONException) { empty }
        catch (_: IllegalArgumentException) { empty }
    }

    private fun integer(value: JSONObject, key: String): Int {
        val number = value.get(key)
        require(number is Number && number.toDouble().isFinite() && number.toDouble() == number.toInt().toDouble())
        return number.toInt()
    }

    private fun sessionId(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    companion object {
        private const val QUIZZES = "openpanel.quizzes.v1"
        private const val STATE = "openpanel.quiz-state.v1"
        private const val EARNED = "openpanel.earned-time.v1"
        private const val BREAK_SESSION = "openpanel.quiz-break-session.v1"
    }
}
