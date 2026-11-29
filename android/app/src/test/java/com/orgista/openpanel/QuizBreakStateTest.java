package com.orgista.openpanel;

import org.junit.Test;
import static org.junit.Assert.*;

public class QuizBreakStateTest {
    private QuizBreakState clock(long used) {
        QuizBreakState clock = new QuizBreakState(used, 100_000, 0, true, true, 7);
        clock.startLive(100_000, 10_000);
        return clock;
    }

    @Test public void restoredUsageCannotArmABreakUntilTheWebConfiguresIt() {
        QuizBreakState clock = clock(60_000);
        assertFalse(clock.pending);
        assertEquals(-1, clock.remaining());
        clock.configure(60_000);
        assertTrue(clock.pending);
        assertEquals(0, clock.remaining());
        clock.configure(0);
        assertFalse(clock.pending);
        assertEquals(-1, clock.remaining());
    }

    @Test public void stalledLiveSamplesCountAtMostTwoTicks() {
        QuizBreakState clock = clock(0);
        clock.configure(60_000);
        clock.sample(7_300_000, 7_210_000, false, true, false, 0);
        assertEquals(10_000, clock.used);
        assertFalse(clock.pending);
    }

    @Test public void liveUsageFollowsElapsedTimeAcrossForwardAndBackwardWallChanges() {
        QuizBreakState clock = clock(0);
        clock.configure(60_000);
        clock.sample(3_700_000, 15_000, true, true, true, 0);
        clock.sample(90_000, 20_000, true, true, true, 0);
        clock.sample(95_000, 25_000, true, true, true, 0);
        assertEquals(15_000, clock.used);
    }

    @Test public void startupReplayIsUncappedButNeverOlderThanADayOrAfterNow() {
        QuizBreakState clock = clock(0);
        clock.replay(160_000, 0);
        assertEquals(60_000, clock.used);
        assertEquals(13_600_000, QuizBreakDecisions.replayFrom(1, 100_000_000));
        assertEquals(99_000_000, QuizBreakDecisions.replayFrom(99_000_000, 100_000_000));
        assertEquals(100_000_000, QuizBreakDecisions.replayFrom(101_000_000, 100_000_000));
    }

    @Test public void midnightAndLongSleepClearPendingAndChangeTheAssignmentGeneration() {
        QuizBreakState midnight = clock(60_000);
        midnight.configure(60_000);
        midnight.sample(110_000, 20_000, true, true, true, 110_000);
        assertFalse(midnight.pending);
        assertEquals(0, midnight.used);
        assertEquals(8, midnight.generation);

        QuizBreakState sleep = clock(60_000);
        sleep.configure(60_000);
        sleep.sample(100_000, 10_000, false, true, false, 0);
        sleep.sample(400_000, 310_000, false, true, false, 0);
        assertFalse(sleep.pending);
        assertEquals(0, sleep.used);
        assertEquals(8, sleep.generation);
        sleep.sample(500_000, 410_000, false, true, false, 0);
        assertEquals(8, sleep.generation);
    }

    @Test public void foregroundOpenPanelDoesNotAccrueDuringReplay() {
        QuizBreakState clock = clock(0);
        clock.away = false;
        clock.replay(160_000, 0);
        assertEquals(0, clock.used);
    }
    @Test public void disabledLivePlayDoesNotCountTowardTheNextArmedInterval() {
        QuizBreakState clock = clock(60_000);
        clock.configure(0);
        clock.sample(110_000, 20_000, true, true, true, 0);
        clock.configure(60_000);
        assertEquals(60_000, clock.remaining());
    }
    @Test public void truncatingReplayDiscardsStaleScreenStateAndOldDailyUsage() {
        QuizBreakState clock = clock(60_000);
        clock.truncateReplay(13_600_000, 10_000_000);
        assertFalse(clock.inUse);
        clock.replay(100_000_000, 96_000_000);
        assertEquals(0, clock.used);
    }
}
