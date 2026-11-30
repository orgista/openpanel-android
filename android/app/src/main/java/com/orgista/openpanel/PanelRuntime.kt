package com.orgista.openpanel

import android.content.Context
import android.os.SystemClock
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

private val Context.panelDataStore by preferencesDataStore(name = "panel_state",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })
private val Context.panelActivityStore by preferencesDataStore(name = "panel_activity",
    corruptionHandler = ReplaceFileCorruptionHandler { PanelStore.corruptActivityPreferences() })

/** Legacy native repositories remain authoritative; no native preference is copied to DataStore. */
data class NativePanelState(
    val managementMode: String,
    val kioskEnabled: Boolean,
    val verifier: String?,
    val verifierEverSet: Boolean,
    val quizDue: Boolean,
    val keyguardDisabled: Boolean = false,
    val volumeLimitEnabled: Boolean = false,
    val volumeLimitPercent: Int = 20,
    val effectiveVolumeLimitPercent: Int = 0,
    val quizGeneration: Long = 0,
    val quizRemainingMs: Long = -1,
)

data class NativePinRequest(val purpose: String, val requestId: String, val question: String? = null, val answer: String? = null) {
    override fun toString() = "NativePinRequest($purpose, $requestId)"
}

class PanelRuntime private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Native onboarding stays available while DataStore cannot be read. */
    fun onboardingBootEnabled(): Boolean = true
    private val nativeState = MutableStateFlow(readNative())
    val native: kotlinx.coroutines.flow.StateFlow<NativePanelState> = nativeState
    val store = PanelStore(context.panelDataStore, scope, native, context.panelActivityStore)
    val nativeActions = kotlinx.coroutines.flow.MutableSharedFlow<NativeSessionAction>(extraBufferCapacity = 16)
    val nativeManagedReady = MutableStateFlow(false)
    val managedConfigRevision = MutableStateFlow(0L)
    val lastUserActivity = MutableStateFlow(SystemClock.elapsedRealtime())
    var homeParentBackdrop: android.graphics.Bitmap? = null
    fun openHomeQuiz() { openQuiz() }
    fun publishNativeAction(action: String, requestId: String? = null) { nativeActions.tryEmit(NativeSessionAction(action, requestId)) }
    val settingsRoute = MutableStateFlow(NativeSettingsRoute())
    @Volatile private var kidSleeping = false
    @Volatile private var nativeMediaPresented = false

    /** Native player hosts keep this true while presented, including while playback is paused. */
    fun setMediaPresented(presented: Boolean) { nativeMediaPresented = presented; userActivity() }

    @Volatile private var activityPaused = true
    @Volatile private var lastActivity = SystemClock.elapsedRealtime()
    @Volatile private var nativeQuiz = false
    @Volatile private var nativeOverrideUntil = 0L
    @Volatile private var timeLockedNow = false
    @Volatile private var sleepStarted = false
    @Volatile private var pendingScreenOff = false
    private var armedGuard: List<Any?>? = null
    private val timeMutex = Mutex()
    private val gateTriggers = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val warning = MutableStateFlow(0L)
    /** elapsedRealtime of the latest "5 minutes left" warning; native raises it whenever it keeps the time. */
    val fiveMinuteWarning: StateFlow<Long> = warning
    private val timeGuard by lazy { TimeGuardController.get(context) }
    private val quizSets by lazy { NativeQuizRepository(store) }

    private fun refreshGate() { gateTriggers.tryEmit(Unit) }

    fun unlockKid() {
        kidSleeping = false
        lastActivity = SystemClock.elapsedRealtime()
        refreshGate()
    }

    fun userActivity() { lastActivity = SystemClock.elapsedRealtime(); lastUserActivity.value = lastActivity }

    /** The screensaver (no kid PIN) wakes on a touch; with a kid PIN only a verified PIN wakes, through unlockKid. */
    fun wakeScreensaver(): Boolean {
        if (store.state.value.values[KID_PIN] != null) return false
        kidSleeping = false
        lastActivity = SystemClock.elapsedRealtime()
        refreshGate()
        return true
    }

    private fun sleepNow() {
        kidSleeping = true
        closeSessionPanels()
        refreshGate()
    }

    private fun closeSessionPanels() {
        nativeQuiz = false
        settingsRoute.value = NativeSettingsRoute()
        pinRequests.value = null
        closeTimeOverride()
        pin.clearAdminSession()
        refreshGate()
    }

    private fun sleepConfig(state: PanelState): SleepConfig {
        val admin = parseObject(state.values["openpanel.adminSettings.v1"])
        val managed = ManagedSettingsFile.acceptedSettings()
        return SleepConfig(touchUi, television, state.values[KID_PIN] != null,
            SessionSleep.effectiveLockScreenEnabled(admin, managed), SessionSleep.effectiveInactivityMinutes(admin, managed))
    }

    fun tabletSleepUi(): Boolean = SessionSleep.tabletLockUi(sleepConfig(store.state.value))

    private fun sleepOwned(state: PanelState): Boolean = state.loaded &&
        NativeSurfacePolicy.owns(SessionSurface.Sleep)

    private fun mediaPlaying(): Boolean = nativeMediaPresented

    private val screenOff = Runnable {
        val state = store.state.value
        if (!state.loaded || !state.imported) {
            pendingScreenOff = true
            return@Runnable
        }
        // An unlocked Time Limits override must not outlive the parent: it lapses when the screen goes off.
        closeSessionPanels()
        if (sleepOwned(state) && !kidSleeping && SessionSleep.shouldSleepOnScreenOff(sleepConfig(state), timeLockedNow,
                NativeOnboardingPolicy.required(state, nativeState.value.managementMode), mediaPlaying())) sleepNow()
    }

    fun openQuiz() { nativeQuiz = true; refreshGate() }
    fun closeQuiz() { nativeQuiz = false; refreshGate() }

    fun timeOverrideOpen(): Boolean {
        val until = nativeOverrideUntil
        if (until == 0L) return false
        if (SystemClock.elapsedRealtime() < until) return true
        closeTimeOverride()
        return false
    }

    /** Opened by the native Admin PIN on the time lock; lapses after a minute like the web override. */
    fun openTimeOverride() {
        requireAdmin(pin.adminSessionActive())
        nativeOverrideUntil = SystemClock.elapsedRealtime() + SessionSleep.TIME_OVERRIDE_MS
        refreshGate()
    }

    fun closeTimeOverride() {
        if (nativeOverrideUntil == 0L) return
        nativeOverrideUntil = 0L
        if (!(settingsRoute.value.admin && pin.adminSessionActive())) pin.clearAdminSession()
        refreshGate()
    }

    suspend fun addFifteenMinutes() = overrideUsage { sample -> SessionTime.grantExtraTime(sample.usage, sample.limits, sample.earned) }

    suspend fun endLockForToday() = overrideUsage { sample -> SessionTime.endForToday(sample.usage) }

    private suspend fun overrideUsage(change: (TimeSample) -> SessionUsage) = withContext(Dispatchers.IO) { timeMutex.withLock {
        requireAdmin(timeOverrideOpen() && pin.adminSessionActive())
        writeOverride(change)
        closeTimeOverride()
    } }

    private suspend fun writeOverride(change: (TimeSample) -> SessionUsage) {
        val state = store.snapshot()
        val sample = sampleTime(state)
        val next = change(sample)
        store.updateState(mapOf(USAGE_KEY to SessionTime.encodeUsage(next))) { }
        armGuard(SessionTime.timeGuardConfig(sample.limits, next, sample.earned, quizSets.sets(state).size), true, sample, next)
        refreshGate()
    }

    private class TimeSample(val usage: SessionUsage, val limits: SessionLimits, val earned: SessionEarned, val stored: SessionUsage, val awayMs: Long, val wall: Long)

    /** The web's one-second sample: the shared native clock advances the stored usage. */
    private fun sampleTime(state: PanelState): TimeSample {
        val clock = timeGuard.readUsageClockNow(true)
        val limits = SessionTime.decodeLimits(effectiveLimits(state))
        val stored = SessionTime.decodeUsage(state.values[USAGE_KEY], clock.wall)
        val ledger = SessionTime.decodeEarned(state.values["openpanel.earned-time.v1"], maxOf(clock.wall, stored.now))
        val earned = SessionEarned(ledger.day, ledger.minutes.toLong())
        val open = SessionTime.status(limits, stored, earned, stored.now).reason == null
        val usage = SessionTime.advanceUsage(stored, UsageSample(clock.wall, clock.monotonic, clock.boot,
            observing = !activityPaused && clock.interactive && !clock.locked && open,
            foregroundSince = clock.foregroundSince, awayMs = clock.awayMs, awaySession = clock.awaySession))
        return TimeSample(usage, limits, earned, stored, clock.awayMs, clock.wall)
    }

    private fun armGuard(config: TimeGuardConfig, force: Boolean, sample: TimeSample? = null, usage: SessionUsage? = sample?.usage) {
        val now = usage?.now ?: System.currentTimeMillis()
        val wall = sample?.wall ?: System.currentTimeMillis()
        val downtime = if (config.downtimeAt in 1..now) 0L else config.downtimeAt
        val key = listOf(config.budgetMs >= 0, downtime, config.refreshAt, config.quizIntervalMs,
            sample?.limits, sample?.earned, usage?.day, usage?.extraMs, usage?.ended, (now - wall) / 1000L)
        // Rearm for policy/day changes, never merely because away usage advanced.
        if (!force && key == armedGuard) return
        armedGuard = key
        timeGuard.configure(config.budgetMs, SessionTime.guardWallDeadline(config.downtimeAt, now, wall),
            SessionTime.guardWallDeadline(config.refreshAt, now, wall), config.quizIntervalMs, sample?.awayMs ?: -1L, null)
    }

    private suspend fun timeTick(force: Boolean = false) = timeMutex.withLock {
        if (!store.state.value.loaded) { armedGuard = null; return@withLock }
        // The state flow trails a write by a moment; a tick must never count on from the usage before an override.
        val state = store.snapshot()
        if (touchUi && state.imported) {
            val sample = sampleTime(state)
            if (SessionTime.quizBreakInterval(sample.limits.quizBreakMinutes, quizSets.sets(state).size) == 0L) {
                quizSets.clearDisabledBreak()
            }
            var usage = sample.usage
            val status = SessionTime.status(sample.limits, usage, sample.earned, usage.now)
            if (SessionTime.shouldWarnFiveMinutes(usage, status, 0L)) {
                usage = usage.copy(warned = true)
                warning.value = SystemClock.elapsedRealtime()
            }
            // An idle, uncounted minute changes only the clock fields; those are saved once a minute.
            val idle = usage.copy(now = sample.stored.now, monotonic = sample.stored.monotonic) == sample.stored
            if (!idle || usage.now - sample.stored.now >= 60_000L || state.values[USAGE_KEY] == null) {
                store.updateState(mapOf(USAGE_KEY to SessionTime.encodeUsage(usage))) { }
            }
            timeLockedNow = status.reason != null
            if (!timeLockedNow) {
                closeTimeOverride()
                if (pinRequests.value?.requestId == TIME_ADMIN_REQUEST) {
                    pinRequests.value = null
                    pin.clearAdminSession()
                    refreshGate()
                }
            }
            if (nativeQuiz && status.reason == "downtime") closeQuiz()
            armGuard(SessionTime.timeGuardConfig(sample.limits, usage, sample.earned, quizSets.sets(state).size), force, sample, usage)
        } else {
            timeLockedNow = false
            armGuard(TimeGuardConfig(-1, -1, -1, 0), force)
        }
        timeOverrideOpen()
        if (!state.imported || !sleepOwned(state)) return@withLock
        if (pendingScreenOff) { pendingScreenOff = false; screenOff.run() }
        val config = sleepConfig(state)
        if (!sleepStarted) {
            if (SessionSleep.initialSleeping(config)) sleepNow()
            sleepStarted = true
            refreshGate()
        } else if (!SessionSleep.sleepAllowed(config)) {
            if (kidSleeping) unlockKid()
        } else if (!kidSleeping && SessionSleep.shouldSleepForInactivity(config, SystemClock.elapsedRealtime() - lastActivity,
                timeLockedNow, NativeOnboardingPolicy.required(state, nativeState.value.managementMode), mediaPlaying(), activityPaused)) {
            sleepNow()
        }
    }

    fun finishOnboardingSession() {
        scope.launch {
            timeMutex.withLock { sleepStarted = false }
            runTimeTick()
        }
    }

    fun releaseActivitySessions() {
        homeParentBackdrop = null
        pin.clearAdminSession()
        pinRequests.value = null
        settingsRoute.value = NativeSettingsRoute()
        nativeQuiz = false
        nativeOverrideUntil = 0L
    }

    fun nativeQuizEnabled(): Boolean = "quiz" in store.state.value.nativeUi
    val pin = NativePinRepository(store, { readNative().verifier }, ::writeVerifier,
        boot = { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) })

    /** Same preference writes the old bridge setKioskAdminVerifier made, for native credential changes. */
    private fun writeVerifier(verifier: String?): Boolean {
        val prefs = context.getSharedPreferences(NotificationBlockPolicy.PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString("kiosk_admin_verifier", null)
        val editor = prefs.edit()
        if (verifier.isNullOrEmpty()) editor.remove("kiosk_admin_verifier") else editor.putString("kiosk_admin_verifier", verifier)
        if (KioskState.getMode(context) == KioskState.MODE_STANDALONE && (!stored.isNullOrEmpty() || !verifier.isNullOrEmpty())) {
            editor.putBoolean("kiosk_admin_verifier_set", true)
        }
        return editor.commit().also { if (it) nativeState.value = readNative() }
    }

    /** A grant made outside the Admin panel and the time override (Ask a parent) is spent by its gated action. */
    fun consumeAdminGrant() {
        if (nativeAdminPinEnabled() && !(settingsRoute.value.admin && pin.adminSessionActive())) pin.clearAdminSession()
    }
    private val pinRequests = MutableStateFlow<NativePinRequest?>(null)
    val pinRequest: StateFlow<NativePinRequest?> = pinRequests

    fun requestPin(purpose: String, requestId: String, question: String? = null, answer: String? = null) {
        require(purpose in setOf("admin", "kid", "kid-set", "kid-remove", "admin-setup", "admin-change"))
        require(requestId.length in 1..100)
        if (purpose == "admin-setup") require(!question.isNullOrBlank() && (answer?.trim()?.length ?: 0) >= 2)
        pinRequests.value = NativePinRequest(purpose, requestId, question?.take(200), answer?.take(200))
    }

    fun cancelPinRequest(requestId: String) {
        if (pinRequests.value?.requestId == requestId) pinRequests.value = null
    }

    fun nativePinEnabled(): Boolean = "pin" in store.state.value.nativeUi
    fun nativeAdminPinEnabled(): Boolean = nativePinEnabled() || "admin" in store.state.value.nativeUi || "home" in store.state.value.nativeUi

    private val startedElapsed = SystemClock.elapsedRealtime()
    private var lastElapsed = startedElapsed
    private var highWater = System.currentTimeMillis()
    private var managedSource: String? = null
    private var managedLimits = JSONObject()
    private val television by lazy { KioskController.isTelevisionDevice(context) }
    private val touchUi by lazy {
        val pm = context.packageManager
        val mode = context.getSystemService(Context.UI_MODE_SERVICE) as android.app.UiModeManager?
        pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN) &&
            !pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) &&
            mode?.currentModeType != android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    }
    val gate = SessionGate(store.state, scope, gateTriggers) { state ->
        nativeState.value = readNative()
        val elapsed = SystemClock.elapsedRealtime()
        highWater = maxOf(System.currentTimeMillis(), highWater + maxOf(0, elapsed - lastElapsed))
        lastElapsed = elapsed
        val usage = json(state, "openpanel.time-usage.v1")
        highWater = maxOf(highWater, usage.optLong("now"))
        val limits = effectiveLimits(state)
        val earned = json(state, "openpanel.earned-time.v1")
        val power = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager?
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager?
        val liveUsed = if (usage.optBoolean("observing") && power?.isInteractive == true && keyguard?.isKeyguardLocked == false)
            maxOf(0, elapsed - maxOf(startedElapsed, usage.optLong("monotonic", elapsed))) else 0
        val timeStatus = SessionTime.status(
            SessionLimits(limits.optLong("weekdayMinutes"), limits.optLong("weekendMinutes"), limits.optLong("earnedCapMinutes", 60),
                limits.optBoolean("downtimeEnabled"), minute(limits.optString("start", "20:00")), minute(limits.optString("end", "07:00"))),
            SessionUsage(usage.optString("day"), usage.optLong("usedMs"), usage.optLong("extraMs"),
                usage.optLong("downtimeOverrideUntil"), usage.optBoolean("endedForDay")),
            SessionEarned(earned.optString("day"), earned.optLong("minutes")), highWater, liveUsed,
        )
        val n = nativeState.value
        val sleeping = SessionSleep.startupSleeping(sleepConfig(state), sleepStarted) || kidSleeping
        GateInputs(
            onboarding = NativeOnboardingPolicy.required(state, n.managementMode),
            pin = pinRequests.value != null,
            admin = settingsRoute.value.open && settingsRoute.value.admin && pin.adminSessionActive(),
            sleeping = sleeping,
            timeLocked = touchUi && timeStatus.reason != null &&
                !(sleeping && state.values[KID_PIN] != null) &&
                !(nativeQuiz && timeStatus.reason != "downtime"),
            quiz = nativeQuiz || touchUi && n.quizDue,
        )
    }

    fun setActivityPaused(paused: Boolean) {
        val changed = activityPaused != paused
        activityPaused = paused
        store.setActivityPaused(paused)
        if (!paused && changed) lastActivity = SystemClock.elapsedRealtime()
        // Leaving the foreground stops the count at once and arms the guard with what is left of today's time.
        if (changed) scope.launch { runTimeTick(force = paused) }
        if (paused) flushActivity()
    }

    private suspend fun runTimeTick(force: Boolean = false) {
        try { timeTick(force) }
        catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (error: Exception) { android.util.Log.w("PanelRuntime", "Could not update the time limits", error) }
    }

    fun flushActivity() { scope.launch {
        try { store.flushActivity() }
        catch (error: java.io.IOException) { android.util.Log.w("PanelRuntime", "Could not persist activity", error) }
    } }

    private val shutdownHook = Thread({ runBlocking { flushBeforeShutdown() } }, "PanelStore-shutdown")

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
        timeGuard.addScreenOffListener(screenOff)
        // Tablets that never ran a PanelStore build still keep their state in the WebView's localStorage files.
        scope.launch { LegacyWebStorage.run(context, store) }
        scope.launch {
            store.state.collect { if (it.loaded && it.imported && !sleepStarted) runTimeTick() }
        }
        scope.launch {
            while (true) {
                runTimeTick()
                // Away from OpenPanel the native guard counts in 5 s steps, so nothing changes faster than that.
                delay(if (activityPaused) TimeGuardController.TICK_MS else 1_000L)
            }
        }
    }

    private suspend fun flushBeforeShutdown() {
        try { withTimeoutOrNull(5000) { store.flushActivity() } }
        catch (error: java.io.IOException) { android.util.Log.w("PanelRuntime", "Could not persist activity", error) }
    }

    fun close() {
        Runtime.getRuntime().removeShutdownHook(shutdownHook)
        timeGuard.removeScreenOffListener(screenOff)
        synchronized(Companion) { if (instance === this) instance = null }
        scope.launch {
            try { flushBeforeShutdown() }
            finally { scope.cancel() }
        }
    }

    fun readNative(): NativePanelState {
        val prefs = context.getSharedPreferences(NotificationBlockPolicy.PREFS, Context.MODE_PRIVATE)
        return NativePanelState(KioskState.getMode(context), KioskState.isEnabled(context),
            prefs.getString("kiosk_admin_verifier", null), prefs.getBoolean("kiosk_admin_verifier_set", false),
            QuizBreakClock.current()?.pending() == true,
            KioskState.isKeyguardDisabled(context), KioskState.isVolumeLimitEnabled(context),
            KioskState.getVolumeLimitPercent(context), KioskState.getEffectiveVolumeLimitPercent(context),
            QuizBreakClock.current()?.generation() ?: 0, QuizBreakClock.current()?.remaining() ?: -1)
    }

    @Synchronized fun effectiveLimits(state: PanelState): JSONObject {
        val source = ManagedSettingsFile.acceptedContents()
        if (source != managedSource) {
            val settings = parseObject(source)
            managedLimits = settings.optJSONObject("timeLimits") ?: JSONObject()
            val downtime = settings.optJSONObject("downtime") ?: managedLimits.optJSONObject("downtime")
            if (downtime != null && downtime.has("from") && downtime.has("until")) {
                managedLimits.put("downtimeEnabled", true).put("start", downtime.getString("from")).put("end", downtime.getString("until"))
            }
            managedSource = source
        }
        val local = json(state, "openpanel.time-limits.v1")
        managedLimits.keys().forEach { local.put(it, managedLimits.get(it)) }
        return local
    }

    private fun json(state: PanelState, key: String): JSONObject = parseObject(state.values[key])

    private fun parseObject(value: String?): JSONObject = try {
        value?.let { JSONObject(it) } ?: JSONObject()
    } catch (error: org.json.JSONException) {
        JSONObject()
    }

    private fun minute(value: String): Int {
        val parts = value.split(':')
        return (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    companion object {
        const val TIME_ADMIN_REQUEST = "native-time-admin"
        private const val USAGE_KEY = "openpanel.time-usage.v1"
        private const val KID_PIN = "openpanel.kid-pin.v1"
        // get() retains only applicationContext for the process lifetime.
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile private var instance: PanelRuntime? = null
        @JvmStatic fun get(context: Context): PanelRuntime = instance ?: synchronized(this) {
            instance ?: PanelRuntime(context.applicationContext).also { instance = it }
        }
    }
}
