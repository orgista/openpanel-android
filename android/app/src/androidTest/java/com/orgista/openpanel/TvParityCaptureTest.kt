package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

/**
 * Renders every native TV screen and state that has a reference in docs/reference/webview-ui/tv at the
 * emulator's 1920x1080 / density 320 and writes PNGs to files/tv-parity (the pairing script pulls them).
 * This is a review aid, not a regression gate; it asserts nothing about pixels.
 */
class TvParityCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val out = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "tv-parity").apply { mkdirs() }
    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var contentSet = false

    private fun show(block: @Composable () -> Unit) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            compose.activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        if (!contentSet) { contentSet = true; compose.setContent { key(content) { content?.invoke() } } }
        compose.runOnIdle { content = block }
        compose.waitForIdle()
    }
    /** Same wrapping as the hosts: Home scales itself, Session, Settings and Admin sit in the 1600 dp TV canvas. */
    private fun tv(block: @Composable () -> Unit) = show { NativeWindowBars(); androidx.compose.material3.MaterialTheme { NativeTvCanvas(block) } }
    private fun shoot(name: String) {
        compose.waitForIdle(); Thread.sleep(400); compose.waitForIdle()
        // Dialogs and menus add a second compose root; then take the whole display instead.
        val image = try { compose.onRoot().captureToImage().asAndroidBitmap() } catch (e: AssertionError) { InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() }
        java.io.FileOutputStream(java.io.File(out, "$name.png")).use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun press(key: Key, times: Int = 1) = repeat(times) { compose.onRoot().performKeyInput { pressKey(key) }; compose.waitForIdle() }
    private fun apps(vararg names: String) = names.map { HomeTile(it.lowercase(), it, "example.${it.lowercase()}") }
    private fun home(state: HomeState) = show { NativeWindowBars(); NativeHomeScreen(state, true, onLaunch = {}, onSettings = {}) }

    @Test fun home() {
        val base = HomeState(loading = false, tabletName = "OpenPanel", wifi = "Sample Wi-Fi", bluetooth = "On", battery = "")
        val quiz = HomeTile("quiz", "Quiz", kind = "learning", action = HomeAction.Quiz)
        val library = HomeTile("library:book", "A book", kind = "library", action = HomeAction.Publication("book"))
        home(base.copy(sections = listOf(HomeSection("apps", "Apps & Games", apps("Drawing", "Learning")), HomeSection("learning", "Learning", listOf(quiz)))))
        shoot("home-apps")
        press(Key.DirectionDown); shoot("home-apps-down")
        home(base.copy(sections = listOf(HomeSection("apps", "Apps & Games", apps("Drawing", "Learning", "Music", "Maps", "Photos", "Clock", "Camera", "Notes")),
            HomeSection("books", "Books & Audio", listOf(library)))))
        shoot("home-many")
        press(Key.DirectionRight, 2); shoot("home-many-right")
        home(base.copy(sections = emptyList())); shoot("home-empty-all")
        home(base.copy(sections = listOf(HomeSection("learning", "Learning", listOf(quiz))))); shoot("home-empty-apps")
    }

    @Test fun lockAndPin() {
        tv { NativeKidLockScreen(clock = "3:55 AM", identity = "OpenPanel", remoteMode = true, onComplete = {}, onAdmin = {}, onCancel = {}) }
        shoot("kid-pin")
        press(Key.DirectionRight); press(Key.DirectionDown); shoot("kid-pin-focus")
        tv { NativeKidLockScreen(clock = "3:55 AM", identity = "OpenPanel", admin = true, remoteMode = true, onComplete = {}, onAdmin = {}, onCancel = {}) }
        shoot("lock-admin-pin")
        tv { NativeKidLockScreen(clock = "3:55 AM", identity = "OpenPanel", admin = true, remoteMode = true, error = "Incorrect PIN", onComplete = {}, onAdmin = {}, onCancel = {}) }
        shoot("kid-pin-error")
        tv { NativeKidLockScreen(clock = "3:55 AM", identity = "OpenPanel", remoteMode = true, error = "Try again in 58 s.", onComplete = {}, onAdmin = {}, onCancel = {}) }
        shoot("kid-pin-lockout")
        tv { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(SessionBackground), contentAlignment = androidx.compose.ui.Alignment.Center) { NativePinScreen(title = "Enter Admin PIN", remoteMode = true, onComplete = {}, onCancel = {}, onForgot = {}) } }
        shoot("admin-pin")
        tv { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(SessionBackground), contentAlignment = androidx.compose.ui.Alignment.Center) { NativeKidPinEditor(false, remoteMode = true, onSave = {}, onCancel = {}) } }
        shoot("kid-pin-set")
        for (s in listOf("digital", "date", "analog"))
            tv { NativeScreensaverScreen(clock = "3:55 AM", identity = "OpenPanel", clockStyle = s, remoteMode = true, onWake = {}) }.also { shoot("lock-$s") }
    }

    @Test fun quizAndTimeLock() {
        val sets = listOf(QuizSetChoice("Numbers", 5), QuizSetChoice("Animals", 10))
        tv { NativeQuizScreen(QuizScreenState(sets = sets), remoteMode = true, onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }; shoot("quiz-list")
        val q = QuizScreenState(name = "Numbers", question = "What is 2 + 2?", answers = listOf("3", "4", "5", "22"), questionNumber = 1, questionCount = 3)
        tv { NativeQuizScreen(q, remoteMode = true, onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }; shoot("quiz-question")
        tv { NativeQuizScreen(q.copy(answered = true, correct = false, correctAnswer = "4"), remoteMode = true, onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }; shoot("quiz-wrong")
        tv { NativeQuizScreen(q.copy(earnedMinutes = 5), remoteMode = true, onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }; shoot("quiz-reward")
        tv { NativeQuizScreen(q.copy(earnedMinutes = 0), remoteMode = true, onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }; shoot("quiz-reward-none")
        tv { NativeQuizScreen(q.copy(breakMode = true), remoteMode = true, onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }; shoot("quiz-break")
        tv { NativeTimeLockScreen(false, "Available tomorrow", 0, true, remoteMode = true, onQuiz = {}, onAdmin = {}) }; shoot("time-limit")
        tv { NativeTimeLockScreen(true, "Available at 7:00 AM", 10, true, remoteMode = true, onQuiz = {}, onAdmin = {}) }; shoot("time-bedtime")
        tv { NativeTimeLockScreen(false, "Available tomorrow", 0, true, remoteMode = true, onQuiz = {}, onAdmin = {}, overrideOpen = true) }; shoot("time-override")
    }

    @Test fun settings() {
        val wifi = NativeConnectivityState(networks = listOf(NativeWifiNetwork("Sample Wi-Fi", 80, secured = true, connected = true, canForget = true),
            NativeWifiNetwork("Guest", 50, secured = false), NativeWifiNetwork("Neighbor", 30, secured = true)))
        tv { NativeSettingsContent(PanelState(), wifi, onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, television = true) }; shoot("settings-wifi")
        tv { NativeSettingsContent(PanelState(), NativeConnectivityState(bluetoothEnabled = true, devices = listOf(NativeBtDevice("a", "Sample Speaker", paired = true, connected = true), NativeBtDevice("b", "Sample Remote"))),
            onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, initialTab = "bluetooth", television = true) }; shoot("settings-bluetooth")
        tv { NativeSettingsContent(PanelState(), NativeConnectivityState(), onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, initialTab = "appearance", television = true) }; shoot("settings-appearance")
        tv { NativeSettingsContent(PanelState(), NativeConnectivityState(), onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, initialTab = "weather", television = true) }; shoot("settings-weather")
    }


    /** Full-window screens that the hosts do not put in the TV canvas (YouTube overlay, catalog activity). */
    private fun raw(block: @Composable () -> Unit) = show { NativeWindowBars(); androidx.compose.material3.MaterialTheme { block() } }

    @Test fun settingsExtras() {
        tv { NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(NativeWifiNetwork("Test Network", 80, secured = true, connected = true, canForget = true),
            NativeWifiNetwork("Sample Guest", 50, secured = true))), onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, television = true) }
        compose.onNodeWithText("Browse networks").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        shoot("settings-wifi-list")
        compose.onNodeWithText("Sample Guest").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        shoot("settings-wifi-password")
        compose.onNodeWithContentDescription("Network password").performClick()
        compose.waitUntil(5_000) {
            androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        }
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(500, 5_000)
        val keyboardImage = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.FileOutputStream(java.io.File(out, "settings-wifi-keyboard.png")).use { keyboardImage.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        tv { NativeSettingsContent(PanelState(), NativeConnectivityState(bluetoothEnabled = true), onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, initialTab = "bluetooth", television = true) }
        shoot("settings-bluetooth-empty")
        tv { NativeSettingsContent(PanelState(), NativeConnectivityState(), onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, initialTab = "bluetooth", television = true) }
        shoot("settings-bluetooth-off")
    }

    @Test fun youtube() {
        val channelId = "UCabcdefghijklmnopqrstuv"
        val channel = YouTubeShelfSource("channel:$channelId", "channel", "UU" + channelId.drop(2), channelId, "Science Channel")
        val videos = listOf(YouTubeChannelVideo("aaaaaaaaaaa", "Science Stories", "", "2026-10-31T12:00:00Z", 120), YouTubeChannelVideo("bbbbbbbbbbb", "A Short Clip", "", "2026-10-30T12:00:00Z", 40),
            YouTubeChannelVideo("ccccccccccc", "Space Lesson", "", "2026-10-29T12:00:00Z", 600), YouTubeChannelVideo("ddddddddddd", "Volcano Day", "", "2026-10-28T12:00:00Z", 300))
        val ui = YouTubeBrowserUi(channel).apply { loading = false; this.videos = videos }
        raw { NativeYouTubeChannelBrowser(ui, false, true, {}, {}, {}, { _, _ -> }) }; shoot("youtube-channel")
        press(Key.DirectionRight); shoot("youtube-channel-focus")
        val loading = YouTubeBrowserUi(channel)
        raw { NativeYouTubeChannelBrowser(loading, false, true, {}, {}, {}, { _, _ -> }) }; shoot("youtube-channel-loading")
        val failed = YouTubeBrowserUi(channel).apply { this.loading = false; error = "Could not load this channel." }
        raw { NativeYouTubeChannelBrowser(failed, false, true, {}, {}, {}, { _, _ -> }) }; shoot("youtube-channel-error")
        val empty = YouTubeBrowserUi(channel).apply { this.loading = false }
        raw { NativeYouTubeChannelBrowser(empty, false, true, {}, {}, {}, { _, _ -> }) }; shoot("youtube-channel-empty")
        val player = YouTubePlayerUi(YouTubePlayable("video", "aaaaaaaaaaa", "Science Stories"))
        raw { NativeYouTubePlayerScreen(player, false, false, { m -> androidx.compose.foundation.layout.Box(m.then(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.DarkGray))) }, {}, {}, {}, {}) }
        shoot("youtube-player")
        press(Key.DirectionDown); Thread.sleep(500); shoot("youtube-controls")
        player.related = videos; player.relatedTitle = "More videos"; player.showRelated = true
        Thread.sleep(500); shoot("youtube-more")
        player.showRelated = false
        player.upNext = listOf(YouTubeShelfVideo("ddddddddddd", "Next One", channelId, "Science Channel", duration = 300), YouTubeShelfVideo("eeeeeeeeeee", "Next Two", channelId, "Science Channel", duration = 300))
        player.showUpNext = true
        Thread.sleep(500); shoot("youtube-upnext")
    }

    private class CatalogFixture : CatalogSource {
        override suspend fun catalogs() = listOf(LibraryCatalog("c1", "Sample Library", "https://example.org/opds"))
        override suspend fun savedUrls() = emptySet<String>()
        override suspend fun fetch(url: String) = CatalogPage("Sample Library", url, (1..4).map {
            CatalogEntry("b$it", "A World of Stories $it", listOf("Sample Author"), "A sample story for reading.", null, "https://example.org/b$it.epub", "application/epub+zip", "epub", "open-access") },
            listOf(CatalogLink("New releases", "https://example.org/new", "new")))
        override suspend fun download(entry: CatalogEntry, progress: (Float?) -> Unit) {}
    }

    @Test fun catalog() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val model = CatalogBrowserModel(scope, scope, CatalogFixture(), null).also { it.start() }
        raw { NativeCatalogScreen(model, false) {} }
        Thread.sleep(800); shoot("catalog-list")
        compose.onNodeWithTag("catalog:c1").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        Thread.sleep(1500); shoot("catalog-page")
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun pickers() {
        tv { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF171717)), contentAlignment = androidx.compose.ui.Alignment.TopStart) {
            NativeValuePicker("Weekdays", "0", listOf(NativePickerOption("0", "Off"), NativePickerOption("30", "30 min"), NativePickerOption("60", "1 h"), NativePickerOption("90", "1 h 30 min")), onChange = {}) } }
        shoot("picker-closed")
        compose.onNodeWithContentDescription("Weekdays").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        shoot("picker-open")
        androidx.test.espresso.Espresso.pressBack()
        val times = (0..95).map { index ->
            val hour = index / 4
            val minute = index % 4 * 15
            NativePickerOption("%02d:%02d".format(java.util.Locale.US, hour, minute),
                "%d:%02d %s".format(java.util.Locale.US, (hour % 12).takeIf { it != 0 } ?: 12, minute, if (hour < 12) "AM" else "PM"))
        }
        tv { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF171717)), contentAlignment = androidx.compose.ui.Alignment.BottomStart) {
            NativeValuePicker("From", "20:00", times, onChange = {}) } }
        compose.onNodeWithContentDescription("From").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNode(hasText("8:00 PM") and isSelected()).assertIsFocused()
        shoot("picker-downtime")
        compose.onNode(hasText("8:00 PM") and isSelected()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("8:15 PM").assertIsFocused()
        shoot("picker-downtime-focus")
    }

    private class Disk : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
        private val values = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
        override val data = values
        override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) = transform(values.value).also { values.value = it }
    }

    @Test fun admin() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val store = PanelStore(Disk(), scope, kotlinx.coroutines.flow.MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
        kotlinx.coroutines.runBlocking { store.importWebState(mapOf("openpanel.adminSettings.v1" to "{}", "openpanel.time-limits.v1" to "{}", "openpanel.appMode.v1" to "standalone", "openpanel.diagnostics.v1" to "[]", "openpanel.youtube.v2" to "[]")) }
        val repository = NativeAdminRepository(store, { true })
        for (section in listOf("Apps", "Content", "General", "Health")) {
            tv { val state = store.state.collectAsState().value; NativeAdminScreen(state, repository, {}, initialSection = section) }
            Thread.sleep(1500)
            shoot("admin-" + section.lowercase().replace(' ', '-'))
            val scroller = compose.onAllNodes(hasScrollAction())
            for (i in 1..3) {
                if (scroller.fetchSemanticsNodes().isEmpty()) break
                scroller.onLast().performTouchInput { swipeUp(durationMillis = 300) }
                compose.waitForIdle()
                shoot("admin-" + section.lowercase().replace(' ', '-') + "-scroll-$i")
            }
        }
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
