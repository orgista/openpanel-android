package com.orgista.openpanel

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import java.io.File

class NativeTimeRuntimeTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun usageSleepAndParentOverridesWithoutWebContent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val runtime = PanelRuntime.get(context)
        val salt = "00000000000000000000000000000000"
        val hash = NativePinCrypto.derive("9876", salt)
        runBlocking { withTimeout(15_000) { runtime.store.state.first { it.loaded && it.imported } } }
        context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0).edit()
            .putString("kiosk_admin_verifier", hash).putBoolean("kiosk_admin_verifier_set", true).commit()
        runBlocking {
            runtime.store.importWebState(mapOf(
                "openpanel.appMode.v1" to "companion",
                "openpanel.standalone.onboarded.v1" to "1",
                "openpanel.admin.v1" to JSONObject().put("salt", salt).put("pinHash", hash).put("question", "Fixture").put("answerHash", hash).toString(),
                "openpanel.adminSettings.v1" to """{"tabletName":"OpenPanel","wallpaperId":"mist","clockStyle":"digital","inactivityTimeoutMinutes":60}""",
                "openpanel.quizzes.v1" to """[{"name":"Numbers","reward":5,"questions":[{"q":"2 + 2?","answers":["3","4"],"correct":1}]}]""",
                "openpanel.earned-time.v1" to SessionTime.localDay(System.currentTimeMillis()).let { """{"day":"$it","minutes":0,"awardedMinutes":0,"claims":[]}""" },
                "openpanel.time-limits.v1" to """{"weekdayMinutes":30,"weekendMinutes":30,"earnedCapMinutes":60}""",
                "openpanel.time-usage.v1" to SessionTime.encodeUsage(SessionTime.initialUsage(System.currentTimeMillis())),
            ))
            runtime.store.updateState(mapOf("openpanel.kid-pin.v1" to null,
                "openpanel.time-usage.v1" to SessionTime.encodeUsage(SessionTime.initialUsage(System.currentTimeMillis())))) { }
            runtime.unlockKid()
            runtime.releaseActivitySessions()
        }
        fun usage() = runBlocking { JSONObject(runtime.store.snapshot().values["openpanel.time-usage.v1"] ?: "{}") }
        fun await(check: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 15_000
            while (!check() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100)
            if (!check()) {
                val folder = File(context.getExternalFilesDir(null), "native-time").apply { mkdirs() }
                device.takeScreenshot(File(folder, "failure.png"))
                device.dumpWindowHierarchy(File(folder, "failure.xml"))
            }
            assertTrue("Native time state did not settle", check())
        }
        fun capture(name: String) {
            val folder = File(context.getExternalFilesDir(null), "native-time").apply { mkdirs() }
            device.dumpWindowHierarchy(File(folder, "$name.xml"))
            assertTrue(device.takeScreenshot(File(folder, "$name.png")))
        }
        // Runtime flow uses accessibility actions: compat-letterbox offsets can drop injected taps.
        // NativeSessionScreenTest separately exercises touch and D-pad dispatch for these screens.
        fun clickText(text: String) = compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick) { click -> assertTrue(click()) }
        fun submitRecovery(value: String) {
            // Compose actions synchronize reopened fields and avoid recycled accessibility IDs.
            compose.onNode(hasSetTextAction()).performTextReplacement(value)
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            clickText("Verify")
        }
        fun awaitText(text: String) {
            compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
        fun enterPin(value: String) {
            value.forEach { compose.onNodeWithContentDescription(it.toString()).performScrollTo().assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick) { click -> assertTrue(click()) } }
        }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            try {
                runtime.setActivityPaused(false)
                await { usage().optLong("usedMs") > 1000 }
                runBlocking {
                    val repository = NativeQuizRepository(runtime.store)
                    assertNotNull(repository.resumeBreak(QuizBreakClock.current()?.generation() ?: 0))
                }
                await {
                    val saved = runBlocking { runtime.store.snapshot() }
                    saved.values["openpanel.quiz-break-session.v1"] == null && JSONObject(saved.values["openpanel.quiz-state.v1"] ?: "{}").isNull("breakActive")
                }
                runtime.setMediaPresented(true)
                val screenOff = PanelRuntime::class.java.getDeclaredField("screenOff").apply { isAccessible = true }.get(runtime) as Runnable
                screenOff.run()
                assertFalse("A presented native player must suppress the no-PIN screen-off saver",
                    PanelRuntime::class.java.getDeclaredField("kidSleeping").apply { isAccessible = true }.getBoolean(runtime))
                runtime.setMediaPresented(false)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
                runBlocking {
                    runtime.store.updateState(mapOf("openpanel.time-limits.v1" to """{"weekdayMinutes":0,"weekendMinutes":0,"earnedCapMinutes":60}""")) { }
                }
                await { TimeGuardController.get(context).currentBudgetMs() == -1L }
                runBlocking {
                    runtime.store.updateState(mapOf("openpanel.time-limits.v1" to """{"weekdayMinutes":30,"weekendMinutes":30,"earnedCapMinutes":60}""")) { }
                }
                await { TimeGuardController.get(context).currentBudgetMs() > 0 }
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                runBlocking { assertTrue(runtime.pin.verifyAdmin("9876")) }
                runtime.pin.allowRenewal()
                runtime.settingsRoute.value = NativeSettingsRoute(open = true, section = "wifi")
                val inactivity = PanelRuntime::class.java.getDeclaredField("lastActivity").apply { isAccessible = true }
                runBlocking {
                    runtime.store.updateState(mapOf("openpanel.adminSettings.v1" to """{"tabletName":"OpenPanel","wallpaperId":"mist","clockStyle":"date","inactivityTimeoutMinutes":1}""")) { }
                }
                inactivity.setLong(runtime, SystemClock.elapsedRealtime() - 61_000)
                assertTrue(device.wait(Until.hasObject(By.desc("Wake tablet")), 15_000))
                assertFalse("Sleep must close Settings", runtime.settingsRoute.value.open)
                assertFalse(runtime.pin.adminSessionActive())
                capture("screensaver")
                device.findObject(By.desc("Wake tablet")).click()
                await { runtime.gate.surface.value != SessionSurface.Sleep }
                runBlocking {
                    val current = SessionTime.decodeUsage(runtime.store.snapshot().values["openpanel.time-usage.v1"], System.currentTimeMillis())
                    runtime.store.updateState(mapOf("openpanel.time-usage.v1" to SessionTime.encodeUsage(current.copy(usedMs = 25 * 60_000, warned = false)))) { }
                }
                assertTrue(device.wait(Until.hasObject(By.text("5 minutes left")), 15_000))
                capture("five-minute-warning")
                runBlocking {
                    val current = SessionTime.decodeUsage(runtime.store.snapshot().values["openpanel.time-usage.v1"], System.currentTimeMillis())
                    runtime.store.updateState(mapOf("openpanel.time-usage.v1" to SessionTime.encodeUsage(current.copy(usedMs = 30 * 60_000)))) { }
                }
                awaitText("Time’s up")
                assertTrue(device.wait(Until.gone(By.text("5 minutes left")), 5_000))
                capture("daily-limit")
                clickText("Quiz")
                awaitText("Numbers")
                clickText("Numbers")
                awaitText("2 + 2?")
                clickText("4")
                awaitText("You earned 5 minutes.")
                capture("quiz-reward")
                awaitText("Done")
                clickText("Done")
                await { runtime.gate.surface.value == SessionSurface.Home }
                runBlocking {
                    val current = SessionTime.decodeUsage(runtime.store.snapshot().values["openpanel.time-usage.v1"], System.currentTimeMillis())
                    runtime.store.updateState(mapOf("openpanel.time-usage.v1" to SessionTime.encodeUsage(current.copy(usedMs = 35 * 60_000)))) { }
                }
                awaitText("Time’s up")
                clickText("Admin")
                awaitText("Enter Admin PIN")
                runBlocking { assertTrue("Recovery fixture must match its stored answer", runtime.pin.verifyAdminAnswer("9876")) }
                runtime.pin.clearAdminSession()
                capture("time-admin")
                clickText("Forgot PIN?")
                awaitText("Reset PIN")
                capture("time-recovery")
                submitRecovery("wrong")
                awaitText("That answer doesn't match.")
                submitRecovery("9876")
                awaitText("Set a 4-digit PIN")
                clickText("Cancel")
                await { runtime.gate.surface.value == SessionSurface.TimeLock }
                assertFalse("Cancelling PIN reset must revoke its recovery grant", runtime.pin.adminSessionActive())
                clickText("Admin")
                awaitText("Forgot PIN?")
                clickText("Forgot PIN?")
                assertTrue(device.wait(Until.hasObject(By.clazz("android.widget.EditText")), 5_000))
                submitRecovery("9876")
                awaitText("Set a 4-digit PIN")
                enterPin("9876")
                awaitText("Re-enter to confirm")
                enterPin("1111")
                awaitText("PINs do not match.")
                enterPin("9876")
                awaitText("Re-enter to confirm")
                enterPin("9876")
                awaitText("Add 15 minutes")
                capture("override")
                runBlocking {
                    val current = SessionTime.decodeUsage(runtime.store.snapshot().values["openpanel.time-usage.v1"], System.currentTimeMillis())
                    runtime.store.updateState(mapOf("openpanel.time-usage.v1" to SessionTime.encodeUsage(current.copy(extraMs = 15 * 60_000)))) { }
                }
                await { runtime.gate.surface.value == SessionSurface.Home && !runtime.timeOverrideOpen() && !runtime.pin.adminSessionActive() }
                runBlocking {
                    val current = SessionTime.decodeUsage(runtime.store.snapshot().values["openpanel.time-usage.v1"], System.currentTimeMillis())
                    runtime.store.updateState(mapOf("openpanel.time-usage.v1" to SessionTime.encodeUsage(current.copy(extraMs = 0)))) { }
                }
                awaitText("Time’s up")
                clickText("Admin")
                awaitText("Enter Admin PIN")
                enterPin("9876")
                awaitText("Add 15 minutes")
                clickText("Add 15 minutes")
                await { usage().optLong("extraMs") >= 15 * 60_000 }
                runBlocking { assertTrue(runtime.pin.verifyAdmin("9876")) }
                runtime.openTimeOverride()
                PanelRuntime::class.java.getDeclaredField("nativeOverrideUntil").apply { isAccessible = true }
                    .setLong(runtime, SystemClock.elapsedRealtime() - 1)
                assertFalse(runtime.timeOverrideOpen())
                assertFalse(runtime.pin.adminSessionActive())
                runBlocking {
                    try { runtime.addFifteenMinutes(); fail("An expired override must require Admin") }
                    catch (_: AdminAuthRequired) { }
                    val current = SessionTime.decodeUsage(runtime.store.snapshot().values["openpanel.time-usage.v1"], System.currentTimeMillis())
                    runtime.store.updateState(mapOf("openpanel.time-usage.v1" to SessionTime.encodeUsage(current.copy(overrideUntil = 0)))) { }
                    val minute = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
                    fun clock(value: Int) = "%02d:%02d".format((value + 1440) % 1440 / 60, (value + 1440) % 60)
                    runtime.store.updateState(mapOf("openpanel.time-limits.v1" to JSONObject().put("weekdayMinutes", 30)
                        .put("weekendMinutes", 30).put("downtimeEnabled", true).put("start", clock(minute - 1)).put("end", clock(minute + 60)).toString())) { }
                }
                awaitText("Bedtime")
                assertFalse(device.hasObject(By.text("Quiz")))
                capture("bedtime")
                clickText("Admin")
                awaitText("Enter Admin PIN")
                enterPin("9876")
                awaitText("End lock for today")
                clickText("End lock for today")
                await { usage().optBoolean("endedForDay") }
                assertTrue(usage().optBoolean("endedForDay"))
                assertFalse(runtime.pin.adminSessionActive())
                // The actual screen-off listener must lock to a kid PIN, and a tap cannot dismiss it.
                runBlocking {
                    assertTrue(runtime.pin.verifyAdmin("9876"))
                    runtime.pin.setKidPin("1234")
                }
                device.sleep()
                device.wakeUp()
                awaitText("Enter PIN")
                assertFalse(runtime.wakeScreensaver())
                device.click(8, 8)
                assertTrue(device.hasObject(By.text("Enter PIN")))
                capture("pin-on-wake")
                enterPin("1234")
                await { runtime.gate.surface.value == SessionSurface.Home }
                assertFalse(runtime.pin.adminSessionActive())
                runBlocking {
                    runtime.store.updateState(mapOf("openpanel.adminSettings.v1" to """{"lockScreenEnabled":false,"inactivityTimeoutMinutes":1}""")) { }
                }
                device.sleep()
                device.wakeUp()
                await { runtime.gate.surface.value == SessionSurface.Home }
                assertFalse(device.hasObject(By.text("Enter PIN")))
            } catch (failure: Throwable) {
                capture("scenario-failure")
                throw failure
            }
        }
    }
}
