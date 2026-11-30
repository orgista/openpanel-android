package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.json.JSONObject
import org.junit.Assert.*
import androidx.lifecycle.lifecycleScope
import org.junit.Rule
import org.junit.Test

class NativeOnboardingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { MaterialTheme { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { content() } } }
    }
    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun digits(value: String) { value.forEach { compose.onNodeWithContentDescription(it.toString()).performScrollTo().performClick() } }
    private val permissions = listOf(NativePermissionRow("launcher", "Home launcher", false), NativePermissionRow("admin", "Kiosk admin", true),
        NativePermissionRow("wifi", "Wi-Fi & nearby", true), NativePermissionRow("bluetooth", "Bluetooth", true),
        NativePermissionRow("accessibility", "Accessibility service", false), NativePermissionRow("notifications", "Notification blocking", false),
        NativePermissionRow("overlay", "Display over other apps", false), NativePermissionRow("usage", "Usage access", false),
        NativePermissionRow("write", "Modify system settings", false), NativePermissionRow("battery", "Unrestricted battery", false))
    private val fixtureApps = listOf(NativeAdminApp("one", "Reader", true, false), NativeAdminApp("two", "Notes", true, false), NativeAdminApp("managed", "School", true, true))

    @Test fun modeCardsChooseBothModes() {
        var mode = ""
        show { NativeModeSetupContent(false, false, onChoose = { mode = it }) }
        click("I use ArborXR")
        compose.runOnIdle { assertEquals("companion", mode) }
        click("Standalone")
        compose.runOnIdle { assertEquals("standalone", mode) }
    }
    @Test fun fireModeHasOnlyFireStandalone() {
        var mode = ""
        show { NativeModeSetupContent(false, true, onChoose = { mode = it }) }
        compose.onNodeWithText("I use ArborXR").assertDoesNotExist()
        click("Use Fire standalone")
        compose.runOnIdle { assertEquals("standalone", mode) }
    }
    @Test fun televisionModeIsFocusedAndWorksWithDpad() {
        var mode = ""
        show { NativeModeSetupContent(true, false, onChoose = { mode = it }) }
        compose.onNodeWithText("I use ArborXR").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("standalone", mode) }
        compose.onNodeWithText("Standalone TV").assertIsFocused()
    }
    @Test fun adminPinConfirmsSelectsQuestionAndSaves() {
        var saved: List<String>? = null
        show { NativeOnboardingAdminPinContent(false, false) { pin, confirmation, question, answer -> saved = listOf(pin, confirmation, question, answer); true } }
        digits("4523")
        compose.onNodeWithText("Re-enter to confirm").assertExists()
        digits("4523")
        click(NativeOnboardingPolicy.SECURITY_QUESTIONS[0])
        click(NativeOnboardingPolicy.SECURITY_QUESTIONS[1])
        compose.onNodeWithTag("onboarding-recovery-answer").performScrollTo().performTextInput("Lima")
        click("Save PIN & continue")
        compose.runOnIdle { assertEquals(listOf("4523", "4523", NativeOnboardingPolicy.SECURITY_QUESTIONS[1], "Lima"), saved) }
    }
    @Test fun adminMismatchAndShortAnswerDoNotSave() {
        var saves = 0
        show { NativeOnboardingAdminPinContent(false, false) { _, _, _, _ -> saves++; true } }
        digits("4523"); digits("4524")
        compose.onNodeWithText("Those PINs didn't match. Start again.").assertExists()
        digits("4523"); digits("4523")
        compose.onNodeWithTag("onboarding-recovery-answer").performScrollTo().performTextInput("a")
        click("Save PIN & continue")
        compose.onNodeWithText("Enter a recovery answer you'll remember.").assertExists()
        compose.runOnIdle { assertEquals(0, saves) }
    }
    @Test fun adminCancelClearsDigitsAndCannotDismissSetup() {
        show { NativeOnboardingAdminPinContent(false, false) { _, _, _, _ -> true } }
        digits("45"); click("Cancel")
        compose.onNodeWithText("Set a 4-digit PIN").assertExists()
        compose.onNodeWithContentDescription("0 of 4 PIN digits entered").assertExists()
    }
    @Test fun kidPinCanBeSkippedOrConfirmed() {
        var skipped = 0
        var saved = ""
        show { NativeOnboardingKidPinContent(false, false, onSet = { saved = it; true }, onSkip = { skipped++ }) }
        click("Skip for now")
        compose.runOnIdle { assertEquals(1, skipped) }
        click("Set kid PIN"); digits("6789"); digits("6789")
        compose.runOnIdle { assertEquals("6789", saved) }
    }
    @Test fun permissionsShowLoadingAndRetryWithoutFakeGrants() {
        var error by mutableStateOf<String?>(null)
        var retried = 0
        show { NativeOnboardingPermissionsContent(false, false, null, false, false, error, { retried++ }, {}, {}, {}) }
        compose.onNodeWithText("Checking permissions…").assertExists()
        compose.runOnIdle { error = "Could not load this device. Try again." }
        click("Retry")
        compose.runOnIdle { assertEquals(1, retried) }
    }
    @Test fun everyPermissionGrantAndKeyguardReadBack() {
        var device by mutableStateOf(NativeAdminDevice(owner = true, permissions = permissions))
        var disabled by mutableStateOf(false)
        val granted = mutableSetOf<String>()
        var continued = 0
        show { NativeOnboardingPermissionsContent(false, false, device, disabled, false, null, {}, { key ->
            granted.add(key); device = device.copy(permissions = device.permissions.map { if (it.key == key) it.copy(granted = true) else it })
        }, { disabled = it }, { continued++ }) }
        permissions.filter { !it.granted }.forEach { row -> compose.onNodeWithContentDescription("Grant ${row.title}").performScrollTo().performClick() }
        compose.onNodeWithContentDescription("Hide lock screen").performScrollTo().performClick().assertIsOn()
        click("Continue")
        compose.runOnIdle { assertEquals(permissions.filter { !it.granted }.map { it.key }.toSet(), granted); assertTrue(disabled); assertEquals(1, continued) }
        compose.onAllNodesWithText("✓ Done").assertCountEquals(10)
    }
    @Test fun managedAndTelevisionPermissionsRespectOwnership() {
        var tv by mutableStateOf(false)
        show { NativeOnboardingPermissionsContent(tv, false, NativeAdminDevice(managed = true, permissions = permissions), false, false, null, {}, {}, {}, {}) }
        compose.onNodeWithContentDescription("Grant Home launcher").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Hide lock screen").assertDoesNotExist()
        compose.runOnIdle { tv = true }
        compose.onNodeWithText("Kiosk admin").assertDoesNotExist()
        compose.onNodeWithText("Set OpenPanel as Home").assertExists()
    }
    @Test fun healthReadsNotificationsAndEveryDeviceAction() {
        val app = JSONObject().put("packageName", "optional").put("label", "Optional app").put("hidden", true).put("canUninstall", true).put("status", "hidden")
        var device by mutableStateOf(NativeAdminDevice(owner = true, optionalApps = listOf(app), ramUsed = 1, ramTotal = 2, storageUsed = 3, storageTotal = 4))
        var notifications by mutableStateOf(true)
        var refreshes = 0; var optimizes = 0; var restores = 0; var uninstalls = 0; var continued = 0
        var optionalChange: Pair<String, Boolean>? = null
        show { NativeOnboardingHealthContent(device, false, notifications, false, null, { refreshes++ }, { notifications = it }, { optimizes++ }, { restores++ },
            { id, hidden -> optionalChange = id to hidden; device = device.copy(optionalApps = listOf(JSONObject(app.toString()).put("hidden", hidden).put("status", if (hidden) "hidden" else "active"))) }, { uninstalls++ }, { continued++ }) }
        click("Refresh")
        compose.onNodeWithContentDescription("Block app notifications").performScrollTo().performClick().assertIsOff()
        click("Optimize now"); click("Restore apps"); click("Restore")
        compose.runOnIdle { assertEquals("optional" to false, optionalChange) }
        click("Hide")
        compose.runOnIdle { assertEquals("optional" to true, optionalChange) }
        click("Uninstall")
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, uninstalls) }
        click("Uninstall")
        compose.onAllNodesWithText("Uninstall").onLast().performClick()
        click("Continue")
        compose.runOnIdle { assertEquals(1, refreshes); assertEquals(1, optimizes); assertEquals(1, restores); assertEquals(1, uninstalls); assertEquals(1, continued) }
    }
    @Test fun healthEmptyManagedAndLockedSettingsHaveNoMutation() {
        show { NativeOnboardingHealthContent(NativeAdminDevice(managed = true), false, true, true, null, {}, {}, {}, {}, { _, _ -> }, {}, {}) }
        compose.onNodeWithText("No optional apps").assertExists()
        compose.onNodeWithText("Managed by ArborXR").assertExists()
        compose.onNodeWithText("Optimize now").assertDoesNotExist()
        compose.onNodeWithContentDescription("Block app notifications").assertIsNotEnabled()
    }
    @Test fun appsAllNoneIndividualAndManagedChoiceReadBack() {
        var hidden: Set<String>? = null
        show { NativeOnboardingAppsContent(fixtureApps, emptySet(), false, null, {}, { hidden = it }) }
        click("None")
        compose.onNodeWithText("School").assertIsOn().assertIsNotEnabled()
        compose.onNodeWithText("Reader").performScrollTo().performClick().assertIsOn()
        click("Continue with 2 apps")
        compose.runOnIdle { assertEquals(setOf("two"), hidden) }
        click("All"); click("Continue with 3 apps")
        compose.runOnIdle { assertEquals(emptySet<String>(), hidden) }
    }
    @Test fun appsLoadingEmptyErrorRetryAndRestoredHiddenPackages() {
        var apps by mutableStateOf<List<NativeAdminApp>?>(null)
        var error by mutableStateOf<String?>(null)
        var retried = 0
        show { NativeOnboardingAppsContent(apps, setOf("one"), false, error, { retried++ }, {}) }
        compose.onNodeWithText("Loading apps…").assertExists()
        compose.runOnIdle { apps = emptyList() }
        compose.onNodeWithText("No installable apps found yet. You can add them later from the Admin Panel.").assertExists()
        compose.runOnIdle { error = "Could not load this device. Try again." }
        click("Retry")
        compose.runOnIdle { assertEquals(1, retried); error = null; apps = fixtureApps }
        compose.onNodeWithText("Reader").assertIsOff()
    }
    @Test fun libraryImportAndCatalogRetainFailedInputThenClearOnSuccess() {
        var imported = 0; var continued = 0; var success = false; var received = ""
        show { NativeOnboardingLibraryContent(false, { imported++ }, { url, _ -> received = url; success }, { continued++ }) }
        click("Import a local publication")
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("https://library.test/opds")
        click("Add catalog")
        compose.onNode(hasSetTextAction()).assert(hasText("https://library.test/opds"))
        compose.runOnIdle { success = true }
        click("Add catalog")
        compose.onNode(hasSetTextAction()).assert(hasText("https://library.test/opds").not())
        click("Continue")
        compose.runOnIdle { assertEquals(1, imported); assertEquals("https://library.test/opds", received); assertEquals(1, continued) }
    }
    @Test fun optionalWifiIsPublicAndChannelFailureRetainsInput() {
        var busy by mutableStateOf(false)
        var wifi = 0; var finishes = 0; var success = false; var received = ""
        show { NativeOnboardingOptionalContent(busy, { wifi++ }, { received = it; success }, { finishes++ }) }
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("@learning")
        click("Add")
        compose.onNode(hasSetTextAction()).assert(hasText("@learning"))
        compose.runOnIdle { success = true }
        click("Add")
        compose.onNode(hasSetTextAction()).assert(hasText("@learning").not())
        click("Finish setup")
        compose.runOnIdle { busy = true }
        click("Open Wi-Fi settings")
        compose.runOnIdle { assertEquals("@learning", received); assertEquals(1, finishes); assertEquals(1, wifi) }
    }
    @Test fun optionalWifiShowsConnectedSsidWithChangeNetwork() {
        var wifiOpened = 0
        show { NativeOnboardingOptionalContent(false, { wifiOpened++ }, { true }, {}, wifiSsid = "AndroidWifi") }
        compose.onNodeWithText("Connected to AndroidWifi").assertExists()
        compose.onNodeWithText("Connect Wi-Fi").assertDoesNotExist()
        click("Change network")
        compose.runOnIdle { assertEquals(1, wifiOpened) }
    }
    @Test fun optionalWifiShowsDisconnectedStateWithOpenSettings() {
        var wifiOpened = 0
        show { NativeOnboardingOptionalContent(false, { wifiOpened++ }, { true }, {}, wifiSsid = null) }
        compose.onNodeWithText("Connect Wi-Fi").assertExists()
        compose.onNodeWithText("Open Wi-Fi settings").assertExists()
        compose.onNodeWithText("Change network").assertDoesNotExist()
        click("Open Wi-Fi settings")
        compose.runOnIdle { assertEquals(1, wifiOpened) }
    }
    @OptIn(ExperimentalTestApi::class)
    @Test fun libraryFieldAndButtonAdaptAndSaveAtBothWidths() {
        val size = mutableStateOf(androidx.compose.ui.unit.DpSize(680.dp, 600.dp))
        val received = mutableListOf<String>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size.value)) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        NativeOnboardingLibraryContent(false, {}, { url, _ -> received += url; true }, {})
                    }
                }
            }
        }
        for (width in listOf(680, 360)) {
            compose.runOnIdle { size.value = androidx.compose.ui.unit.DpSize(width.dp, 600.dp) }
            assertFieldButtonLayout("Add catalog", inline = width == 680)
            val url = "https://library.test/$width/opds"
            compose.onNode(hasSetTextAction()).performScrollTo().performTextInput(url)
            compose.onNodeWithText("Add catalog").performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).assert(hasText(url).not())
        }
        compose.runOnIdle { assertEquals(listOf("https://library.test/680/opds", "https://library.test/360/opds"), received) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun channelFieldAndButtonStayInlineAndSaveAtBothWidths() {
        val size = mutableStateOf(androidx.compose.ui.unit.DpSize(680.dp, 600.dp))
        val received = mutableListOf<String>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size.value)) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        NativeOnboardingOptionalContent(false, {}, { received += it; true }, {})
                    }
                }
            }
        }
        for (width in listOf(680, 360)) {
            compose.runOnIdle { size.value = androidx.compose.ui.unit.DpSize(width.dp, 600.dp) }
            assertFieldButtonLayout("Add", inline = true)
            val channel = "@learning$width"
            compose.onNode(hasSetTextAction()).performScrollTo().performTextInput(channel)
            compose.onNodeWithText("Add").performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).assert(hasText(channel).not())
        }
        compose.runOnIdle { assertEquals(listOf("@learning680", "@learning360"), received) }
    }

    private fun assertFieldButtonLayout(button: String, inline: Boolean) {
        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val action = compose.onNodeWithText(button).getUnclippedBoundsInRoot()
        if (inline) assertEquals((field.top.value + field.bottom.value) / 2, (action.top.value + action.bottom.value) / 2, 1f)
        else assertTrue("Narrow field must sit above its button", action.top >= field.bottom)
    }

    @Test fun recoveryOffersRetryWithoutErasingParentSettings() {
        var retries = 0
        show { NativeOnboardingRecoveryContent(onRetry = { retries++ }) }
        compose.onNodeWithText("Could not load settings").assertExists()
        compose.onNodeWithText("Reset to defaults").assertDoesNotExist()
        click("Retry")
        compose.runOnIdle { assertEquals(1, retries) }
    }
    @Test fun resumedSetupAuthenticatesPinAndRecoveryAnswer() {
        var pin = ""; var answer = ""
        show { NativeOnboardingAuthenticationContent(NativeOnboardingUiState(authenticationRequired = true, recoveryQuestion = "Birthplace?"),
            { pin = it; false }, { answer = it; false }) }
        digits("4523")
        compose.runOnIdle { assertEquals("4523", pin) }
        click("Forgot PIN?")
        compose.onNodeWithText("Birthplace?").assertExists()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("Lima")
        click("Continue")
        compose.runOnIdle { assertEquals("Lima", answer) }
        click("Back")
        compose.onNodeWithText("Enter Admin PIN").assertExists()
    }
    @Test fun managedCatalogControlsAreLockedWhileLocalImportRemainsAvailable() {
        var imports = 0
        show { NativeOnboardingLibraryContent(false, { imports++ }, { _, _ -> false }, {}, managed = true) }
        compose.onNodeWithText("Managed by ArborXR").assertIsNotEnabled()
        compose.onNodeWithText("Institutional OPDS URL (optional)").assertIsNotEnabled()
        click("Import a local publication")
        compose.runOnIdle { assertEquals(1, imports) }
    }
    @Test fun managedChannelControlsKeepWifiAndFinishAvailable() {
        var wifi = 0; var finished = 0
        show { NativeOnboardingOptionalContent(false, { wifi++ }, { false }, { finished++ }, managed = true) }
        compose.onNodeWithText("Managed by ArborXR").assertIsNotEnabled()
        click("Open Wi-Fi settings"); click("Finish setup")
        compose.runOnIdle { assertEquals(1, wifi); assertEquals(1, finished) }
    }
    @Test fun throttledAuthenticationDisablesPinEntry() {
        show { NativeOnboardingAuthenticationContent(NativeOnboardingUiState(authenticationRequired = true, busy = true, error = "Try again in 60 s."), { false }, { false }) }
        compose.onNodeWithContentDescription("1").assertIsNotEnabled()
        compose.onNodeWithText("Try again in 60 s.").assertExists()
    }
    @Test fun loadingWaitsForTheRealStoreImportBeforeShowingModeSetup() {
        val scope = compose.activity.lifecycleScope
        val disk = memoryDisk()
        val store = PanelStore(disk, scope, kotlinx.coroutines.flow.MutableStateFlow(NativePanelState("companion", false, null, false, false)))
        val pin = NativePinRepository(store, { null }, { true })
        val vm = NativeOnboardingViewModel(store, pin, deviceProfile = NativeDeviceProfile(), scope = scope)
        compose.setContent { MaterialTheme { NativeOnboardingScreen(vm) } }
        compose.onNodeWithText("Checking device capabilities…").assertExists()
        kotlinx.coroutines.runBlocking { store.importWebState(emptyMap()) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("How is this device managed?").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun adminPinEntryPreservesPhaseAndDigitsAcrossRestoration() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    NativeOnboardingAdminPinContent(false, false) { _, _, _, _ -> true }
                }
            }
        }
        digits("4523")
        compose.onNodeWithText("Re-enter to confirm").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Re-enter to confirm").assertExists()
    }

    @Test fun kidPinEditorPreservesPhaseAcrossRestoration() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    NativeOnboardingKidPinContent(false, false, onSet = { true }, onSkip = {})
                }
            }
        }
        click("Set kid PIN")
        compose.onNodeWithText("New kid PIN").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("New kid PIN").assertExists()
    }

    @Test fun kidPinCollisionShowsErrorInsideCard() {
        show {
            NativeOnboardingKidPinContent(false, false, onSet = {
                throw IllegalArgumentException("Use a different four-digit PIN from Admin.")
            }, onSkip = {})
        }
        click("Set kid PIN")
        digits("1234"); digits("1234")
        compose.onNodeWithText("Use a different four-digit PIN from Admin.").assertExists()
        compose.onNodeWithText("New kid PIN").assertExists()
    }
    private fun memoryDisk(): androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
        private val values = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
        override val data = values
        override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences): androidx.datastore.preferences.core.Preferences {
            val next = transform(values.value); values.value = next; return next
    }
        }

    @OptIn(ExperimentalTestApi::class)
    @Test fun nextSetupStepStartsAtTheTopAfterScrollingToContinue() {
        val scope = compose.activity.lifecycleScope
        val store = PanelStore(memoryDisk(), scope, kotlinx.coroutines.flow.MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
        var verifier: String? = null
        val pin = NativePinRepository(store, { verifier }, { verifier = it; true })
        kotlinx.coroutines.runBlocking {
            store.importWebState(mapOf("openpanel.appMode.v1" to "standalone", "openpanel.adminSettings.v1" to "{}",
                "openpanel.standalone.onboarding.progress.v1" to """{"stepIndex":1,"nativeStep":"Permissions"}"""))
            pin.setupAdmin("4523", "Pet?", "cat", renewable = true)
        }
        val vm = NativeOnboardingViewModel(store, pin, NativeAdminRepository(store, { true }),
            deviceProfile = NativeDeviceProfile(isTelevision = false, isFireOs = false, remoteUi = false), scope = scope)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(androidx.compose.ui.unit.DpSize(400.dp, 240.dp))) {
                MaterialTheme { NativeOnboardingScreen(vm) }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty() }
        fun scrollOffset() = compose.onNode(hasScrollAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        compose.onNodeWithText("Continue").performScrollTo()
        assertTrue("Fixture did not scroll", scrollOffset() > 0f)
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Step 3 of 6 · Optimize this device").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Step 3 of 6 · Optimize this device").assertIsDisplayed()
        assertEquals("New step retained the previous scroll position", 0f, scrollOffset(), 0.5f)
    }

}
