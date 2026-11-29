package com.orgista.openpanel

import android.content.Intent
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import androidx.test.rule.GrantPermissionRule
import java.io.File

class NativeHomeAbsentWebTest {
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
    private val viewport = InstrumentationRegistry.getArguments().getString("viewport", "tablet")

    @Test fun homeAndPublicSettingsWorkAfterBridgeAndWebViewAreRemoved() {
        KioskState.setMode(context, KioskState.MODE_STANDALONE)
        KioskState.setEnabled(context, false)
        val runtime = PanelRuntime.get(context)
        ManagedSettingsFile.accept(null)
        val managedFile = File(context.getExternalFilesDir(null), "openpanel-managed.json")
        managedFile.delete()
        val alias = android.content.ComponentName(instrumentation.context.packageName, "com.orgista.openpanel.ParentGateBrowser")
        setFixtureAlias(alias, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        val salt = "00000000000000000000000000000000"
        val hash = NativePinCrypto.derive("9876", salt)
        context.getSharedPreferences(NotificationBlockPolicy.PREFS, 0).edit()
            .putString("kiosk_admin_verifier", hash).commit()
        runBlocking {
            runtime.store.importWebState(mapOf(
                "openpanel.appMode.v1" to "companion",
                "openpanel.admin.v1" to JSONObject().put("salt", salt).put("pinHash", hash)
                    .put("question", "Fixture question").put("answerHash", hash).toString(),
                "openpanel.admin.throttle.v1" to """{"failed":0,"lockedUntil":0}""",
                "openpanel.adminSettings.v1" to """{"tabletName":"OpenPanel","wallpaperId":"mist","weatherEnabled":false,"inactivityTimeoutMinutes":60}""",
                "openpanel.time-limits.v1" to """{"weekdayMinutes":0,"weekendMinutes":0,"downtimeEnabled":false,"quizBreakMinutes":0}""",
            ))
        }
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                fun hasWebView(view: android.view.View): Boolean = view is android.webkit.WebView ||
                    view is ViewGroup && (0 until view.childCount).any { hasWebView(view.getChildAt(it)) }
                assertFalse("Native-only startup must not contain a WebView", hasWebView(activity.window.decorView))
                activity.onHomeSurfaceChanged()
            }
            try {
                assertTrue("Native Home did not render without a bridge", device.wait(Until.hasObject(By.desc("Open settings")), 15_000))
                capture("startup")
                assertTrue(device.wait(Until.gone(By.desc("Starting OpenPanel")), 8_000))
                capture("home")
                assertEquals(KioskState.MODE_COMPANION, KioskState.getMode(context))
                assertFalse(KioskState.isEnabled(context))
                assertTrue(runtime.nativeManagedReady.value)
                assertFalse("Legacy WebView fallback must be hidden from accessibility", device.hasObject(By.textContains("WebView")))
                val activityBeforeSettings = runtime.lastUserActivity.value
                device.pressDPadRight()
                activate(device.findObject(By.desc("Open settings")))
                assertTrue("Native activity must reset idle without a pointer event", runtime.lastUserActivity.value > activityBeforeSettings)
                expectText(if (viewport == "tv") "Admin Mode" else "Appearance")
                assertNull("Public settings must not request a PIN", runtime.pinRequest.value)
                for (tab in if (viewport == "tv") listOf("Bluetooth", "Wi-Fi") else listOf("Bluetooth", "Appearance", "Weather", "Wi-Fi")) {
                    activate(device.findObject(By.text(tab)))
                    when (tab) {
                        "Bluetooth" -> expectDescription("Bluetooth enabled")
                        "Appearance" -> expectDescription("Block Hills")
                        "Weather" -> expectDescription("Show weather")
                    }
                    capture("settings-${tab.lowercase().replace(' ', '-')}")
                    assertNull("$tab must remain public", runtime.pinRequest.value)
                }
                activate(device.findObject(By.text(if (viewport == "tv") "Admin Mode" else "Admin")))
                expectText("Enter Admin PIN")
                device.pressBack()
                expectText(if (viewport == "tv") "Admin Mode" else "Appearance")
                assertNull(runtime.pinRequest.value)
                assertFalse(runtime.pin.adminSessionActive())
                activate(device.findObject(By.text(if (viewport == "tv") "Admin Mode" else "Admin")))
                expectText("Enter Admin PIN")
                enterPin("9876")
                expectText("Allowed Applications")
                assertTrue(runtime.settingsRoute.value.admin)
                capture("settings-admin")
                if (!device.hasObject(By.text("Exit Admin"))) activate(device.findObject(By.text("Sections")))
                activate(waitText("Exit Admin"))
                expectText(if (viewport == "tv") "Admin Mode" else "Appearance")
                assertFalse(runtime.settingsRoute.value.admin)
                assertFalse(runtime.pin.adminSessionActive())
                device.pressBack()
                assertTrue("Home did not return", device.wait(Until.hasObject(By.desc("Open settings")), 8_000))
                for ((label, section) in listOf("Wi-Fi" to "wifi", "Bluetooth" to "bluetooth")) {
                    activate(device.findObject(By.descStartsWith(label)))
                    expectText(if (viewport == "tv") "Admin Mode" else "Appearance")
                    assertEquals(section, runtime.settingsRoute.value.section)
                    assertNull(runtime.pinRequest.value)
                    device.pressBack()
                    assertTrue(device.wait(Until.hasObject(By.desc("Open settings")), 8_000))
                }
                // Weather is off in the fixture: native Home reads that from PanelStore, with no web snapshot.
                assertFalse(device.hasObject(By.descStartsWith("Weather:")))
                scenario.onActivity { owner ->
                    val probe = AppLauncher::class.java.getDeclaredMethod("kioskEscapePackages", android.content.Context::class.java).apply { isAccessible = true }
                    assertTrue("Fixture must be classified as requiring parent approval", (probe.invoke(null, owner) as Set<*>).contains(instrumentation.context.packageName))
                }
                val tile = device.wait(Until.findObject(By.desc("Open Approved app")), 8_000)
                assertNotNull("Parent-gated fixture missing", tile)
                openFixture()
                capture("ask-parent")
                activate(device.wait(Until.findObject(By.descStartsWith("Wi-Fi")), 8_000))
                expectText(if (viewport == "tv") "Admin Mode" else "Appearance")
                assertNull("Wi-Fi must remain available during parent authentication", runtime.pinRequest.value)
                assertFalse(runtime.pin.adminSessionActive())
                device.pressBack()
                assertTrue(device.wait(Until.hasObject(By.desc("Open settings")), 8_000))
                openFixture()
                device.pressBack()
                assertTrue(device.wait(Until.hasObject(By.desc("Open settings")), 8_000))
                assertFalse(runtime.pin.adminSessionActive())
                openFixture()
                activate(waitText("Forgot PIN?"))
                expectText("Reset PIN")
                capture("recovery")
                androidx.test.espresso.intent.Intents.init()
                try {
                    androidx.test.espresso.intent.Intents.intending(androidx.test.espresso.intent.matcher.IntentMatchers.hasAction(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH))
                        .respondWith(android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,
                            Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS, arrayListOf("incorrect answer"))))
                    activate(device.wait(Until.findObject(By.desc("Answer by voice")), 8_000))
                    expectText("incorrect answer")
                } finally { androidx.test.espresso.intent.Intents.release() }
                activate(waitText("Verify"))
                expectText("That answer doesn't match.")
                activate(waitText("Back"))
                expectText("Enter Admin PIN")
                enterPin("0000")
                expectText("Incorrect PIN.")
                capture("ask-parent-error")
                enterPin("9876")
                expectText("Return to panel")
                assertFalse("Launch grant must be single-use", runtime.pin.adminSessionActive())
                activate(device.findObject(By.text("Return to panel")))
                assertTrue(device.wait(Until.hasObject(By.desc("Open settings")), 8_000))
                openFixture()
                activate(waitText("Forgot PIN?"))
                expectText("Reset PIN")
                device.findObject(By.clazz("android.widget.EditText")).apply { click(); text = "9876" }
                expectText("9876")
                activate(requireNotNull(device.wait(Until.findObject(By.desc("Done")), 8_000)))
                expectText("Set a New PIN")
                enterPin("9876")
                expectText("Confirm New PIN")
                enterPin("9876")
                expectText("Return to panel")
                assertFalse(runtime.pin.adminSessionActive())
                activate(device.findObject(By.text("Return to panel")))
                assertTrue(device.wait(Until.hasObject(By.desc("Open settings")), 8_000))
                runtime.store.reportSaveError()
                expectText("Could not save. Please try again.")
                capture("save-error")
                runBlocking { runtime.store.updateState(mapOf("openpanel.adminSettings.v1" to """{"tabletName":"OpenPanel","wallpaperId":"slate"}""")) { } }
                assertTrue(device.wait(Until.gone(By.text("Could not save. Please try again.")), 8_000))
                val saved = runBlocking { runtime.store.snapshot() }
                assertEquals("slate", HomeRepository(context).read(HomeSnapshot.withPanel(JSONObject(), saved), saved).wallpaperId)
                capture("wallpaper")
                managedFile.writeText("""{"version":2,"tablet":{"name":"Managed Home","icon":"rocket"},"seasons":[{"name":"Spring","from":"01-01","wallpapers":["sage"]}]}""")
                NativeManagedConfigRepository(context).refresh()
                var compactHeader = false
                scenario.onActivity {
                    val config = it.resources.configuration
                    compactHeader = config.screenWidthDp < 600 || HomeLayoutPolicy.television(
                        config.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION,
                        BuildConfig.DEBUG, config.screenWidthDp, config.screenHeightDp)
                    it.onHomeSurfaceChanged()
                }
                assertEquals("Managed Home", HomeRepository(context).read(HomeSnapshot.withPanel(JSONObject(), saved), saved).tabletName)
                if (!compactHeader) expectText("Managed Home")
                capture("managed-home")
                managedFile.writeText("""{"version":2,"apps":{"allowed":[]},"tablet":{"name":"Managed Home"}}""")
                NativeManagedConfigRepository(context).refresh()
                runBlocking { runtime.store.updateState(mapOf("openpanel.quizzes.v1" to "[]", "openpanel.youtube.v1" to "[]")) { } }
                scenario.onActivity { it.onHomeSurfaceChanged() }
                assertTrue(device.wait(Until.gone(By.desc("Open Approved app")), 8_000))
                capture("empty-home")
            } finally {
                capture("last-state")
                val output = File(context.getExternalFilesDir(null), "homewire").apply { mkdirs() }
                device.dumpWindowHierarchy(File(output, "last-state.xml"))
                setFixtureAlias(alias, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                managedFile.delete()
                ManagedSettingsFile.accept(null)
                runtime.pin.clearAdminSession()
            }
        }
    }

    private fun activate(control: androidx.test.uiautomator.UiObject2) {
        val description = control.contentDescription.orEmpty()
        val text = control.text.orEmpty()
        val owner = control.applicationPackage
        clearAccessibilityCache()
        fun find(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
            if (node.packageName?.toString() == owner && (description.isNotEmpty() && node.contentDescription?.toString() == description ||
                description.isEmpty() && text.isNotEmpty() && node.text?.toString() == text)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { find(it)?.let { match -> return match } }
            return null
        }
        val roots = listOfNotNull(instrumentation.uiAutomation.rootInActiveWindow) + instrumentation.uiAutomation.windows.sortedByDescending { it.layer }.mapNotNull { it.root }
        var action = requireNotNull(roots.asSequence().mapNotNull { find(it) }.firstOrNull()) { "Native control missing: $description $text" }
        while (!action.isClickable && action.actionList.none { it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK })
            action = requireNotNull(action.parent) { "Native control has no click action: $description $text" }
        assertTrue("Native accessibility activation: $description $text", action.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun enterPin(value: String) {
        for (digit in value) {
            val query = By.desc(digit.toString()).pkg(context.packageName)
            val deadline = android.os.SystemClock.elapsedRealtime() + 8_000
            var key: androidx.test.uiautomator.UiObject2? = null
            do {
                awaitNativeFrame()
                key = device.findObject(query)
                if (key == null) device.findObjects(By.scrollable(true).pkg(context.packageName)).forEach {
                    it.scroll(androidx.test.uiautomator.Direction.DOWN, .6f)
                }
            } while (key == null && android.os.SystemClock.elapsedRealtime() < deadline)
            activate(requireNotNull(key) { "PIN key $digit must be accessible" })
        }
    }

    private fun expectDescription(value: String): androidx.test.uiautomator.UiObject2 {
        val deadline = android.os.SystemClock.elapsedRealtime() + 8_000
        do {
            awaitNativeFrame()
            device.findObject(By.desc(value).pkg(context.packageName))?.let { return it }
            Thread.sleep(100)
        } while (android.os.SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Expected control is not visible: $value")
    }

    private fun expectText(value: String): androidx.test.uiautomator.UiObject2 {
        val deadline = android.os.SystemClock.elapsedRealtime() + 8_000
        val owner = if (value == "Return to panel") instrumentation.context.packageName else context.packageName
        do {
            awaitNativeFrame()
            device.findObject(By.text(value).pkg(owner))?.let { return it }
            Thread.sleep(100)
        } while (android.os.SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Expected text is not visible: $value")
    }

    private fun waitText(value: String): androidx.test.uiautomator.UiObject2 {
        val query = By.text(value).pkg(context.packageName)
        for (direction in listOf(androidx.test.uiautomator.Direction.DOWN, androidx.test.uiautomator.Direction.UP)) {
            repeat(6) {
                awaitNativeFrame()
                device.findObject(query)?.let { return it }
                val scrollable = device.findObjects(By.scrollable(true).pkg(context.packageName))
                for (view in scrollable) {
                    view.scroll(direction, .8f)
                    awaitNativeFrame()
                    device.findObject(query)?.let { return it }
                }
            }
        }
        return expectText(value)
    }

    private fun clearAccessibilityCache() {
        if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
    }

    private fun setFixtureAlias(alias: android.content.ComponentName, state: Int) {
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.CHANGE_COMPONENT_ENABLED_STATE")
        try {
            context.packageManager.setComponentEnabledSetting(alias, state, android.content.pm.PackageManager.DONT_KILL_APP)
            assertEquals("Fixture component state", state, context.packageManager.getComponentEnabledSetting(alias))
        } finally { instrumentation.uiAutomation.dropShellPermissionIdentity() }
    }

    private fun openFixture() {
        activate(device.wait(Until.findObject(By.desc("Open Approved app")), 8_000))
        if (!device.wait(Until.hasObject(By.text("Ask a parent")), 1_500)) {
            activate(device.wait(Until.findObject(By.desc("Open Approved app")), 3_000))
        }
        expectText("Ask a parent")
    }

    private fun awaitNativeFrame() {
        val frame = java.util.concurrent.CountDownLatch(1)
        instrumentation.runOnMainSync {
            val owner = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()
            if (owner == null) frame.countDown()
            else owner.window.decorView.postOnAnimation { owner.window.decorView.postOnAnimation { frame.countDown() } }
        }
        assertTrue("Native frame did not commit", frame.await(5, java.util.concurrent.TimeUnit.SECONDS))
        clearAccessibilityCache()
    }

    private fun capture(name: String) {
        awaitNativeFrame()
        val output = File(context.getExternalFilesDir(null), "homewire").apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(output, "$viewport-$name.png")))
    }
}
