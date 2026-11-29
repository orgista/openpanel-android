package com.orgista.openpanel

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class NativeTimeStatusTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private fun at(day: Int, hour: Int) = Calendar.getInstance(zone).apply {
        clear(); set(2026, Calendar.NOVEMBER, day, hour, 0)
    }.timeInMillis

    @Test fun exhaustedDailyTimeWaitsThroughOvernightDowntime() {
        val status = SessionTime.status(SessionLimits(30, 30, downtimeEnabled = true),
            SessionUsage("2026-10-26", 30 * 60_000L), SessionEarned(), at(26, 21), zone = zone)
        assertEquals("downtime", status.reason)
        assertEquals(at(27, 7), status.unlockAt)
    }

    @Test fun dailyLimitWithoutDowntimeResetsAtMidnight() {
        val status = SessionTime.status(SessionLimits(30, 30), SessionUsage("2026-10-26", 30 * 60_000L),
            SessionEarned(), at(26, 15), zone = zone)
        assertEquals("limit", status.reason)
        assertEquals(at(27, 0), status.unlockAt)
    }

    @Test fun earnedTimeAndAdminOverrideKeepExistingRules() {
        val limits = SessionLimits(30, 30, downtimeEnabled = true)
        assertNull(SessionTime.status(limits, SessionUsage("2026-10-26", 30 * 60_000L),
            SessionEarned("2026-10-26", 5), at(26, 15), zone = zone).reason)
        assertNull(SessionTime.status(limits, SessionUsage("2026-10-26", 30 * 60_000L, ended = true),
            SessionEarned(), at(26, 21), zone = zone).reason)
    }
}
