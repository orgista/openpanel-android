package com.orgista.openpanel

import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONException
import org.json.JSONObject

data class SessionLimits(
    val weekdayMinutes: Long = 0,
    val weekendMinutes: Long = 0,
    val earnedCapMinutes: Long = 60,
    val downtimeEnabled: Boolean = false,
    val start: Int = 1200,
    val end: Int = 420,
    val quizBreakMinutes: Long = 0,
)

data class SessionUsage(
    val day: String = "",
    val usedMs: Long = 0,
    val extraMs: Long = 0,
    val overrideUntil: Long = 0,
    val ended: Boolean = false,
    val now: Long = 0,
    val monotonic: Long? = null,
    val boot: Int? = null,
    val observing: Boolean = false,
    val warned: Boolean = false,
    val awaySession: Long? = null,
    val awaySeen: Long = 0,
)

data class SessionEarned(val day: String = "", val minutes: Long = 0)

data class SessionTimeStatus(val reason: String?, val unlockAt: Long, val remainingMs: Long? = null)

data class UsageSample(
    val wall: Long,
    val monotonic: Long,
    val boot: Int,
    val observing: Boolean,
    val foregroundSince: Long = 0,
    val awayMs: Long = 0,
    val awaySession: Long? = null,
)

data class TimeGuardConfig(
    val budgetMs: Long,
    val downtimeAt: Long,
    val refreshAt: Long,
    val quizIntervalMs: Long,
)

object SessionTime {
    private val validQuizBreakMinutes = setOf(20L, 30L, 45L, 60L)

    fun localDay(now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val day = Calendar.getInstance(zone).apply { timeInMillis = now }
        return "${day.get(Calendar.YEAR)}-${day.get(Calendar.MONTH)}-${day.get(Calendar.DAY_OF_MONTH)}"
    }

    fun initialUsage(now: Long, zone: TimeZone = TimeZone.getDefault()): SessionUsage =
        SessionUsage(day = localDay(now, zone), now = now)

    fun advanceUsage(
        usage: SessionUsage,
        sample: UsageSample,
        zone: TimeZone = TimeZone.getDefault(),
    ): SessionUsage {
        val elapsed = if (usage.boot == sample.boot && usage.monotonic != null) {
            maxOf(0L, sample.monotonic - usage.monotonic)
        } else 0L
        // Persisted high-water clock survives reboot even if wall time rolled back.
        val now = maxOf(sample.wall, usage.now + elapsed)
        val midnight = Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val changedDay = localDay(now, zone) != usage.day
        val next = if (changedDay) initialUsage(now, zone) else usage
        val foregroundElapsed = maxOf(0L, sample.monotonic - sample.foregroundSince)
        val sinceMidnight = maxOf(0L, now - midnight)
        val counted = if (usage.observing) minOf(elapsed, foregroundElapsed, sinceMidnight) else 0L
        val away = when {
            sample.awaySession == null -> 0L
            sample.awaySession == usage.awaySession -> maxOf(0L, sample.awayMs - usage.awaySeen)
            else -> sample.awayMs
        }
        return next.copy(
            now = now,
            usedMs = next.usedMs + counted + minOf(away, sinceMidnight),
            monotonic = sample.monotonic,
            boot = sample.boot,
            observing = sample.observing,
            awaySession = sample.awaySession,
            awaySeen = sample.awayMs,
        )
    }

    fun status(
        limits: SessionLimits,
        usage: SessionUsage,
        earned: SessionEarned,
        now: Long,
        liveUsedMs: Long = 0,
        zone: TimeZone = TimeZone.getDefault(),
    ): SessionTimeStatus {
        val day = Calendar.getInstance(zone).apply { timeInMillis = now }
        val key = "${day.get(Calendar.YEAR)}-${day.get(Calendar.MONTH)}-${day.get(Calendar.DAY_OF_MONTH)}"
        val today = usage.day == key
        val weekend = day.get(Calendar.DAY_OF_WEEK) in setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        val budget = if (weekend) limits.weekendMinutes else limits.weekdayMinutes
        val award = if (earned.day == key) minOf(earned.minutes, limits.earnedCapMinutes) else 0L
        val remaining = (budget + award) * 60_000L +
            (if (today) usage.extraMs - usage.usedMs - liveUsedMs else 0L)
        val remainingMs = if (budget == 0L) null else maxOf(0L, remaining)
        if (today && usage.ended) return SessionTimeStatus(null, now, remainingMs)
        val minute = day.get(Calendar.HOUR_OF_DAY) * 60 + day.get(Calendar.MINUTE)
        val downtime = limits.downtimeEnabled && limits.start != limits.end &&
            (if (limits.start < limits.end) minute in limits.start until limits.end else minute >= limits.start || minute < limits.end) &&
            (!today || now >= usage.overrideUntil)
        val exhausted = budget > 0L && remaining <= 0L
        val reason = if (downtime) "downtime" else if (exhausted) "limit" else null
        val midnight = (day.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val end = (day.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, limits.end / 60)
            set(Calendar.MINUTE, limits.end % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }
        var unlockAt = if (downtime) end.timeInMillis else midnight.timeInMillis
        if (downtime && exhausted) unlockAt = maxOf(unlockAt, midnight.timeInMillis)
        if (reason != null && exhausted && limits.downtimeEnabled && limits.start > limits.end) {
            unlockAt = (midnight.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, limits.end / 60)
                set(Calendar.MINUTE, limits.end % 60)
            }.timeInMillis
        }
        return SessionTimeStatus(reason, unlockAt, remainingMs)
    }

    fun locked(
        limits: SessionLimits,
        usage: SessionUsage,
        earned: SessionEarned,
        now: Long,
        liveUsedMs: Long = 0,
        zone: TimeZone = TimeZone.getDefault(),
    ): Boolean = status(limits, usage, earned, now, liveUsedMs, zone).reason != null

    fun nextDowntimeAt(
        limits: SessionLimits,
        usage: SessionUsage,
        zone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val today = usage.day == localDay(usage.now, zone)
        if (!limits.downtimeEnabled || (today && usage.ended) || limits.start == limits.end) return -1L
        val inDowntime = status(
            limits.copy(weekdayMinutes = 0, weekendMinutes = 0),
            usage.copy(overrideUntil = 0),
            SessionEarned(),
            usage.now,
            zone = zone,
        ).reason == "downtime"
        if (inDowntime) return maxOf(usage.now, if (today) usage.overrideUntil else 0L)
        val next = Calendar.getInstance(zone).apply {
            timeInMillis = usage.now
            set(Calendar.HOUR_OF_DAY, limits.start / 60)
            set(Calendar.MINUTE, limits.start % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= usage.now) add(Calendar.DAY_OF_YEAR, 1)
        }
        return next.timeInMillis
    }

    fun grantExtraTime(
        usage: SessionUsage,
        limits: SessionLimits,
        earned: SessionEarned = SessionEarned(),
        zone: TimeZone = TimeZone.getDefault(),
    ): SessionUsage {
        val day = Calendar.getInstance(zone).apply { timeInMillis = usage.now }
        val dayKey = localDay(usage.now, zone)
        val base = if (usage.day == dayKey) usage else initialUsage(usage.now, zone)
        val weekend = day.get(Calendar.DAY_OF_WEEK) in setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        val budget = if (weekend) limits.weekendMinutes else limits.weekdayMinutes
        val award = if (earned.day == dayKey) minOf(earned.minutes, limits.earnedCapMinutes) else 0L
        val extra = maxOf(base.extraMs, base.usedMs - (budget + award) * 60_000L) + 15 * 60_000L
        return base.copy(extraMs = extra, overrideUntil = base.now + 15 * 60_000L, warned = false)
    }

    fun endForToday(
        usage: SessionUsage,
        now: Long = usage.now,
        zone: TimeZone = TimeZone.getDefault(),
    ): SessionUsage {
        val base = if (usage.day == localDay(now, zone)) usage else initialUsage(now, zone)
        return base.copy(now = maxOf(base.now, now), ended = true)
    }

    fun quizBreakInterval(minutes: Long, quizCount: Int): Long =
        if (quizCount > 0 && minutes in validQuizBreakMinutes) minutes * 60_000L else 0L

    fun timeGuardConfig(
        limits: SessionLimits,
        usage: SessionUsage,
        earned: SessionEarned,
        quizCount: Int,
        zone: TimeZone = TimeZone.getDefault(),
    ): TimeGuardConfig {
        val currentStatus = status(limits, usage, earned, usage.now, zone = zone)
        val dayKey = localDay(usage.now, zone)
        val endedToday = usage.day == dayKey && usage.ended
        val nextMidnight = Calendar.getInstance(zone).apply {
            timeInMillis = usage.now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val budgetMs = if (currentStatus.remainingMs != null && !endedToday) currentStatus.remainingMs else -1L
        val downtimeAt = nextDowntimeAt(limits, usage, zone)
        // The guard must revisit day-scoped grants even when today's parent override disabled every lock.
        val refreshAt = if (limits.weekdayMinutes > 0 || limits.weekendMinutes > 0 || limits.downtimeEnabled) nextMidnight else -1L
        return TimeGuardConfig(budgetMs, downtimeAt, refreshAt, quizBreakInterval(limits.quizBreakMinutes, quizCount))
    }

    fun guardWallDeadline(target: Long, now: Long, wall: Long): Long =
        if (target > 0) wall + maxOf(0L, target - now) else -1L

    fun shouldWarnFiveMinutes(usage: SessionUsage, status: SessionTimeStatus, leadMs: Long = 0): Boolean =
        !usage.warned && status.remainingMs != null && status.remainingMs in 1..300_000L + leadMs

    fun availableLabel(
        unlockAt: Long,
        now: Long,
        zone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val unlock = Calendar.getInstance(zone).apply { timeInMillis = unlockAt }
        val today = Calendar.getInstance(zone).apply { timeInMillis = now }
        val sameDay = unlock.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            unlock.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        val format = DateFormat.getTimeInstance(DateFormat.SHORT, locale).apply { timeZone = zone }
        val time = format.format(Date(unlockAt))
        if (sameDay) return "Available $time"
        return if (unlock.get(Calendar.HOUR_OF_DAY) == 0 && unlock.get(Calendar.MINUTE) == 0) {
            "Available tomorrow"
        } else "Available tomorrow $time"
    }

    fun decodeLimits(json: JSONObject): SessionLimits = SessionLimits(
        weekdayMinutes = json.optLong("weekdayMinutes", 0L),
        weekendMinutes = json.optLong("weekendMinutes", 0L),
        earnedCapMinutes = json.optLong("earnedCapMinutes", 60L),
        downtimeEnabled = json.optBoolean("downtimeEnabled", false),
        start = minuteOfDay(json.optString("start", "20:00"), 1200),
        end = minuteOfDay(json.optString("end", "07:00"), 420),
        quizBreakMinutes = json.optLong("quizBreakMinutes", 0L),
    )

    fun decodeUsage(raw: String?, fallbackNow: Long, zone: TimeZone = TimeZone.getDefault()): SessionUsage {
        val json = parseJson(raw)
        val day = json.optString("day")
        if (day.isEmpty()) return initialUsage(fallbackNow, zone)
        return SessionUsage(
            day = day,
            usedMs = json.optLong("usedMs", 0L),
            extraMs = json.optLong("extraMs", 0L),
            overrideUntil = json.optLong("downtimeOverrideUntil", 0L),
            ended = json.optBoolean("endedForDay", false),
            now = json.optLong("now", fallbackNow),
            monotonic = if (json.has("monotonic") && !json.isNull("monotonic")) json.optLong("monotonic") else null,
            boot = if (json.has("boot") && !json.isNull("boot")) json.optInt("boot") else null,
            observing = json.optBoolean("observing", false),
            warned = json.optBoolean("warned", false),
            awaySession = if (json.has("awaySession") && !json.isNull("awaySession")) json.optLong("awaySession") else null,
            awaySeen = json.optLong("awaySeen", 0L),
        )
    }

    fun encodeUsage(usage: SessionUsage): String = JSONObject()
        .put("day", usage.day)
        .put("usedMs", usage.usedMs)
        .put("now", usage.now)
        .put("monotonic", usage.monotonic ?: JSONObject.NULL)
        .put("boot", usage.boot ?: JSONObject.NULL)
        .put("observing", usage.observing)
        .put("extraMs", usage.extraMs)
        .put("downtimeOverrideUntil", usage.overrideUntil)
        .put("endedForDay", usage.ended)
        .put("warned", usage.warned)
        .apply {
            if (usage.awaySession != null) {
                put("awaySession", usage.awaySession)
                put("awaySeen", usage.awaySeen)
            }
        }
        .toString()

    fun decodeEarned(raw: String?, now: Long, zone: TimeZone = TimeZone.getDefault()): NativeEarnedTime {
        val dayKey = localDay(now, zone)
        val empty = NativeEarnedTime(dayKey, 0, 0, emptyList())
        if (raw.isNullOrEmpty()) return empty
        return try {
            val json = JSONObject(raw)
            val day = json.optString("day")
            val minutes = json.get("minutes")
            val awarded = json.get("awardedMinutes")
            if (minutes !is Number || awarded !is Number || minutes.toDouble() != minutes.toInt().toDouble() ||
                awarded.toDouble() != awarded.toInt().toDouble()) return empty
            val claimsArray = json.getJSONArray("claims")
            val claims = (0 until claimsArray.length()).map { index ->
                val value = claimsArray.get(index)
                if (value !is String) return empty
                value
            }
            if (day == dayKey && minutes.toInt() >= 0 && awarded.toInt() >= minutes.toInt()) {
                NativeEarnedTime(day, minutes.toInt(), awarded.toInt(), claims)
            } else empty
        } catch (_: JSONException) {
            empty
        }
    }

    private fun minuteOfDay(value: String, fallback: Int): Int {
        val parts = value.split(':')
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: return fallback
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: return fallback
        return hour * 60 + minute
    }

    private fun parseJson(raw: String?): JSONObject = try {
        raw?.let { JSONObject(it) } ?: JSONObject()
    } catch (_: JSONException) {
        JSONObject()
    }
}

data class SleepConfig(
    val touchUi: Boolean,
    val isTelevision: Boolean,
    val kidPinConfigured: Boolean,
    val lockScreenEnabled: Boolean = true,
    val inactivityTimeoutMinutes: Int = 8,
)

object SessionSleep {
    const val TIME_OVERRIDE_MS: Long = 60_000L

    fun tabletLockUi(config: SleepConfig): Boolean =
        config.touchUi || (config.isTelevision && config.kidPinConfigured)

    fun sleepAllowed(config: SleepConfig): Boolean {
        val lockUi = tabletLockUi(config)
        if (config.isTelevision && !lockUi) return false
        if (lockUi && !config.lockScreenEnabled) return false
        return true
    }

    fun startupSleeping(config: SleepConfig, started: Boolean): Boolean = !started && initialSleeping(config)

    fun initialSleeping(config: SleepConfig): Boolean =
        config.kidPinConfigured && sleepAllowed(config)

    fun inactivityTimeoutMs(minutes: Int): Long =
        minutes.coerceIn(1, 60) * 60_000L

    fun shouldSleepForInactivity(
        config: SleepConfig,
        inactiveMs: Long,
        timeLocked: Boolean,
        onboarding: Boolean,
        playingMedia: Boolean = false,
        activityPaused: Boolean = false,
    ): Boolean {
        if (!sleepAllowed(config) || activityPaused || playingMedia || onboarding) return false
        if (timeLocked && !config.kidPinConfigured) return false
        return inactiveMs >= inactivityTimeoutMs(config.inactivityTimeoutMinutes)
    }

    fun shouldSleepOnScreenOff(
        config: SleepConfig,
        timeLocked: Boolean,
        onboarding: Boolean,
        playingMedia: Boolean = false,
    ): Boolean {
        if (!tabletLockUi(config) || !sleepAllowed(config) || onboarding) return false
        if (playingMedia && !config.kidPinConfigured) return false
        if (timeLocked && !config.kidPinConfigured) return false
        return true
    }

    fun effectiveLockScreenEnabled(adminSettings: JSONObject, managed: JSONObject?): Boolean {
        val local = adminSettings.optBoolean("lockScreenEnabled", true)
        val managedTablet = NativeManagedPreferences.tablet(managed)
        return if (managedTablet.has("lockScreenEnabled")) managedTablet.optBoolean("lockScreenEnabled", local) else local
    }

    fun effectiveInactivityMinutes(adminSettings: JSONObject, managed: JSONObject?): Int {
        val local = adminSettings.optDouble("inactivityTimeoutMinutes", 8.0)
        val managedMinutes = managed?.optJSONObject("kiosk")?.optDouble("screenSaverMinutes", local) ?: local
        return if (managedMinutes.isFinite()) kotlin.math.floor(managedMinutes + 0.5).toInt().coerceIn(1, 60) else 8
    }
}
