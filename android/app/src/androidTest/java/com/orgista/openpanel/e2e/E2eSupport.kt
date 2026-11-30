package com.orgista.openpanel.e2e

import android.app.Activity
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.orgista.openpanel.MainActivity
import com.orgista.openpanel.NativeSurfacePolicy
import com.orgista.openpanel.PanelRuntime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Store-level fixture steps shared by the e2e suite. They use PanelStore and the activity lifecycle only,
 * so they keep working once the WebView is gone.
 */
object E2eSupport {
    private const val TIMEOUT_MS = 15_000L
    private const val LIMITS_OFF = """{"weekdayMinutes":0,"weekendMinutes":0,"earnedCapMinutes":60,"quizBreakMinutes":0,"downtimeEnabled":false,"start":"20:00","end":"07:00"}"""
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val runtime get() = PanelRuntime.get(instrumentation.targetContext)

    @JvmStatic fun awaitFrameCommit() {
        val activity = requireNotNull(resumedMain()) { "MainActivity is not resumed" }
        // A committed buffer can still precede SurfaceFlinger's latch; submit the next frame too.
        repeat(2) {
            val committed = java.util.concurrent.CountDownLatch(1)
            instrumentation.runOnMainSync {
                val root = activity.window.decorView
                check(root.isHardwareAccelerated) { "Screenshot gate requires hardware rendering" }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    root.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
                } else error("Screenshot gate requires API 29 or newer")
                root.postInvalidateOnAnimation()
            }
            check(committed.await(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) { "Screenshot frame did not commit" }
        }
    }

    @JvmStatic fun televisionHome(): Boolean {
        val config = requireNotNull(resumedMain()).resources.configuration
        val systemTv = config.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        return com.orgista.openpanel.HomeLayoutPolicy.television(systemTv, com.orgista.openpanel.BuildConfig.DEBUG, config.screenWidthDp, config.screenHeightDp)
    }

    @JvmStatic fun focusNativeControl(label: String): Boolean {
        val automation = instrumentation.uiAutomation
        if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        fun focus(node: android.view.accessibility.AccessibilityNodeInfo): Boolean {
            if (!node.isVisibleToUser || node.className?.toString() == "android.webkit.WebView") return false
            if (node.contentDescription?.toString() == label || node.text?.toString() == label) {
                var target: android.view.accessibility.AccessibilityNodeInfo? = node
                while (target != null && (!target.isFocusable || !target.isClickable)) target = target.parent
                return target?.let { it.isEnabled && (it.isFocused || it.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS)) } == true
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { if (focus(it)) return true }
            }
            return false
        }
        return automation.rootInActiveWindow?.let { focus(it) } == true
    }

    /** Clears local limits and today's usage in the native store, then restarts the screens that read them. */
    @JvmStatic fun resetTimeLimits(afterRecreate: Runnable) {
        if (!clearLimits("{}")) return
        recreate()
        afterRecreate.run()
        clearLimits(LIMITS_OFF)
        val limits = org.json.JSONObject(runBlocking { runtime.store.snapshot() }.values.getValue("openpanel.time-limits.v1"))
        check(limits.optLong("weekdayMinutes") == 0L && limits.optLong("weekendMinutes") == 0L && !limits.optBoolean("downtimeEnabled")) {
            "Time limits fixture was overwritten during recreation"
        }
    }

    /** Starts a downtime window that began this quarter hour and ends an hour later. */
    @JvmStatic fun startDowntime() {
        val now = java.util.Calendar.getInstance()
        val start = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE) / 15 * 15
        fun clock(minutes: Int) = "%02d:%02d".format(java.util.Locale.ROOT, minutes / 60 % 24, minutes % 60)
        runBlocking {
            withTimeout(TIMEOUT_MS) { runtime.store.state.first { it.loaded && it.imported } }
            val limits = org.json.JSONObject(runtime.store.snapshot().values["openpanel.time-limits.v1"] ?: "{}")
                .put("downtimeEnabled", true).put("start", clock(start)).put("end", clock(start + 60))
            runtime.store.updateState(mapOf("openpanel.time-limits.v1" to limits.toString())) {}
        }
        recreate()
    }

    @JvmStatic fun visualSession(kind: String) {
        val salt = "00000000000000000000000000000000"
        val kid = org.json.JSONObject().put("salt", salt)
            .put("pinHash", com.orgista.openpanel.NativePinCrypto.derive("6789", salt)).toString()
        runBlocking {
            withTimeout(TIMEOUT_MS) { runtime.store.state.first { it.loaded && it.imported } }
            runtime.store.updateState(mapOf(
                "openpanel.kid-pin.v1" to if (kind == "kid") kid else null,
                "openpanel.quizzes.v1" to """[{"name":"Numbers","reward":5,"questions":[{"q":"What is two plus two?","answers":["3","4"],"correct":1}]}]""",
                "openpanel.quiz-state.v1" to """{"wrongStreak":0,"requirePerfect":false}""",
                "openpanel.time-limits.v1" to if (kind == "daily")
                    """{"weekdayMinutes":1,"weekendMinutes":1,"earnedCapMinutes":60,"quizBreakMinutes":0,"downtimeEnabled":false}""" else LIMITS_OFF,
                "openpanel.time-usage.v1" to org.json.JSONObject(zeroUsage())
                    .put("usedMs", if (kind == "daily") 3_600_000 else 0).toString(),
                "openpanel.earned-time.v1" to zeroEarned(),
            )) {}
            runtime.store.flushActivity()
        }
        if (kind == "home") { runtime.unlockKid(); runtime.pin.clearAdminSession() }
        recreate()
    }

    private fun clearLimits(limits: String): Boolean = runBlocking {
        withTimeout(TIMEOUT_MS) { runtime.store.state.first { it.loaded } }
        if (!runtime.store.snapshot().imported) return@runBlocking false
        runtime.store.updateState(mapOf("openpanel.time-limits.v1" to limits, "openpanel.time-usage.v1" to zeroUsage(),
            "openpanel.earned-time.v1" to zeroEarned())) {}
        runtime.store.flushActivity()
        true
    }

    private fun zeroEarned(): String {
        val now = java.util.Calendar.getInstance()
        val day = "${now.get(java.util.Calendar.YEAR)}-${now.get(java.util.Calendar.MONTH)}-${now.get(java.util.Calendar.DAY_OF_MONTH)}"
        return org.json.JSONObject().put("day", day).put("minutes", 0).put("awardedMinutes", 0)
            .put("claims", org.json.JSONArray()).toString()
    }

    private fun zeroUsage(): String {
        val now = java.util.Calendar.getInstance()
        val day = "${now.get(java.util.Calendar.YEAR)}-${now.get(java.util.Calendar.MONTH)}-${now.get(java.util.Calendar.DAY_OF_MONTH)}"
        return org.json.JSONObject().put("day", day).put("now", System.currentTimeMillis()).put("usedMs", 0)
            .put("extraMs", 0).put("downtimeOverrideUntil", 0).put("observing", false)
            .put("monotonic", org.json.JSONObject.NULL).put("boot", org.json.JSONObject.NULL)
            .put("warned", false).put("endedForDay", false).toString()
    }

    @JvmStatic fun resumedMain(): MainActivity? {
        var found: MainActivity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().firstOrNull()
        }
        return found
    }

    @JvmStatic fun applyLayoutOrientation() {
        val layout = InstrumentationRegistry.getArguments().getString("layout") ?: return
        val activity = awaitResumed(null)
        instrumentation.runOnMainSync {
            activity.requestedOrientation = if (layout == "phone") android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        instrumentation.waitForIdleSync()
    }

    @JvmStatic fun recreate() {
        val previous: Activity = awaitResumed(null)
        instrumentation.runOnMainSync { previous.recreate() }
        awaitResumed(previous)
        applyLayoutOrientation()
        instrumentation.waitForIdleSync()
    }

    private fun awaitResumed(other: Activity?): MainActivity {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            resumedMain()?.takeIf { it !== other }?.let { return it }
            SystemClock.sleep(100)
        }
        throw AssertionError(if (other == null) "OpenPanel activity is not resumed" else "OpenPanel activity was not recreated")
    }
}
