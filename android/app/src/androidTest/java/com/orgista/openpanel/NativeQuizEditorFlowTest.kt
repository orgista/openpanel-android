package com.orgista.openpanel

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real MainActivity: native Admin create/edit/delete and a kid taking the set (the old web editor is in docs/reference/webview-ui). */
class NativeQuizEditorFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(*buildList {
        add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        add(android.Manifest.permission.ACCESS_FINE_LOCATION)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            add(android.Manifest.permission.BLUETOOTH_CONNECT)
            add(android.Manifest.permission.BLUETOOTH_SCAN)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.NEARBY_WIFI_DEVICES)
    }.toTypedArray())
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private lateinit var activity: MainActivity
    private lateinit var runtime: PanelRuntime
    private val output by lazy { File(context.getExternalFilesDir(null), "quiz-editor").apply { mkdirs() } }
    private val salt = "00000000000000000000000000000000"
    private val adminHash by lazy { NativePinCrypto.derive("9876", salt) }

    private fun capture(name: String) {
        val frames = CountDownLatch(1)
        instrumentation.runOnMainSync { activity.window.decorView.postOnAnimation { activity.window.decorView.postOnAnimation { frames.countDown() } } }
        assertTrue(frames.await(5, TimeUnit.SECONDS))
        SystemClock.sleep(400)
        assertTrue(device.takeScreenshot(File(output, "$name.png")))
        assertEquals(context.packageName, device.currentPackageName)
    }

    private fun visible(selector: BySelector, timeout: Long = 15_000) {
        // UiDevice waits do not advance Compose's test clock.
        compose.waitUntil(timeout) { device.hasObject(selector) }
    }
    private fun text(value: String) = visible(By.text(value))
    private fun click(value: String) { text(value); tap(value) }

    private fun seed() {
        runtime.pin.clearAdminSession()
        runtime.pinRequest.value?.let { runtime.cancelPinRequest(it.requestId) }
        runtime.unlockKid()
        runtime.releaseActivitySessions()
        val calendar = Calendar.getInstance()
        val day = "${calendar.get(Calendar.YEAR)}-${calendar.get(Calendar.MONTH)}-${calendar.get(Calendar.DAY_OF_MONTH)}"
        val values = mapOf(
            "openpanel.admin.v1" to JSONObject().put("salt", salt).put("pinHash", adminHash)
                .put("question", "Fixture question").put("answerHash", adminHash).toString(),
            "openpanel.adminSettings.v1" to """{"tabletName":"OpenPanel","wallpaperId":"mist","clockStyle":"digital","inactivityTimeoutMinutes":60,"weatherEnabled":false,"weatherUnit":"fahrenheit","hiddenAppIds":[],"libraryEnabled":false}""",
            "openpanel.appMode.v1" to "companion",
            "openpanel.standalone.onboarded.v1" to "1",
            "openpanel.time-limits.v1" to """{"weekdayMinutes":0,"weekendMinutes":0,"earnedCapMinutes":60,"quizBreakMinutes":0,"downtimeEnabled":false,"start":"20:00","end":"07:00"}""",
            "openpanel.earned-time.v1" to JSONObject().put("day", day).put("minutes", 0).put("awardedMinutes", 0).put("claims", JSONArray()).toString(),
            "openpanel.quizzes.v1" to """[{"name":"Numbers","reward":5,"questions":[{"q":"What is two plus two?","answers":["3","4"],"correct":1}]}]""",
            "openpanel.quiz-state.v1" to """{"wrongStreak":0,"requirePerfect":false}""",
        )
        assertTrue(context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0).edit()
            .putString("kiosk_admin_verifier", adminHash).putBoolean("kiosk_admin_verifier_set", true).commit())
        runBlocking {
            if (!runtime.store.snapshot().imported) runtime.store.importWebState(values)
            runtime.store.updateState(PanelKeys.web.associateWith { values[it] }) {}
        }
    }

    private fun openAdminContent() {
        visible(By.desc("Open settings"))
        compose.onNodeWithContentDescription("Open settings").performClick()
        run {
            visible(By.desc("Native settings"), 10_000)
            click("Admin")
            visible(By.text("Enter Admin PIN"), 10_000)
            for (digit in listOf("9", "8", "7", "6")) {
                visible(By.desc(digit), 5_000)
                compose.onNodeWithContentDescription(digit).performClick()
            }
            click("Content")
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Add quiz"))
        }
    }

    private fun field(description: String, value: String) =
        compose.onNodeWithContentDescription(description).performScrollTo().performTextReplacement(value)
    /** Closing the keyboard animates the window inset (imePadding); click only once the target stops moving. */
    private fun settledClick(node: SemanticsNodeInteraction) {
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        node.performScrollTo()
        var last: androidx.compose.ui.geometry.Rect? = null
        compose.waitUntil(5_000) {
            val now = node.fetchSemanticsNode().boundsInWindow
            (now == last).also { last = now; if (!it) SystemClock.sleep(100) }
        }
        node.performScrollTo().performClick()
    }
    private fun tap(label: String) = settledClick(compose.onNode(hasText(label) and hasClickAction()))
    private fun choose(question: Int, answer: Int) {
        settledClick(compose.onNodeWithContentDescription("Question $question correct answer"))
        compose.onNode(hasText("Answer $answer") and hasClickAction()).performClick()
    }
    private fun stored(): List<NativeQuizSet> = runBlocking { NativeQuizRepository(runtime.store).sets() }

    @Test fun createEditDeleteNativelyThenTakeTheSetAsAKid() = withFixture {
        seed()
        openAdminContent()
        compose.onNodeWithText("Numbers").assertIsDisplayed()
        capture("native-quiz-editor-list")
        tap("Add quiz")
        compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Save quiz"))
        compose.onNodeWithContentDescription("Quiz name").performScrollTo()
        capture("native-quiz-editor-draft")
        field("Quiz name", "Animals")
        field("Quiz reward", "10")
        field("Question 1", "Which animal barks?")
        field("Question 1 answer 1", "Cat")
        field("Question 1 answer 2", "Dog")
        choose(1, 2)
        tap("Save quiz")
        compose.waitUntil(5_000) { stored().any { it.name == "Animals" } }
        assertEquals(NativeQuizSet("Animals", 10, listOf(NativeQuizQuestion("Which animal barks?", listOf("Cat", "Dog"), 1))), stored()[1])
        capture("native-quiz-editor-created")

        tap("Animals")
        field("Quiz reward", "12")
        tap("Save quiz")
        compose.waitUntil(5_000) { stored().firstOrNull { it.name == "Animals" }?.reward == 12 }

        tap("Add quiz")
        field("Quiz name", "Colors")
        field("Question 1", "Which is a color?")
        field("Question 1 answer 1", "Blue")
        field("Question 1 answer 2", "Chair")
        choose(1, 1)
        tap("Save quiz")
        compose.waitUntil(5_000) { stored().any { it.name == "Colors" } }
        compose.onNodeWithContentDescription("Remove Colors").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Confirm removing Colors").performClick()
        compose.waitUntil(5_000) { stored().none { it.name == "Colors" } }
        assertEquals(listOf("Numbers", "Animals"), stored().map { it.name })
        assertTrue("PanelStore must hold the native edit", runBlocking { runtime.store.snapshot().values.getValue("openpanel.quizzes.v1") }.contains("\"reward\":12"))

        compose.onNodeWithContentDescription("Close settings").performClick()
        visible(By.desc("Open settings"), 10_000)
        // Home's Quiz entry (shown only beside a time summary) opens the same native quiz.
        runtime.openHomeQuiz()
        visible(By.textContains("Animals"), 10_000)
        assertFalse(device.hasObject(By.textContains("Colors")))
        capture("native-kid-quiz-list")
        settledClick(compose.onNode(hasText("Animals", substring = true) and hasClickAction()))
        text("Which animal barks?")
        click("Dog")
        text("You earned 12 minutes.")
        capture("native-kid-quiz-reward")
        val earned = runBlocking { JSONObject(runtime.store.snapshot().values.getValue("openpanel.earned-time.v1")) }
        assertEquals(12, earned.getInt("minutes"))
        assertTrue(earned.getJSONArray("claims").toString().contains("quiz:Animals"))
    }

    private fun withFixture(block: () -> Unit) {
        assertTrue("Emulator only", android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk"))
        val prefs = context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0)
        val oldVerifier = prefs.getString("kiosk_admin_verifier", null)
        val oldEverSet = prefs.getBoolean("kiosk_admin_verifier_set", false)
        val oldMode = KioskState.getMode(context)
        val automation = Configurator.getInstance()
        val oldIdleTimeout = automation.waitForIdleTimeout
        automation.waitForIdleTimeout = 0
        try {
            KioskState.setMode(context, "companion")
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)).use {
                instrumentation.runOnMainSync {
                    activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().single()
                }
                runtime = PanelRuntime.get(context)
                val oldState = runBlocking { runtime.store.snapshot() }
                try { block() }
                catch (error: Throwable) {
                    device.takeScreenshot(File(output, "failure.png"))
                    device.dumpWindowHierarchy(File(output, "failure-ui.xml"))
                    throw error
                } finally {
                    runtime.pin.clearAdminSession()
                    runtime.pinRequest.value?.let { runtime.cancelPinRequest(it.requestId) }
                    runBlocking {
                        runtime.store.updateState(PanelKeys.web.associateWith { oldState.values[it] }) {}
                        runtime.store.flushActivity()
                    }
                    prefs.edit().putString("kiosk_admin_verifier", oldVerifier).putBoolean("kiosk_admin_verifier_set", oldEverSet).commit()
                    instrumentation.runOnMainSync { activity.finish() }
                }
            }
        } finally {
            KioskState.setMode(context, oldMode)
            automation.waitForIdleTimeout = oldIdleTimeout
        }
    }
}
