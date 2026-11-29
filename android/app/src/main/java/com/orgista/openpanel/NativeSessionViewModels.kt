package com.orgista.openpanel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NativePinViewModel : ViewModel() {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var admin by mutableStateOf(false)
    private val attempts = Mutex()

    suspend fun verify(runtime: PanelRuntime, kind: NativePinKind, value: String): Boolean = attempts.withLock {
        busy = true
        try {
            val accepted = try { if (kind == NativePinKind.Admin) runtime.pin.verifyAdmin(value) else runtime.pin.verifyKid(value) }
            catch (notSaved: AdminPinNotSaved) {
                error = "PIN accepted, but this device could not update its Admin lock. Try again."
                return@withLock false
            }
            val wait = runtime.pin.lockoutRemaining(kind)
            error = if (accepted) null else if (wait > 0) "Try again in ${(wait + 999) / 1000} s." else "Incorrect PIN."
            accepted
        } finally { busy = false }
    }

    fun reset() { admin = false; error = null }
}

class NativeQuizViewModel : ViewModel() {
    var screen by mutableStateOf(QuizScreenState())
        private set
    private var session: NativeQuizSession? = null
    private var sets = emptyList<NativeQuizSet>()
    private var index = 0
    private var breakMode = false
    private var generation = 0L
    private var opened = false
    private val mutations = Mutex()

    suspend fun open(repository: NativeQuizRepository, isBreak: Boolean, nextGeneration: Long) = mutations.withLock {
        val breakSession = if (isBreak) repository.resumeBreak(nextGeneration) else null
        if (opened && breakMode == isBreak && generation == nextGeneration && (!isBreak || breakSession?.id == session?.id)) return@withLock
        breakMode = isBreak
        generation = nextGeneration
        sets = repository.sets()
        session = if (isBreak) breakSession else repository.active()
        index = session?.let { minOf(it.answers.size, it.questions.lastIndex) } ?: 0
        opened = true
        publish()
    }

    suspend fun choose(repository: NativeQuizRepository, choice: Int) = mutations.withLock {
        session = repository.start(sets.getOrNull(choice) ?: return@withLock); index = 0; publish()
    }

    suspend fun answer(repository: NativeQuizRepository, answer: Int, cap: Int, now: Long): Boolean = mutations.withLock {
        val current = requireNotNull(session)
        session = repository.answer(current.id, answer, cap, now, index)
        publish()
        breakMode && session?.finished == true
    }

    fun next() {
        val current = session ?: return
        if (index < current.answers.size && index < current.questions.lastIndex) { index++; publish() }
    }

    suspend fun close(repository: NativeQuizRepository, runtime: PanelRuntime) = mutations.withLock {
        if (breakMode) repository.completeBreak(generation) { requireAdmin(runtime.pin.adminSessionActive()) }
        else repository.abandon()
        session = null; sets = emptyList(); screen = QuizScreenState(); opened = false
    }

    private fun publish() {
        val current = session
        val question = current?.questions?.getOrNull(index)
        val chosen = current?.answers?.getOrNull(index)
        screen = QuizScreenState(name = current?.name ?: "Quiz", breakMode = breakMode,
            sets = sets.map { QuizSetChoice(it.name, it.reward) }, question = question?.q,
            answers = question?.answers.orEmpty(), questionNumber = index + 1,
            questionCount = current?.questions?.size ?: 0, requiresPerfect = current?.requiresPerfect == true,
            answered = chosen != null, correct = chosen == question?.correct,
            correctAnswer = question?.let { it.answers[it.correct] }.orEmpty(), earnedMinutes = current?.earnedMinutes)
    }
}

data class NativeTimeLockState(val downtime: Boolean, val available: String, val earned: Int, val canQuiz: Boolean)

class NativeTimeLockViewModel : ViewModel() {
    suspend fun read(runtime: PanelRuntime, quizzes: NativeQuizRepository): NativeTimeLockState {
        val state = runtime.store.snapshot()
        val limits = SessionTime.decodeLimits(runtime.effectiveLimits(state))
        val usage = SessionTime.decodeUsage(state.values["openpanel.time-usage.v1"], System.currentTimeMillis())
        val now = maxOf(System.currentTimeMillis(), usage.now)
        val earned = SessionTime.decodeEarned(state.values["openpanel.earned-time.v1"], now)
        val cap = limits.earnedCapMinutes.toInt()
        val status = SessionTime.status(limits, usage, SessionEarned(earned.day, earned.minutes.toLong()), now)
        val available = SessionTime.availableLabel(status.unlockAt, now)
        return NativeTimeLockState(
            downtime = status.reason == "downtime",
            available = available,
            earned = minOf(earned.minutes, cap),
            canQuiz = status.reason != "downtime" && quizzes.canStart(cap, now),
        )
    }
}
