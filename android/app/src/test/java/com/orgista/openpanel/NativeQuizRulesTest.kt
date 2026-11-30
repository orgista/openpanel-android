package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import kotlin.random.Random

class NativeQuizRulesTest {
    private val now = Calendar.getInstance().apply { set(2026, 10, 24, 12, 0, 0) }.timeInMillis
    private val set = NativeQuizSet("Numbers", 15, List(5) { NativeQuizQuestion("$it + 0?", listOf("$it", "Other"), 0) })
    private fun start(state: NativeQuizState = NativeQuizState(), quiz: NativeQuizSet = set, breakMode: Boolean = false) =
        NativeQuizRules.start(state, quiz, breakMode, Random(1), "session")
    private fun finish(state: NativeQuizState, ledger: NativeEarnedTime = NativeEarnedTime.empty(now), wrong: Boolean = false, cap: Int = 60): NativeQuizAnswer {
        var result = NativeQuizAnswer(state, ledger, state.active ?: state.breakActive!!)
        repeat(result.session.questions.size) { index ->
            val correct = result.session.questions[index].correct
            result = NativeQuizRules.answer(result.state, result.ledger, result.session.id,
                if (wrong) 1 - correct else correct, cap, now, index)
        }
        return result
    }
    @Test fun rewardsTryingOnlyAfterEveryAnswerAndOncePerNameAndDay() {
        val state = start()
        val partial = NativeQuizRules.answer(state, NativeEarnedTime.empty(now), "session", 0, 60, now, 0)
        assertEquals(0, partial.ledger.minutes)
        val done = finish(state, wrong = true)
        assertEquals(15, done.session.earnedMinutes)
        assertEquals(15, done.ledger.minutes)
        val again = finish(start(done.state), done.ledger)
        assertEquals(0, again.session.earnedMinutes)
        assertEquals(15, again.ledger.awardedMinutes)
        assertEquals(15, finish(start(), done.ledger.copy(day = "old")).session.earnedMinutes)
    }
    @Test fun nextSetMustBePerfectAfterThreeConsecutiveWrongAndThenResets() {
        val first = finish(start(), wrong = true)
        assertTrue(first.state.requirePerfect)
        val next = start(first.state, set.copy(name = "Second"))
        assertTrue(next.active!!.requiresPerfect)
        val failed = finish(next, first.ledger, wrong = true)
        assertEquals(0, failed.session.earnedMinutes)
        assertFalse(failed.state.requirePerfect)
        assertEquals(0, failed.state.wrongStreak)
        val perfect = finish(start(first.state, set.copy(name = "Third")), first.ledger)
        assertEquals(15, perfect.session.earnedMinutes)
        assertFalse(perfect.state.requirePerfect)
    }
    @Test fun staleEventsAndInvalidAnswersDoNotAdvance() {
        val first = NativeQuizRules.answer(start(), NativeEarnedTime.empty(now), "session", 0, 60, now, 0)
        val stale = NativeQuizRules.answer(first.state, first.ledger, "session", 0, 60, now, 0)
        assertEquals(1, stale.session.answers.size)
        assertEquals(1, NativeQuizRules.answer(stale.state, stale.ledger, "session", 9, 60, now, 1).session.answers.size)
    }
    @Test fun capAndSpentClaimsRemainSpentAfterRemovalAndBreakCompletesRegardlessOfScore() {
        val done = finish(start(breakMode = true), wrong = true, cap = 10)
        assertEquals(10, done.session.earnedMinutes)
        assertTrue(done.session.finished)
        val removed = done.ledger.copy(minutes = 0)
        assertEquals(0, finish(start(quiz = set.copy(name = "Other")), removed, cap = 10).session.earnedMinutes)
        assertFalse(NativeQuizRules.canStart(listOf(set), 10, removed))
        assertTrue(finish(start(breakMode = true), cap = 0).session.finished)
    }
    @Test fun shuffleRemapsAnswersAndLimitsQuestionCountWithoutChangingSource() {
        val session = start(quiz = set.copy(questions = set.questions + set.questions)).active!!
        assertEquals(5, session.questions.size)
        session.questions.forEach { assertEquals(it.q.substringBefore(' '), it.answers[it.correct]) }
        assertEquals(listOf("0", "Other"), set.questions.first().answers)
    }
    @Test fun abandonConsumesPerfectRequirementAndVoluntaryQuizPreservesBreak() {
        val state = start(NativeQuizState(wrongStreak = 3, requirePerfect = true), breakMode = true)
        val voluntary = start(state)
        assertEquals(state.breakActive, voluntary.breakActive)
        val abandoned = NativeQuizRules.abandon(state, true)
        assertNull(abandoned.breakActive)
        assertFalse(abandoned.requirePerfect)
        assertEquals(0, abandoned.wrongStreak)
    }
}
