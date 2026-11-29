package com.orgista.openpanel

import java.util.Calendar
import kotlin.random.Random

data class NativeQuizQuestion(val q: String, val answers: List<String>, val correct: Int)
data class NativeQuizSet(val name: String, val reward: Int, val questions: List<NativeQuizQuestion>)
data class NativeQuizSession(
    val id: String, val name: String, val reward: Int, val questions: List<NativeQuizQuestion>,
    val answers: List<Int> = emptyList(), val requiresPerfect: Boolean = false, val earnedMinutes: Int? = null,
) { val finished: Boolean get() = earnedMinutes != null }
data class NativeQuizState(
    val wrongStreak: Int = 0, val requirePerfect: Boolean = false,
    val active: NativeQuizSession? = null, val breakActive: NativeQuizSession? = null,
)
data class NativeEarnedTime(val day: String, val minutes: Int, val awardedMinutes: Int, val claims: List<String>) {
    companion object {
        fun day(now: Long): String = Calendar.getInstance().apply { timeInMillis = now }.let {
            "${it.get(Calendar.YEAR)}-${it.get(Calendar.MONTH)}-${it.get(Calendar.DAY_OF_MONTH)}"
        }
        fun empty(now: Long) = NativeEarnedTime(day(now), 0, 0, emptyList())
    }
}
data class NativeQuizAnswer(val state: NativeQuizState, val ledger: NativeEarnedTime, val session: NativeQuizSession)

/** Pure equivalents of quizzes.ts and the quiz award branch of timeLimits.ts. */
object NativeQuizRules {
    fun valid(set: NativeQuizSet): Boolean = set.name.isNotBlank() && set.name.length <= 80 && set.reward in 1..60 &&
        set.questions.size in 1..50 && set.questions.all { question ->
            question.q.isNotBlank() && question.q.length <= 500 && question.answers.size in 2..4 &&
                question.answers.all { it.isNotBlank() && it.length <= 200 } && question.correct in question.answers.indices
        }

    fun start(state: NativeQuizState, set: NativeQuizSet, breakMode: Boolean, random: Random, id: String): NativeQuizState {
        require(valid(set)) { "Check the questions and answers." }
        var next = abandon(state, false)
        if (breakMode) next = abandon(next, true)
        val questions = set.questions.shuffled(random).take(5).map { question ->
            val order = question.answers.indices.shuffled(random)
            question.copy(answers = order.map { question.answers[it] }, correct = order.indexOf(question.correct))
        }
        val session = NativeQuizSession(id, set.name, set.reward, questions, requiresPerfect = next.requirePerfect)
        return if (breakMode) next.copy(breakActive = session) else next.copy(active = session)
    }

    fun answer(state: NativeQuizState, earned: NativeEarnedTime, id: String, answer: Int, cap: Int, now: Long, questionIndex: Int): NativeQuizAnswer {
        val breakMode = state.breakActive?.id == id
        val session = (if (breakMode) state.breakActive else state.active)?.takeIf { it.id == id }
            ?: throw IllegalStateException("Open the quiz again.")
        val ledger = if (earned.day == NativeEarnedTime.day(now)) earned else NativeEarnedTime.empty(now)
        if (session.finished || questionIndex != session.answers.size || answer !in session.questions[questionIndex].answers.indices)
            return NativeQuizAnswer(state, ledger, session)
        val answers = session.answers + answer
        var streak = if (answer == session.questions[questionIndex].correct) 0 else minOf(3, state.wrongStreak + 1)
        var perfectRequired = state.requirePerfect || streak >= 3
        var award: Int? = null
        var nextLedger = ledger
        if (answers.size == session.questions.size) {
            val perfect = answers.indices.all { answers[it] == session.questions[it].correct }
            if (session.requiresPerfect) { perfectRequired = false; streak = 0 }
            val claim = "quiz:${session.name}"
            award = if ((!session.requiresPerfect || perfect) && cap in 0..1440 && claim !in ledger.claims)
                minOf(session.reward, maxOf(0, cap - ledger.awardedMinutes)) else 0
            if (award > 0) nextLedger = ledger.copy(minutes = ledger.minutes + award,
                awardedMinutes = ledger.awardedMinutes + award, claims = ledger.claims + claim)
        }
        val nextSession = session.copy(answers = answers, earnedMinutes = award)
        val nextState = state.copy(wrongStreak = streak, requirePerfect = perfectRequired,
            active = if (breakMode) state.active else nextSession, breakActive = if (breakMode) nextSession else state.breakActive)
        return NativeQuizAnswer(nextState, nextLedger, nextSession)
    }

    fun canStart(sets: List<NativeQuizSet>, cap: Int, ledger: NativeEarnedTime) = sets.isNotEmpty() && ledger.awardedMinutes < cap

    fun abandon(state: NativeQuizState, breakMode: Boolean): NativeQuizState {
        val session = (if (breakMode) state.breakActive else state.active) ?: return state
        val reset = session.requiresPerfect && !session.finished
        return state.copy(wrongStreak = if (reset) 0 else state.wrongStreak,
            requirePerfect = if (reset) false else state.requirePerfect,
            active = if (breakMode) state.active else null, breakActive = if (breakMode) null else state.breakActive)
    }
}
