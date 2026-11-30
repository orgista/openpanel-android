package com.orgista.openpanel

import java.time.Instant
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTimeAccountingTest {
    private val minute = 60_000L
    private val utc = TimeZone.getTimeZone("UTC")
    private val chicago = TimeZone.getTimeZone("America/Chicago")
    private val losAngeles = TimeZone.getTimeZone("America/Los_Angeles")
    private val weekdayWeekendLimits = SessionLimits(weekdayMinutes = 30, weekendMinutes = 60)
    private val downtimeLimits = weekdayWeekendLimits.copy(downtimeEnabled = true, start = 20 * 60, end = 7 * 60)

    private fun at(day: Int, hour: Int = 0, min: Int = 0, zone: TimeZone = utc): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.NOVEMBER, day, hour, min, 0)
        }.timeInMillis

    @Test fun kidPinStartupCannotExposeHomeBeforeTheFirstTick() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val config = SleepConfig(true, false, true, true, 8)
            val state = MutableStateFlow(PanelState())
            val trigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            var started = false
            var sleeping = false
            val seen = mutableListOf<SessionSurface>()
            val gate = SessionGate(state, scope, trigger) {
                GateInputs(onboarding = !it.loaded || !it.imported,
                    sleeping = sleeping || SessionSleep.startupSleeping(config, started))
            }
            val observer = scope.launch { gate.surface.collect { seen.add(it) } }
            kotlinx.coroutines.yield()
            state.value = PanelState(loaded = true, imported = true)
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Sleep, gate.surface.value)
            sleeping = true
            started = true
            trigger.emit(Unit)
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Sleep, gate.surface.value)
            assertFalse(seen.contains(SessionSurface.Home))
            sleeping = false
            trigger.emit(Unit)
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Home, gate.surface.value)
            observer.cancelAndJoin()
        } finally { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun countsOnlyObservedForegroundIntervalsAndResetsAtMidnight() {
        val start = at(10, 23, 59)
        var usage = SessionTime.initialUsage(start, utc).copy(monotonic = 0L, boot = 1, observing = true)
        usage = SessionTime.advanceUsage(usage, UsageSample(start + minute, minute, 1, observing = true), utc)
        assertEquals(0L, usage.usedMs)
        assertEquals(SessionTime.localDay(start + minute, utc), usage.day)

        usage = SessionTime.advanceUsage(usage, UsageSample(start + 2 * minute, 2 * minute, 1, observing = false), utc)
        assertEquals(minute, usage.usedMs)

        usage = SessionTime.advanceUsage(usage, UsageSample(start + 3 * minute, 3 * minute, 1, observing = true), utc)
        assertEquals(minute, usage.usedMs)
    }

    @Test fun pauseForegroundSinceExcludesBackgroundOrSleepGap() {
        val now = at(10, 12)
        val before = SessionTime.initialUsage(now, utc).copy(monotonic = minute, boot = 1, observing = true)
        val resumed = SessionTime.advanceUsage(
            before,
            UsageSample(now + 60 * minute, 61 * minute, 1, observing = true, foregroundSince = 61 * minute),
            utc,
        )
        assertEquals(0L, resumed.usedMs)

        val afterMinute = SessionTime.advanceUsage(
            resumed,
            UsageSample(now + 61 * minute, 62 * minute, 1, observing = true, foregroundSince = 61 * minute),
            utc,
        )
        assertEquals(minute, afterMinute.usedMs)
    }

    @Test fun rollbackAndRebootPreserveHighWaterClockAndUsedTime() {
        val now = at(10, 12)
        val before = SessionTime.initialUsage(now, utc).copy(usedMs = 10 * minute, monotonic = 50 * minute, boot = 1, observing = true)
        val serialized = SessionTime.decodeUsage(SessionTime.encodeUsage(before), now, utc)

        val rolled = SessionTime.advanceUsage(
            serialized,
            UsageSample(now - 3_600_000L, 51 * minute, 1, observing = true),
            utc,
        )
        assertEquals(now + minute, rolled.now)
        assertEquals(11 * minute, rolled.usedMs)

        val rebooted = SessionTime.advanceUsage(
            rolled,
            UsageSample(now - 3_600_000L, minute, 2, observing = true),
            utc,
        )
        assertEquals(rolled.usedMs, rebooted.usedMs)
        assertEquals(rolled.day, rebooted.day)
        assertEquals(rolled.now, rebooted.now)
        assertEquals(2, rebooted.boot)
        assertEquals(minute, rebooted.monotonic)
    }

    @Test fun awayUsageCountsOncePerNativeSessionAndCapsAtMidnight() {
        val now = at(13, 12)
        var usage = SessionTime.initialUsage(now, utc).copy(monotonic = 0L, boot = 1)
        usage = SessionTime.advanceUsage(usage, UsageSample(now, 0L, 1, observing = false, awayMs = 4 * minute, awaySession = 7L), utc)
        assertEquals(4 * minute, usage.usedMs)
        usage = SessionTime.advanceUsage(usage, UsageSample(now, 0L, 1, observing = false, awayMs = 4 * minute, awaySession = 7L), utc)
        assertEquals(4 * minute, usage.usedMs)
        usage = SessionTime.advanceUsage(usage, UsageSample(now, 0L, 1, observing = false, awayMs = 6 * minute, awaySession = 7L), utc)
        assertEquals(6 * minute, usage.usedMs)
        usage = SessionTime.advanceUsage(usage, UsageSample(now, 0L, 1, observing = false, awayMs = minute, awaySession = 8L), utc)
        assertEquals(7 * minute, usage.usedMs)

        val crossing = SessionTime.initialUsage(at(19, 23, 59), utc).copy(
            usedMs = 20 * minute, monotonic = 0L, boot = 1, observing = true, awaySession = 7L, awaySeen = 10 * minute,
        )
        val afterMidnight = SessionTime.advanceUsage(
            crossing,
            UsageSample(at(20, 0, 1), 2 * minute, 1, observing = true, awayMs = 12 * minute, awaySession = 7L),
            utc,
        )
        assertEquals(2 * minute, afterMidnight.usedMs)
        assertEquals(12 * minute, afterMidnight.awaySeen)
        val repeated = SessionTime.advanceUsage(
            afterMidnight,
            UsageSample(at(20, 0, 1), 2 * minute, 1, observing = true, awayMs = 12 * minute, awaySession = 7L),
            utc,
        )
        assertEquals(2 * minute, repeated.usedMs)
    }

    @Test fun midnightClearsOverridesAndHandlesDstAndTimezoneRollover() {
        val springStart = Instant.parse("2026-03-08T00:00:00-06:00").toEpochMilli()
        val springEnd = Instant.parse("2026-03-09T00:00:00-05:00").toEpochMilli()
        val usage = SessionTime.initialUsage(springStart, chicago).copy(
            usedMs = 60 * minute, ended = true, extraMs = 15 * minute, overrideUntil = springEnd + minute, warned = true,
        )
        val next = SessionTime.advanceUsage(usage, UsageSample(springEnd, 0L, 1, observing = false), chicago)
        assertNotEquals(usage.day, next.day)
        assertEquals(0L, next.usedMs)
        assertEquals(0L, next.extraMs)
        assertEquals(0L, next.overrideUntil)
        assertFalse(next.ended)
        assertFalse(next.warned)

        val fallStart = Instant.parse("2026-11-01T01:59:00-05:00").toEpochMilli()
        val fallEnd = Instant.parse("2026-11-01T01:01:00-06:00").toEpochMilli()
        val dstUsage = SessionTime.initialUsage(fallStart, chicago).copy(
            usedMs = 5 * minute, monotonic = 0L, boot = 1, observing = true, ended = true,
        )
        val dstNext = SessionTime.advanceUsage(dstUsage, UsageSample(fallEnd, 2 * minute, 1, observing = true), chicago)
        assertEquals(dstUsage.day, dstNext.day)
        assertEquals(7 * minute, dstNext.usedMs)
        assertTrue(dstNext.ended)

        val tzInstant = Instant.parse("2026-11-21T07:30:00Z").toEpochMilli()
        val laUsage = SessionTime.initialUsage(tzInstant, losAngeles).copy(usedMs = 30 * minute, ended = true, extraMs = 15 * minute)
        val chicagoNext = SessionTime.advanceUsage(laUsage, UsageSample(tzInstant, 0L, 1, observing = false), chicago)
        assertEquals("2026-10-21", chicagoNext.day)
        assertEquals(0L, chicagoNext.usedMs)
        assertFalse(chicagoNext.ended)
        assertEquals(0L, chicagoNext.extraMs)
    }

    @Test fun extraTimeAndEndForTodayAndGuardOptionsMatchWebRules() {
        val now = at(19, 12)
        val overBudget = SessionTime.initialUsage(now, utc).copy(usedMs = 60 * minute, warned = true)
        val granted = SessionTime.grantExtraTime(overBudget, weekdayWeekendLimits, SessionEarned(), utc)
        assertFalse(granted.warned)
        assertEquals(15 * minute, SessionTime.status(weekdayWeekendLimits, granted, SessionEarned(), granted.now, zone = utc).remainingMs)

        val earned = SessionEarned(granted.day, 15)
        val spentWithEarned = SessionTime.initialUsage(now, utc).copy(usedMs = 45 * minute)
        val grantedAfterEarned = SessionTime.grantExtraTime(spentWithEarned, weekdayWeekendLimits, earned, utc)
        assertEquals(15 * minute, SessionTime.status(weekdayWeekendLimits, grantedAfterEarned, earned, now, zone = utc).remainingMs)

        val bedtime = at(19, 20)
        val extendedDowntime = SessionTime.grantExtraTime(SessionTime.initialUsage(bedtime, utc), downtimeLimits, SessionEarned(), utc)
        assertNull(SessionTime.status(downtimeLimits, extendedDowntime, SessionEarned(), bedtime + 15 * minute - 1, zone = utc).reason)
        assertEquals("downtime", SessionTime.status(downtimeLimits, extendedDowntime, SessionEarned(), bedtime + 15 * minute, zone = utc).reason)
        assertEquals(bedtime + 15 * minute, SessionTime.nextDowntimeAt(downtimeLimits, extendedDowntime, utc))

        val ended = SessionTime.endForToday(extendedDowntime, bedtime, utc)
        assertTrue(ended.ended)
        assertEquals(-1L, SessionTime.nextDowntimeAt(downtimeLimits, ended, utc))
        assertNull(SessionTime.status(downtimeLimits, ended, SessionEarned(), bedtime, zone = utc).reason)

        val guard = SessionTime.timeGuardConfig(
            weekdayWeekendLimits.copy(quizBreakMinutes = 30),
            SessionTime.initialUsage(now, utc).copy(usedMs = 20 * minute),
            SessionEarned(SessionTime.localDay(now, utc), 15),
            quizCount = 2,
            zone = utc,
        )
        assertEquals(25 * minute, guard.budgetMs)
        assertEquals(-1L, guard.downtimeAt)
        assertEquals(at(20, 0), guard.refreshAt)
        assertEquals(30 * minute, guard.quizIntervalMs)

        assertEquals(0L, SessionTime.quizBreakInterval(30, 0))
        assertEquals(0L, SessionTime.quizBreakInterval(15, 2))
        assertEquals(20 * minute, SessionTime.quizBreakInterval(20, 1))
    }

    @Test fun earnedMinutesRespectCapAndExpireAtMidnightWithoutChangingTheLedger() {
        val now = at(24, 23, 59)
        val usage = SessionTime.initialUsage(now, utc).copy(usedMs = 30 * minute)
        val earned = SessionEarned(usage.day, 90)
        val limits = weekdayWeekendLimits.copy(earnedCapMinutes = 15)
        assertEquals(15 * minute, SessionTime.status(limits, usage, earned, now, zone = utc).remainingMs)
        val tomorrow = at(25)
        val next = SessionTime.advanceUsage(usage, UsageSample(tomorrow, 0, 1, false), utc)
        assertEquals(30 * minute, SessionTime.status(limits, next, earned, tomorrow, zone = utc).remainingMs)
        assertEquals(90L, earned.minutes)
        assertEquals(0L, SessionTime.status(limits, usage, earned.copy(minutes = 0), now, zone = utc).remainingMs)
    }

    @Test fun midnightGuardRearmsAfterParentOverridesAndClockRollback() {
        val now = at(24, 23, 55)
        val usage = SessionTime.initialUsage(now, utc)
        val midnight = at(25)
        val ended = SessionTime.timeGuardConfig(downtimeLimits, usage.copy(ended = true), SessionEarned(), 0, utc)
        assertEquals(-1L, ended.budgetMs)
        assertEquals(-1L, ended.downtimeAt)
        assertEquals(midnight, ended.refreshAt)
        assertEquals(midnight, SessionTime.timeGuardConfig(weekdayWeekendLimits, usage.copy(extraMs = 15 * minute), SessionEarned(), 0, utc).refreshAt)
        assertEquals(-1L, SessionTime.timeGuardConfig(SessionLimits(), usage, SessionEarned(), 0, utc).refreshAt)
        val wall = now - 60 * minute
        assertEquals(wall + 5 * minute, SessionTime.guardWallDeadline(midnight, now, wall))
        assertEquals(wall, SessionTime.guardWallDeadline(now - minute, now, wall))
        assertEquals(-1L, SessionTime.guardWallDeadline(-1, now, wall))
    }

    @Test fun malformedEarnedRecordsCannotGrantTime() {
        val now = at(24, 12)
        val day = SessionTime.localDay(now, utc)
        val empty = NativeEarnedTime(day, 0, 0, emptyList())
        for (value in listOf("\"15\"", "1.5", "-1", "null")) {
            assertEquals(empty, SessionTime.decodeEarned("""{"day":"$day","minutes":$value,"awardedMinutes":30,"claims":[]}""", now, utc))
            assertEquals(empty, SessionTime.decodeEarned("""{"day":"$day","minutes":0,"awardedMinutes":$value,"claims":[]}""", now, utc))
        }
        assertEquals(empty, SessionTime.decodeEarned("""{"day":"$day","minutes":15,"awardedMinutes":30,"claims":[1]}""", now, utc))
        assertEquals(NativeEarnedTime(day, 15, 30, listOf("quiz:one")),
            SessionTime.decodeEarned("""{"day":"$day","minutes":15,"awardedMinutes":30,"claims":["quiz:one"]}""", now, utc))
    }

    @Test fun fiveMinuteWarningAndAvailableLabelMatchWeb() {
        val now = at(11, 21)
        assertEquals("Available tomorrow", SessionTime.availableLabel(at(12, 0), now, utc, Locale.US))
        assertTrue(SessionTime.availableLabel(at(12, 7), now, utc, Locale.US).startsWith("Available tomorrow 7:00"))
        assertTrue(SessionTime.availableLabel(at(11, 22, 30), now, utc, Locale.US).startsWith("Available 10:30"))

        val usage = SessionTime.initialUsage(now, utc).copy(usedMs = 25 * minute)
        val status = SessionTime.status(weekdayWeekendLimits, usage, SessionEarned(), now, zone = utc)
        assertTrue(SessionTime.shouldWarnFiveMinutes(usage, status))
        assertFalse(SessionTime.shouldWarnFiveMinutes(usage.copy(warned = true), status))
        assertFalse(SessionTime.shouldWarnFiveMinutes(usage, status.copy(remainingMs = 0L)))
        assertFalse(SessionTime.shouldWarnFiveMinutes(usage, status.copy(remainingMs = null)))
    }

    @Test fun usageJsonRoundTripsNullableAndOptionalFields() {
        val raw = SessionTime.initialUsage(at(10, 12), utc)
        val encoded = SessionTime.encodeUsage(raw)
        val decoded = SessionTime.decodeUsage(encoded, 0L, utc)
        assertEquals(raw.day, decoded.day)
        assertNull(decoded.monotonic)
        assertNull(decoded.boot)
        assertNull(decoded.awaySession)

        val populated = raw.copy(
            usedMs = 12_345L, monotonic = 99_000L, boot = 4, observing = true,
            extraMs = 900_000L, overrideUntil = at(10, 12, 15), ended = true, warned = true,
            awaySession = 77L, awaySeen = 4_000L,
        )
        assertEquals(populated, SessionTime.decodeUsage(SessionTime.encodeUsage(populated), 0L, utc))
    }

    @Test fun sleepInactivityScreenOffAndPinWakeRulesMatchWeb() {
        val tabletNoPin = SleepConfig(touchUi = true, isTelevision = false, kidPinConfigured = false, lockScreenEnabled = true, inactivityTimeoutMinutes = 8)
        assertFalse(SessionSleep.initialSleeping(tabletNoPin))
        assertFalse(SessionSleep.shouldSleepForInactivity(tabletNoPin, 7 * minute + 59_999L, timeLocked = false, onboarding = false))
        assertTrue(SessionSleep.shouldSleepForInactivity(tabletNoPin, 8 * minute, timeLocked = false, onboarding = false))
        assertFalse(SessionSleep.shouldSleepForInactivity(tabletNoPin, 10 * minute, timeLocked = true, onboarding = false))
        assertFalse(SessionSleep.shouldSleepForInactivity(tabletNoPin, 10 * minute, timeLocked = false, onboarding = true))
        assertFalse(SessionSleep.shouldSleepForInactivity(tabletNoPin, 10 * minute, timeLocked = false, onboarding = false, playingMedia = true))
        assertFalse(SessionSleep.shouldSleepForInactivity(tabletNoPin, 10 * minute, timeLocked = false, onboarding = false, activityPaused = true))
        assertTrue(SessionSleep.shouldSleepOnScreenOff(tabletNoPin, timeLocked = false, onboarding = false))
        assertFalse(SessionSleep.shouldSleepOnScreenOff(tabletNoPin, timeLocked = true, onboarding = false))
        assertFalse(SessionSleep.shouldSleepOnScreenOff(tabletNoPin, timeLocked = false, onboarding = false, playingMedia = true))

        val tabletLockOff = tabletNoPin.copy(lockScreenEnabled = false)
        assertFalse(SessionSleep.sleepAllowed(tabletLockOff))
        assertFalse(SessionSleep.shouldSleepForInactivity(tabletLockOff, 60 * minute, timeLocked = false, onboarding = false))
        assertFalse(SessionSleep.shouldSleepOnScreenOff(tabletLockOff, timeLocked = false, onboarding = false))

        val tabletKidPin = tabletNoPin.copy(kidPinConfigured = true)
        assertTrue(SessionSleep.initialSleeping(tabletKidPin))
        assertTrue(SessionSleep.shouldSleepForInactivity(tabletKidPin, 8 * minute, timeLocked = true, onboarding = false))
        assertTrue(SessionSleep.shouldSleepOnScreenOff(tabletKidPin, timeLocked = true, onboarding = false, playingMedia = true))

        val tvNoPin = SleepConfig(touchUi = false, isTelevision = true, kidPinConfigured = false)
        assertFalse(SessionSleep.sleepAllowed(tvNoPin))
        assertFalse(SessionSleep.shouldSleepOnScreenOff(tvNoPin, timeLocked = false, onboarding = false))

        val tvKidPin = tvNoPin.copy(kidPinConfigured = true)
        assertTrue(SessionSleep.sleepAllowed(tvKidPin))
        assertTrue(SessionSleep.initialSleeping(tvKidPin))
        assertTrue(SessionSleep.shouldSleepOnScreenOff(tvKidPin, timeLocked = false, onboarding = false))

        val managed = JSONObject("""{"version":2,"lockScreen":{"enabled":false},"kiosk":{"screenSaverMinutes":3}}""")
        assertFalse(SessionSleep.effectiveLockScreenEnabled(JSONObject("""{"lockScreenEnabled":true}"""), managed))
        assertEquals(3, SessionSleep.effectiveInactivityMinutes(JSONObject("""{"inactivityTimeoutMinutes":10}"""), managed))
    }

    @Test fun pausedSampleStopsTheCountAndRebootKeepsItStopped() {
        val now = at(10, 12)
        val running = SessionTime.initialUsage(now, utc).copy(monotonic = 0L, boot = 1, observing = true)
        // Leaving the foreground counts up to the pause and records that nothing is observed any more.
        val paused = SessionTime.advanceUsage(running, UsageSample(now + minute, minute, 1, observing = false), utc)
        assertEquals(minute, paused.usedMs)
        assertFalse(paused.observing)
        val later = SessionTime.advanceUsage(paused, UsageSample(now + 30 * minute, 30 * minute, 1, observing = false), utc)
        assertEquals(minute, later.usedMs)
        // A reboot restarts the monotonic clock; the first sample after it counts nothing and re-bases the clock.
        val rebooted = SessionTime.advanceUsage(later.copy(observing = true), UsageSample(now + 31 * minute, 5_000L, 2, observing = true), utc)
        assertEquals(minute, rebooted.usedMs)
        assertEquals(5_000L, rebooted.monotonic)
        val counted = SessionTime.advanceUsage(rebooted, UsageSample(now + 32 * minute, 65_000L, 2, observing = true), utc)
        assertEquals(2 * minute, counted.usedMs)
    }

    @Test fun sessionGateReactsImmediatelyToTriggerFlow() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(PanelState(loaded = true, imported = true))
            val triggers = MutableSharedFlow<Unit>(replay = 1)
            triggers.tryEmit(Unit)
            var sleeping = true
            val gate = SessionGate(state, scope, triggers) { GateInputs(sleeping = sleeping) }
            val observer = scope.launch { gate.surface.collect() }
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Sleep, gate.surface.value)
            sleeping = false
            triggers.tryEmit(Unit)
            kotlinx.coroutines.yield()
            assertEquals(SessionSurface.Home, gate.surface.value)
            observer.cancelAndJoin()
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }
}
