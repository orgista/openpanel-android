package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class SessionTimeTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private val noon = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()
    private val usage = SessionUsage("2026-10-26", usedMs = 60_000)
    private fun locked(limits: SessionLimits, state: SessionUsage = usage, earned: SessionEarned = SessionEarned(), now: Long = noon, live: Long = 0) =
        SessionTime.locked(limits, state, earned, now, live, zone)

    @Test fun dailyBudgetEarnedCapExtraTimeAndLiveClock() {
        val limits = SessionLimits(weekdayMinutes = 1, weekendMinutes = 5)
        assertTrue(locked(limits))
        assertFalse(locked(limits, earned = SessionEarned(usage.day, 1)))
        assertTrue(locked(limits.copy(earnedCapMinutes = 0), earned = SessionEarned(usage.day, 1)))
        assertFalse(locked(limits, usage.copy(extraMs = 60_000)))
        assertTrue(locked(limits, usage.copy(usedMs = 30_000), live = 30_000))
        assertFalse(locked(SessionLimits()))
    }
    @Test fun midnightResetsUsageAndExpiresEarnedAndWeekendChangesBudget() {
        assertFalse(locked(SessionLimits(weekdayMinutes = 1), usage.copy(day = "old", ended = true)))
        assertTrue(locked(SessionLimits(weekdayMinutes = 1), earned = SessionEarned("old", 10)))
        assertFalse(locked(SessionLimits(weekdayMinutes = 1, weekendMinutes = 2),
            usage.copy(day = "2026-10-28"), now = Instant.parse("2026-11-28T12:00:00Z").toEpochMilli()))
    }
    @Test fun downtimeBoundariesOverridesAndEndedDayMatchWeb() {
        val limits = SessionLimits(downtimeEnabled = true)
        val start = Instant.parse("2026-11-26T20:00:00Z").toEpochMilli()
        assertTrue(locked(limits, now = start))
        assertFalse(locked(limits, now = Instant.parse("2026-11-26T07:00:00Z").toEpochMilli()))
        assertFalse(locked(limits, usage.copy(overrideUntil = start + 1), now = start))
        assertTrue(locked(limits, usage.copy(overrideUntil = start), now = start))
        assertFalse(locked(limits, usage.copy(ended = true), now = start))
        assertFalse(locked(limits.copy(start = 420, end = 420), now = start))
        assertTrue(locked(limits.copy(start = 600, end = 780)))
    }
}
