package com.orgista.openpanel

import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** Creates the native session host only once a session flag is on, so a flags-off start is unchanged. */
class NativeSessionSlot(activity: MainActivity) {
    var host: NativeSessionHost? = null
        private set

    init {
        val runtime = PanelRuntime.get(activity)
        activity.lifecycleScope.launch {
            runtime.store.state.first { it.loaded || runtime.onboardingBootEnabled() }
            host = try { NativeSessionHost(activity) }
            catch (error: RuntimeException) { Log.e("OpenPanel", "Native session unavailable", error); null }
        }
    }

    fun userActivity() { host?.userActivity() }
}

/**
 * Shows native's "5 minutes left" for eight seconds above whatever is on screen, like the web banner.
 * Nothing is added to the activity until native, keeping the time itself, raises its first warning.
 */
class NativeTimeWarningHost(activity: MainActivity) {
    init {
        val runtime = PanelRuntime.get(activity)
        var banner: ComposeView? = null
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(runtime.fiveMinuteWarning, runtime.gate.surface, runtime.settingsRoute) { raisedAt, gate, route ->
                    if (gate == SessionSurface.Home && !route.open) raisedAt else 0L
                }.collectLatest { raisedAt ->
                    val left = raisedAt + WARNING_MS - SystemClock.elapsedRealtime()
                    if (raisedAt == 0L || left <= 0) return@collectLatest
                    val view = banner ?: ComposeView(activity).also { created ->
                        banner = created
                        created.setContent { NativeTimeWarning() }
                        // Drawn above the native Home, session and Settings covers, which keep re-ordering themselves.
                        created.translationZ = 64 * activity.resources.displayMetrics.density
                        activity.findViewById<FrameLayout>(android.R.id.content).addView(created,
                            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                                topMargin = (76 * activity.resources.displayMetrics.density).toInt()
                            })
                    }
                    view.visibility = View.VISIBLE
                    try { delay(left) } finally { view.visibility = View.GONE }
                }
            }
        }
    }

    private companion object { const val WARNING_MS = 8_000L }
}

/** Renders nothing, and so registers no Back handler, unless a native flag owns the current surface. */
@Composable
fun NativeSessionContent(owned: Boolean, surface: SessionSurface, onBack: () -> Unit, content: @Composable (SessionSurface) -> Unit) {
    if (!owned) return
    val motion = rememberHomeMotion()
    CompositionLocalProvider(LocalHomeMotion provides motion) {
        NavDisplay(backStack = listOf(surface), onBack = onBack,
            transitionSpec = { if (motion) fadeIn(tween(180)) togetherWith fadeOut(tween(120)) else EnterTransition.None togetherWith ExitTransition.None },
            popTransitionSpec = { if (motion) fadeIn(tween(180)) togetherWith fadeOut(tween(120)) else EnterTransition.None togetherWith ExitTransition.None },
            entryProvider = { key -> NavEntry(key) { content(key) } })
    }
}

/** Gate-owned overlays never change Android's kiosk/lock-task state. */
class NativeSessionHost(private val activity: MainActivity) {
    private val runtime = PanelRuntime.get(activity)
    private val quizzes = NativeQuizRepository(runtime.store)
    private val onboarding by lazy {
        val tv = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        NativeOnboardingViewModel(runtime.store, runtime.pin, NativeAdminRepository(runtime.store, runtime.pin, activity),
            NativeDeviceProfile(tv, LandscapeOrientationLock.isFireDevice(android.os.Build.MANUFACTURER, android.os.Build.BRAND), tv),
            scope = activity.lifecycleScope, storageErrorFlow = runtime.store.loadError, context = activity.applicationContext, activity = activity,
            onFinished = ::onboardingFinished)
    }
    private val pin = ViewModelProvider(activity)[NativePinViewModel::class.java]
    private val quiz = ViewModelProvider(activity)[NativeQuizViewModel::class.java]
    private val time = ViewModelProvider(activity)[NativeTimeLockViewModel::class.java]
    private var owned by mutableStateOf(false)
    private var surface by mutableStateOf(SessionSurface.Onboarding)
    private var request by mutableStateOf<NativePinRequest?>(null)
    private var timeState by mutableStateOf(NativeTimeLockState(false, "", 0, false))
    private var appearance by mutableStateOf("{}")
    private var recoveryQuestion by mutableStateOf("")
    private var clock by mutableStateOf("")
    private var settingsPin by mutableStateOf(false)
    private var kidConfigured by mutableStateOf(false)
    private var overrideOpen by mutableStateOf(false)
    private val clockFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
    private var failed = false
    private val retry = NativeSessionRetry()
    private var holdUntil = 0L
    private var previous = SessionSurface.Onboarding
    private val handler = CoroutineExceptionHandler { _, error -> fallback(error) }
    private var recomposer: Recomposer? = null
    private val cover = object : FrameLayout(activity) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            try { super.onMeasure(widthMeasureSpec, heightMeasureSpec) }
            catch (error: Exception) { fallback(error); setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec)) }
        }
        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            try { super.dispatchDraw(canvas) } catch (error: Exception) { fallback(error) }
        }
    }

    init {
        cover.visibility = View.GONE
        cover.contentDescription = "Native session"
        // Taps around the PIN card must never reach the WebView underneath.
        cover.isClickable = true
        activity.findViewById<FrameLayout>(android.R.id.content).addView(cover, ViewGroup.LayoutParams(-1, -1))
        compose()
        activity.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { recomposer?.cancel() }
        })
        activity.lifecycleScope.launch(handler) {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    val ticks = flow { while (true) { emit(Unit); delay(1000) } }
                    combine(runtime.gate.surface, runtime.store.state, runtime.pinRequest, ticks) { gate, state, challenge, _ -> Triple(gate, state, challenge) }
                        .collect { (gate, state, challenge) ->
                            // One bad update yields to the WebView; the collector keeps running for the next one.
                            try { update(gate, state, challenge) }
                            catch (error: CancellationException) { throw error }
                            catch (error: Exception) { fallback(error) }
                        }
                } finally { showCover(false) }
            }
        }
    }

    /** A composition error kills its Recomposer, so a retry starts from a fresh one. */
    private fun compose() {
        recomposer?.cancel()
        (cover.getChildAt(0) as? ComposeView)?.let { old ->
            try { old.disposeComposition() } catch (error: Exception) { Log.w("OpenPanel", "Could not dispose native session", error) }
        }
        cover.removeAllViews()
        val next = Recomposer(AndroidUiDispatcher.CurrentThread + SupervisorJob() + handler)
        recomposer = next
        val view = ComposeView(activity)
        cover.addView(view, ViewGroup.LayoutParams(-1, -1))
        view.setParentCompositionContext(next)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        activity.lifecycleScope.launch(AndroidUiDispatcher.CurrentThread + handler) { next.runRecomposeAndApplyChanges() }
        view.setContent {
            // Read before the TV canvas scales the density, or a TV window measures as a tablet.
            val television = nativeHomeTelevisionLayout()
            MaterialTheme {
                NativeSessionContent(owned, surface, onBack = ::cancel) { key ->
                    // Same 1600 dp canvas as Home and Settings so the PIN pad, lock face and quiz fit a 960 dp TV window; setup keeps its own TV sizes.
                    androidx.compose.runtime.key(request?.requestId, key) {
                        if (television && key != SessionSurface.Onboarding) NativeTvCanvas { Screen(key) } else Screen(key)
                    }
                }
            }
        }
    }

    private suspend fun update(gate: SessionSurface, state: PanelState, challenge: NativePinRequest?) {
        val adminChallenge = challenge?.purpose?.startsWith("admin") == true && ("admin" in state.nativeUi || "home" in state.nativeUi)
        val next = if (challenge != null) SessionSurface.Pin else gate
        // After an accepted PIN, keep the unlocked screen until the WebView leaves its lock instead of showing the lock again.
        if (SystemClock.elapsedRealtime() < holdUntil && challenge == null && next in setOf(SessionSurface.Pin, SessionSurface.Sleep)) return
        holdUntil = 0
        if (failed) {
            if (!retry.ready(SystemClock.elapsedRealtime())) {
                showCover(true)
                return
            }
            failed = false
            compose()
        }
        if (next == SessionSurface.Sleep && surface != SessionSurface.Sleep) {
            action("close-quiz")
        }
        appearance = state.values["openpanel.adminSettings.v1"] ?: "{}"
        recoveryQuestion = try { JSONObject(state.values["openpanel.admin.v1"] ?: "{}").optString("question") }
            catch (_: org.json.JSONException) { "" }
        request = challenge
        surface = next
        if (surface != previous) pin.reset()
        previous = surface
        clock = clockFormat.format(Date())
        if (pin.error?.startsWith("Try again in ") == true) {
            val kind = if (challenge?.purpose == "admin" || pin.admin) NativePinKind.Admin else NativePinKind.Kid
            val wait = runtime.pin.lockoutRemaining(kind)
            pin.error = if (wait > 0) "Try again in ${(wait + 999) / 1000} s." else null
        }
        val kid = state.values["openpanel.kid-pin.v1"] != null
        kidConfigured = kid
        overrideOpen = surface == SessionSurface.TimeLock && runtime.timeOverrideOpen()
        val owns = !failed && (adminChallenge || !state.loaded && runtime.onboardingBootEnabled() || NativeSurfacePolicy.owns(surface))
        if (owns && surface == SessionSurface.TimeLock) timeState = withContext(Dispatchers.IO) { time.read(runtime, quizzes) }
        if (owns && surface == SessionSurface.Quiz) withContext(Dispatchers.IO) { quiz.open(quizzes, runtime.readNative().quizDue, runtime.readNative().quizGeneration) }
        // The status bar stays reachable above the time lock: Wi-Fi and Bluetooth are never gated.
        val inset = if (surface == SessionSurface.TimeLock || challenge?.requestId == PanelRuntime.TIME_ADMIN_REQUEST) (64 * activity.resources.displayMetrics.density).toInt() else 0
        val layout = cover.layoutParams as FrameLayout.LayoutParams
        val settingsOwns = surface != SessionSurface.Onboarding && NativeSettingsPolicy.enabled(state.nativeUi) && runtime.settingsRoute.value.open && challenge == null
        val visible = owns && !settingsOwns
        owned = visible
        settingsPin = visible && adminChallenge && runtime.settingsRoute.value.open
        run {
            layout.leftMargin = 0; layout.topMargin = inset; layout.width = -1; layout.height = -1
            cover.layoutParams = layout
            showCover(visible)
            if (visible) cover.bringToFront()
        }
    }

    private fun showCover(visible: Boolean) {
        cover.visibility = if (visible) View.VISIBLE else View.GONE
    }

    @Composable
    private fun Screen(key: SessionSurface) {
        val remote = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        val preferences = remember(appearance) { try { JSONObject(appearance) } catch (error: org.json.JSONException) { JSONObject() } }
        val challenge = request
        when (key) {
            SessionSurface.Onboarding -> NativeOnboardingScreen(onboarding)
            SessionSurface.Pin, SessionSurface.Sleep -> {
                val admin = challenge?.purpose == "admin" || pin.admin
                if (challenge?.requestId == PanelRuntime.TIME_ADMIN_REQUEST) {
                    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
                        SessionWallpaper(preferences.optString("wallpaperId", "mist"), locked = false)
                        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF080A0E).copy(alpha = .72f)))
                        NativeTimeParentAuth(runtime.pin,
                            question = recoveryQuestion,
                            remoteMode = remote, busy = pin.busy, error = pin.error,
                            onPin = { verify(it, true) }, onAuthenticated = {
                                runtime.unlockKid()
                                runtime.cancelPinRequest(challenge.requestId); runtime.openTimeOverride()
                            }, onCancel = ::cancel)
                    }
                    return
                }
                if (challenge != null && challenge.purpose in setOf("kid-set", "kid-remove", "admin-setup", "admin-change")) {
                    Box(Modifier.fillMaxSize().background(SessionBackground), contentAlignment = Alignment.Center) {
                        NativeKidPinEditor(remove = challenge.purpose == "kid-remove", remoteMode = remote, admin = challenge.purpose.startsWith("admin"),
                            onSave = { value ->
                                when (challenge.purpose) {
                                    "admin-setup" -> runtime.pin.setupAdmin(requireNotNull(value), challenge.question.orEmpty(), challenge.answer.orEmpty())
                                    "admin-change" -> runtime.pin.changeAdminPin(requireNotNull(value))
                                    else -> if (value == null) runtime.pin.removeKidPin() else runtime.pin.setKidPin(value)
                                }
                                action("authenticated", challenge.requestId); runtime.cancelPinRequest(challenge.requestId)
                            }, onCancel = ::cancel)
                    }
                    return
                }
                if (challenge?.requestId?.startsWith("home-") == true) {
                    NativeHomeParentPrompt(runtime, challenge.requestId.startsWith("home-launch:"), remote, pin.error, pin.busy,
                        onPin = { verify(it, true) }, onAuthenticated = {
                            runtime.unlockKid()
                            action("authenticated", challenge.requestId)
                            runtime.cancelPinRequest(challenge.requestId)
                        }, onCancel = ::cancel)
                    return
                }
                // Admin unlocks offer Forgot PIN: the recovery answer and a new PIN stay native, like the time override.
                val recoverable = challenge?.purpose == "admin" && challenge.requestId != QUIZ_EXIT && !challenge.requestId.startsWith("home-")
                val color = try { android.graphics.Color.parseColor(preferences.optString("tabletColor", "#597a96")) } catch (error: IllegalArgumentException) { 0xFF597A96.toInt() }
                // Without a kid PIN there is nothing to enter: the sleep screen is a screensaver any touch wakes.
                if (key == SessionSurface.Sleep && challenge == null && !kidConfigured) NativeScreensaverScreen(clock = clock,
                    tabletMode = runtime.tabletSleepUi(), remoteMode = remote,
                    identity = preferences.optString("tabletName"), icon = preferences.optString("tabletIcon", "rocket"),
                    avatarColor = androidx.compose.ui.graphics.Color(color), clockStyle = preferences.optString("clockStyle", "date"),
                    wallpaperId = if (preferences.optString("lockBackground") == "black") null else preferences.optString("wallpaperId", "mist"),
                    onWake = { if (runtime.wakeScreensaver()) action("wake") })
                else if (key == SessionSurface.Sleep || challenge?.purpose == "kid") NativeKidLockScreen(clock = clock,
                    identity = preferences.optString("tabletName"), icon = preferences.optString("tabletIcon", "rocket"),
                    avatarColor = androidx.compose.ui.graphics.Color(color),
                    clockStyle = preferences.optString("clockStyle", "date"),
                    wallpaperId = if (preferences.optString("lockBackground") == "black") null else preferences.optString("wallpaperId", "mist"), error = pin.error, busy = pin.busy,
                    admin = admin, remoteMode = remote, onComplete = { verify(it, admin) }, onAdmin = { pin.admin = true }, onCancel = ::cancel)
                else Box(Modifier.fillMaxSize().background(if (settingsPin) androidx.compose.ui.graphics.Color(0xFF17181B) else SessionBackground).imePadding(), contentAlignment = Alignment.Center) {
                    if (recoverable && challenge != null) NativeTimeParentAuth(runtime.pin, question = recoveryQuestion,
                        remoteMode = remote, busy = pin.busy, error = pin.error, onPin = { verify(it, true) }, onAuthenticated = {
                            runtime.unlockKid()
                            action("authenticated", challenge.requestId)
                            runtime.cancelPinRequest(challenge.requestId)
                        }, onCancel = ::cancel)
                    else NativePinScreen(title = if (admin) "Enter Admin PIN" else "Enter PIN", error = pin.error, busy = pin.busy,
                        remoteMode = remote, onComplete = { verify(it, admin) }, onCancel = ::cancel)
                }
            }
            SessionSurface.TimeLock -> NativeTimeLockScreen(timeState.downtime, timeState.available, timeState.earned, timeState.canQuiz,
                remoteMode = remote, wallpaperId = preferences.optString("wallpaperId", "mist"),
                onQuiz = {
                    runtime.openQuiz()
                    action("open-quiz")
                },
                onAdmin = {
                    runtime.requestPin("admin", PanelRuntime.TIME_ADMIN_REQUEST)
                },
                overrideOpen = overrideOpen, onAddTime = { applyOverride { runtime.addFifteenMinutes() } },
                onEndToday = { applyOverride { runtime.endLockForToday() } },
                onCancelOverride = { overrideOpen = false; runtime.closeTimeOverride() })
            SessionSurface.Quiz -> NativeQuizScreen(quiz.screen, remoteMode = remote,
                onChoose = { choice -> run { quiz.choose(quizzes, choice) } },
                onAnswer = { answer -> run {
                    val cap = runtime.effectiveLimits(runtime.store.snapshot()).optInt("earnedCapMinutes", 60)
                    val usage = try { JSONObject(runtime.store.snapshot().values["openpanel.time-usage.v1"] ?: "{}") } catch (error: org.json.JSONException) { JSONObject() }
                    if (quiz.answer(quizzes, answer, cap, maxOf(System.currentTimeMillis(), usage.optLong("now")))) closeQuiz()
                } }, onNext = quiz::next, onClose = {
                    if (quiz.screen.breakMode && quiz.screen.earnedMinutes == null) {
                        pin.admin = true
                        runtime.requestPin("admin", QUIZ_EXIT)
                    } else run { closeQuiz() }
                })
            else -> Unit
        }
    }

    private fun verify(value: String, admin: Boolean) = run {
        val challenge = request
        if (pin.verify(runtime, if (admin) NativePinKind.Admin else NativePinKind.Kid, value)) {
            if (challenge != null && runtime.pinRequest.value?.requestId != challenge.requestId) {
                runtime.pin.clearAdminSession()
                return@run
            }
            runtime.unlockKid()
            if (challenge?.requestId == QUIZ_EXIT) {
                runtime.cancelPinRequest(challenge.requestId); closeQuiz(); runtime.pin.clearAdminSession()
            } else if (challenge?.requestId == PanelRuntime.TIME_ADMIN_REQUEST) {
                // The Admin session lasts as long as the override choices; closing them ends it.
                runtime.cancelPinRequest(challenge.requestId); runtime.openTimeOverride()
            } else if (challenge != null) {
                if (challenge.purpose == "kid") holdUntil = SystemClock.elapsedRealtime() + UNLOCK_HOLD_MS
                action("authenticated", challenge.requestId)
                runtime.cancelPinRequest(challenge.requestId)
                if (challenge.purpose == "kid") runtime.pin.clearAdminSession()
            } else {
                holdUntil = SystemClock.elapsedRealtime() + UNLOCK_HOLD_MS
                action("wake"); runtime.pin.clearAdminSession()
            }
        }
    }

    private fun cancel() {
        val challenge = request
        if (pin.admin && challenge?.purpose == "kid") { pin.reset(); return }
        if (challenge != null) {
            if (challenge.requestId == PanelRuntime.TIME_ADMIN_REQUEST) runtime.pin.clearAdminSession()
            action("cancel", challenge.requestId); runtime.cancelPinRequest(challenge.requestId)
        }
        else if (pin.admin) pin.admin = false
    }

    private suspend fun closeQuiz() {
        val wasBreak = quiz.screen.breakMode
        withContext(Dispatchers.IO) { quiz.close(quizzes, runtime) }
        runtime.closeQuiz()
        action(if (wasBreak) "break-finished" else "close-quiz")
    }

    /** Add 15 minutes / End lock for today. An override that lapsed under the tap simply closes. */
    private fun applyOverride(change: suspend () -> Unit) = run {
        try { change() }
        catch (error: AdminAuthRequired) { runtime.closeTimeOverride() }
        overrideOpen = false
    }

    private fun run(block: suspend () -> Unit) {
        activity.lifecycleScope.launch(handler) {
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { fallback(error) }
        }
    }

    /** Publishes a native session action to the other native hosts. */
    private fun action(action: String, requestId: String? = null) {
        runtime.publishNativeAction(action, requestId)
    }

    /**
     * Applies the management mode (companion leaves the standalone kiosk and lock task) and the
     * notification policy without a WebView. Native Home follows PanelStore; a web UI still
     * present refreshes from the onboarding-finished action.
     */
    private fun onboardingFinished() {
        activity.lifecycleScope.launch {
            val saved = runtime.store.snapshot()
            KioskController.applyManagementMode(activity, saved.values["openpanel.appMode.v1"] ?: KioskState.getMode(activity))
            val notifications = try { JSONObject(saved.values["openpanel.adminSettings.v1"] ?: "{}").optBoolean("manageNotifications", true) }
                catch (_: org.json.JSONException) { true }
            runtime.finishOnboardingSession()
            action("onboarding-finished")
            activity.onHomeSurfaceChanged()
            try { withContext(Dispatchers.IO) { OptionalApps.applyNotificationPolicy(activity, notifications) } }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { Log.w("OpenPanel", "Could not apply the notification policy after onboarding", error) }
        }
    }

    /** Keep the kiosk covered while a failed composition waits to restart. */
    private fun fallback(error: Throwable) {
        if (failed) return
        Log.e("OpenPanel", "Native session surface failed; retrying with backoff", error)
        failed = true
        retry.failed(SystemClock.elapsedRealtime())
        holdUntil = 0
        owned = false
        runtime.pin.clearAdminSession()
        activity.runOnUiThread {
            recomposer?.cancel()
            try { (cover.getChildAt(0) as? ComposeView)?.disposeComposition() }
            catch (disposeError: Exception) { Log.w("OpenPanel", "Could not dispose native session", disposeError) }
            cover.removeAllViews()
            cover.setBackgroundColor(android.graphics.Color.rgb(8, 10, 14))
            showCover(true)
            cover.bringToFront()
        }
    }

    fun userActivity() { runtime.pin.touchAdminSession() }

    companion object {
        private const val QUIZ_EXIT = "native-quiz-exit"
        private const val UNLOCK_HOLD_MS = 2_000L
    }
}
