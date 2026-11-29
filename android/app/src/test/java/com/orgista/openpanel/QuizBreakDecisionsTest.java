package com.orgista.openpanel;

import org.junit.Test;
import static org.junit.Assert.*;

public class QuizBreakDecisionsTest {
    @Test public void countsOnlyOtherAppsWithAnUnlockedScreen() {
        assertEquals(60_000, QuizBreakDecisions.advance(0, 0, 60_000, true, true, 0, 0));
        assertEquals(0, QuizBreakDecisions.advance(0, 0, 60_000, false, true, 0, 0));
        assertEquals(0, QuizBreakDecisions.advance(0, 0, 60_000, true, false, 0, 0));
    }
    @Test public void shortSleepPreservesCountAndFiveMinutesResetsIt() {
        assertEquals(90_000, QuizBreakDecisions.advance(90_000, 100_000, 399_999, false, true, 100_000, 0));
        assertEquals(0, QuizBreakDecisions.advance(90_000, 100_000, 400_000, false, true, 100_000, 0));
    }
    @Test public void midnightKeepsOnlyTheNewDaysTime() {
        assertEquals(10_000, QuizBreakDecisions.advance(90_000, 100_000, 120_000, true, true, 0, 110_000));
        assertEquals(90_000, QuizBreakDecisions.advance(90_000, 100_000, 99_000, true, true, 0, 0));
    }
    @Test public void limitsWinAndOffNeverTriggers() {
        assertFalse(QuizBreakDecisions.due(60_000, 0, false, false));
        assertFalse(QuizBreakDecisions.due(60_000, 60_000, true, false));
        assertFalse(QuizBreakDecisions.due(60_000, 60_000, false, true));
        assertFalse(QuizBreakDecisions.due(59_999, 60_000, false, false));
        assertTrue(QuizBreakDecisions.due(60_000, 60_000, false, false));
    }
    @Test public void recoveredScreenEventsCountOnlyPlayAfterALongSleep() {
        long used = QuizBreakDecisions.advance(900_000, 1_000_000, 1_060_000, true, true, 0, 0);
        used = QuizBreakDecisions.advance(used, 1_060_000, 1_360_000, false, true, 1_060_000, 0);
        assertEquals(0, used);
        used = QuizBreakDecisions.advance(used, 1_360_000, 1_420_000, true, true, 0, 0);
        assertEquals(60_000, used);
        assertFalse(QuizBreakDecisions.due(used, 1_200_000, false, false));
    }
    @Test public void quizOnlyGuardKeepsTheForegroundServiceAlive() {
        assertFalse(TimeGuardService.shouldRun(-1, -1, -1));
        assertTrue(TimeGuardService.shouldRun(-1, -1, 0));
        assertTrue(TimeGuardService.shouldRun(-1, -1, 1_200_000));
    }
    @Test public void aWebArmedIntervalKeepsTheServiceAliveWhileReplayLoads() {
        long loading = QuizBreakDecisions.armedRemaining(60_000, -1);
        assertEquals(60_000, loading);
        assertTrue(TimeGuardService.shouldRun(-1, -1, loading));
        assertEquals(0, QuizBreakDecisions.armedRemaining(60_000, 0));
        assertEquals(-1, QuizBreakDecisions.armedRemaining(0, 0));
        assertFalse(TimeGuardService.shouldRun(-1, -1, QuizBreakDecisions.armedRemaining(0, 0)));
    }
}
