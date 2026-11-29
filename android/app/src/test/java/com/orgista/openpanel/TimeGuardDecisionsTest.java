package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.ZonedDateTime;
import org.junit.Test;

public class TimeGuardDecisionsTest {
    private static long wall(String time) {
        return ZonedDateTime.parse(time).toInstant().toEpochMilli();
    }

    @Test
    public void elapsedTicksAccumulateToTheBudget() {
        // Pure elapsed-time maths: the wall clock plays no part here. Calendar rollover is
        // decided on the UI side (timeLimits.calendar.test.ts).
        long used = 59 * 60_000;
        long tick = 100_000;
        for (int i = 0; i < 12; i++) {
            used += TimeGuardController.awayTimeIncrement(tick + 5_000, tick, true);
            tick += 5_000;
        }
        assertEquals(60 * 60_000, used);
        assertFalse(TimeGuardController.isBudgetSpent(60 * 60_000, used - 1, 0));
        assertTrue(TimeGuardController.isBudgetSpent(60 * 60_000, used, 0));
        assertTrue(TimeGuardController.isBudgetSpent(60 * 60_000, used + 1, 0));
    }

    @Test
    public void budgetUsesOnlyTimeSinceItWasArmed() {
        assertFalse(TimeGuardController.isBudgetSpent(-1, 100_000, 0));
        assertTrue(TimeGuardController.isBudgetSpent(0, 100_000, 100_000));
        assertFalse(TimeGuardController.isBudgetSpent(60_000, 159_999, 100_000));
        assertTrue(TimeGuardController.isBudgetSpent(60_000, 160_000, 100_000));
    }

    @Test
    public void wallClockJumpsDoNotChangeElapsedBudgetCounting() {
        long elapsed = 100_000;
        long used = 0;
        long bedtime = wall("2026-11-19T20:00:00-06:00[America/Chicago]");
        long[] wallTimes = {
            wall("2026-11-18T23:59:55-06:00[America/Chicago]"),
            wall("2026-11-20T12:00:00-06:00[America/Chicago]"),
            wall("2026-11-17T12:00:00-06:00[America/Chicago]")
        };
        for (int i = 0; i < wallTimes.length; i++) {
            used += TimeGuardController.awayTimeIncrement(elapsed + 5_000, elapsed, true);
            elapsed += 5_000;
            assertEquals(i == 1, TimeGuardController.isDowntimeDue(wallTimes[i], bedtime));
            assertEquals(i == 2, TimeGuardController.isBudgetSpent(15_000, used, 0));
        }
        assertEquals(15_000, used);
    }

    @Test
    public void countsOnlyUnlockedScreenTimeAndCapsLongTickGaps() {
        assertEquals(0, TimeGuardController.awayTimeIncrement(105_000, 100_000, false));
        assertEquals(0, TimeGuardController.awayTimeIncrement(100_000, 100_000, true));
        assertEquals(5_000, TimeGuardController.awayTimeIncrement(105_000, 100_000, true));
        assertEquals(10_000, TimeGuardController.awayTimeIncrement(110_000, 100_000, true));
        assertEquals(10_000, TimeGuardController.awayTimeIncrement(200_000, 100_000, true));
    }

    @Test
    public void overnightDowntimeDeadlineRemainsDueAfterMidnight() {
        long bedtime = wall("2026-11-18T20:00:00-06:00[America/Chicago]");
        assertFalse(TimeGuardController.isDowntimeDue(bedtime - 1, bedtime));
        assertTrue(TimeGuardController.isDowntimeDue(bedtime, bedtime));
        assertTrue(TimeGuardController.isDowntimeDue(
                wall("2026-11-19T00:00:00-06:00[America/Chicago]"), bedtime));
        // The UI clears/re-arms the absolute deadline when the recurring window ends.
        assertFalse(TimeGuardController.isDowntimeDue(
                wall("2026-11-19T07:00:00-06:00[America/Chicago]"), -1));
    }

    @Test
    public void downtimeFollowsWallClockForwardAndBack() {
        long bedtime = wall("2026-11-18T20:00:00-06:00[America/Chicago]");
        assertTrue(TimeGuardController.isDowntimeDue(bedtime + 3_600_000, bedtime));
        assertFalse(TimeGuardController.isDowntimeDue(bedtime - 3_600_000, bedtime));
        assertFalse(TimeGuardController.isDowntimeDue(bedtime, 0));
    }

    @Test
    public void foregroundServiceIsWantedOnlyForAnArmedGuard() {
        assertFalse(TimeGuardService.shouldRun(-1, -1));
        assertFalse(TimeGuardService.shouldRun(-1, 0));
        assertTrue(TimeGuardService.shouldRun(0, -1));
        assertTrue(TimeGuardService.shouldRun(60_000, -1));
        assertTrue(TimeGuardService.shouldRun(-1, 1));
        assertTrue(TimeGuardService.shouldRun(60_000, 1));
    }

    @Test
    public void earnedTimeRefreshKeepsTheEarlierDowntimeDeadline() {
        assertEquals(20_000, TimeGuardController.nextGuardWakeAt(20_000, 24_000));
        assertEquals(24_000, TimeGuardController.nextGuardWakeAt(32_000, 24_000));
        assertEquals(24_000, TimeGuardController.nextGuardWakeAt(-1, 24_000));
        assertEquals(20_000, TimeGuardController.nextGuardWakeAt(20_000, -1));
        assertEquals(-1, TimeGuardController.nextGuardWakeAt(-1, -1));
    }

    @Test
    public void refreshIsConsumedOnceWhileDowntimeRemainsDue() {
        long refreshAt = 24_000;
        assertEquals(refreshAt, TimeGuardController.nextGuardRefreshAt(23_999, refreshAt));
        refreshAt = TimeGuardController.nextGuardRefreshAt(24_000, refreshAt);
        assertEquals(-1, refreshAt);
        assertEquals(-1, TimeGuardController.nextGuardRefreshAt(24_001, refreshAt));
        assertFalse(TimeGuardController.isDowntimeDue(24_001, refreshAt));
        assertTrue(TimeGuardController.isDowntimeDue(24_001, 20_000));
        assertEquals(32_000, TimeGuardController.nextGuardWakeAt(32_000, refreshAt));
    }
}
