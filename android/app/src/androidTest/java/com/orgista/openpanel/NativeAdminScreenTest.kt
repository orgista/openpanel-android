package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NativeAdminScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun showSection(section: String, mode: String = "companion", diagnostics: String = "[]", videos: String = "[]", television: Boolean = false): Pair<PanelStore, kotlinx.coroutines.CoroutineScope> {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val store = PanelStore(AdminScreenDisk(), scope, kotlinx.coroutines.flow.MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
        kotlinx.coroutines.runBlocking { store.importWebState(mapOf("openpanel.adminSettings.v1" to "{}", "openpanel.time-limits.v1" to "{}", "openpanel.appMode.v1" to mode, "openpanel.diagnostics.v1" to diagnostics, "openpanel.youtube.v2" to videos)) }
        val repository = NativeAdminRepository(store, { true })
        compose.setContent {
            val state = store.state.collectAsState().value
            if (television) NativeTvCanvas { NativeAdminScreen(state, repository, {}, initialSection = section) }
            else NativeAdminScreen(state, repository, {}, initialSection = section)
        }
        return store to scope
    }

    @Test fun televisionUsesFourTabsAndKeepsGeneralControlsTogether() {
        val (_, scope) = showSection("Apps", television = true)
        try {
            compose.onNodeWithText("Admin Panel").assertIsDisplayed()
            compose.onNodeWithTag("native-admin-sidebar").assertDoesNotExist()
            compose.onNodeWithText("Sections").assertDoesNotExist()
            compose.onNodeWithText("Apps").assertIsSelected()
            compose.onNodeWithText("Content").performClick()
            compose.onNodeWithText("Books & Audio").assertIsDisplayed()
            compose.onNodeWithText("General").performClick()
            compose.onNodeWithContentDescription("Tablet name").assertIsDisplayed()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasContentDescription("Weekdays"))
            compose.onNodeWithContentDescription("Weekdays").assertIsDisplayed()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Screen Saver"))
            compose.onNodeWithText("Screen Saver").assertIsDisplayed()
            compose.onNodeWithText("Health").performClick()
            compose.onNodeWithText("Device Health").assertIsDisplayed()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun timeLimitPickerPersistsWholeRowSelection() {
        val (store, scope) = showSection("Time Limits")
        try {
            compose.onNodeWithContentDescription("Weekdays").performClick()
            compose.onNodeWithText("30 min").performScrollTo().performClick()
            compose.waitUntil(5_000) { kotlinx.coroutines.runBlocking { org.json.JSONObject(store.snapshot().values["openpanel.time-limits.v1"] ?: "{}").optInt("weekdayMinutes") == 30 } }
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun adaptiveSidebarMatchesReferenceWidth() {
        val (_, scope) = showSection("This Tablet")
        try {
            val bounds = compose.onRoot().getUnclippedBoundsInRoot()
            if (bounds.right - bounds.left >= 700.dp) {
                compose.onNodeWithTag("native-admin-sidebar").assertIsDisplayed().assertWidthIsEqualTo(280.dp)
            } else {
                compose.onNodeWithTag("native-admin-sidebar").assertDoesNotExist()
                compose.onNodeWithText("Sections").assertIsDisplayed()
            }
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun tabletSectionContainsIdentityControls() {
        val (_, scope) = showSection("This Tablet")
        try {
            compose.onNodeWithContentDescription("Tablet name").assertIsDisplayed()
            compose.onNodeWithContentDescription("cat").assertIsDisplayed()
            compose.onNodeWithContentDescription("rocket").assertIsDisplayed()
            compose.onNodeWithContentDescription("Blue").assertIsDisplayed()
            if (compose.onAllNodesWithText("Sections").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("Sections").performClick()
            }
            compose.onNodeWithText("Appearance", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun adminLabelsStayReadableInsideALightActivityTheme() {
        val (_, scope) = showSection("Apps")
        try {
            val pixels = compose.onNodeWithText("No allowed apps").captureToImage().toPixelMap()
            var readable = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                if ((pixels[x, y].luminance() + .05f) / (androidx.compose.ui.graphics.Color(0xFF17181B).luminance() + .05f) >= 4.5f) readable++
            }
            assertTrue("Admin label inherited a dark foreground on its dark background", readable > pixels.width * pixels.height / 100)
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun appsSectionHasAllowedAndAvailableLists() {
        val (_, scope) = showSection("Apps")
        try { compose.onNodeWithText("Allowed Applications").assertIsDisplayed(); compose.onNodeWithText("Available Applications").assertIsDisplayed() }
        finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun contentSectionContainsNativeLibraryAndSourceControls() {
        val (_, scope) = showSection("Content")
        try { compose.onNodeWithText("Import file").performScrollTo().assertIsDisplayed(); compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("YouTube URL")); compose.onNodeWithText("YouTube URL").assertIsDisplayed(); compose.onNodeWithText("Enter URL by voice").performScrollTo().assertIsDisplayed() }
        finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun approvedSourcePersistsRewardAndRequiresRemovalConfirmation() {
        val videos = """[{"id":"channel:fixture","kind":"channel","sourceId":"fixture","sourceLabel":"@fixture","title":"Example channel"}]"""
        val (store, scope) = showSection("Content", videos = videos)
        try {
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasContentDescription("Counts for time: Example channel"))
            compose.onNodeWithContentDescription("Counts for time: Example channel").performClick()
            compose.waitUntil(5_000) { kotlinx.coroutines.runBlocking { org.json.JSONObject(store.snapshot().values.getValue("openpanel.video-rewards.v1")).optInt("channel:fixture") == 15 } }
            compose.onNodeWithContentDescription("Remove Example channel").performClick()
            compose.runOnIdle { assertEquals(1, kotlinx.coroutines.runBlocking { org.json.JSONArray(store.snapshot().values.getValue("openpanel.youtube.v2")).length() }) }
            compose.onNodeWithContentDescription("Confirm removing Example channel").performClick()
            compose.waitUntil(5_000) { kotlinx.coroutines.runBlocking { org.json.JSONArray(store.snapshot().values.getValue("openpanel.youtube.v2")).length() == 0 } }
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun recommendationSegmentsPersistWithoutOpeningPicker() {
        val (store, scope) = showSection("Content")
        try {
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("After 3 videos"))
            compose.onNodeWithText("After 3 videos").performClick()
            compose.waitUntil(5_000) { kotlinx.coroutines.runBlocking { org.json.JSONObject(store.snapshot().values.getValue("openpanel.adminSettings.v1")).optInt("recommendAfter") == 3 } }
            compose.onNodeWithText("After 3 videos").assertIsSelected()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun catalogFormUsesInlineFieldsAndHttpsValidation() {
        val (_, scope) = showSection("Content")
        try {
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Name (optional)"))
            compose.onNodeWithContentDescription("Catalog name").performTextReplacement("School library")
            compose.onNodeWithContentDescription("Catalog address").performTextReplacement("http://library.example.org/opds")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("HTTPS is required."))
            compose.onNodeWithText("HTTPS is required.").assertIsDisplayed()
            compose.onNodeWithText("Add OPDS").assertIsDisplayed()
            compose.onNodeWithContentDescription("Catalog address").performTextReplacement("https://library.example.org/opds")
            compose.onNodeWithText("HTTPS is required.").assertDoesNotExist()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun companionGeneralHidesStandaloneControls() {
        val (_, scope) = showSection("General")
        try { compose.onNodeWithText("Start after").assertIsDisplayed(); compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Notification Sound")); compose.onNodeWithText("Kiosk Lock").assertDoesNotExist(); compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Permissions & device access")); compose.onNodeWithText("Permissions & device access").assertIsDisplayed() }
        finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun screenSaverNumericFieldPersistsMinutes() {
        val (store, scope) = showSection("General")
        try {
            compose.onNodeWithContentDescription("Screen saver minutes").performTextReplacement("12")
            compose.onNodeWithContentDescription("Screen saver minutes").performImeAction()
            compose.waitUntil(5_000) { kotlinx.coroutines.runBlocking { org.json.JSONObject(store.snapshot().values.getValue("openpanel.adminSettings.v1")).optInt("inactivityTimeoutMinutes") == 12 } }
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun companionKeepsManagementModePickerAvailable() {
        val (_, scope) = showSection("General")
        try {
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasContentDescription("Management mode"))
            compose.onNodeWithContentDescription("Management mode").performClick()
            compose.onNodeWithText("Standalone").assertIsDisplayed()
            compose.onNode(hasText("Companion (ArborXR)") and isSelected()).assertIsDisplayed()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun standaloneGeneralKeepsKioskAndPermissions() {
        val (_, scope) = showSection("General", "standalone")
        try {
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Kiosk Lock"))
            compose.onNodeWithText("Kiosk Lock").assertIsDisplayed()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Permissions & device access"))
            compose.onNodeWithText("Permissions & device access").assertIsDisplayed()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun healthSectionRefreshesAndHasNotificationSetting() {
        val (_, scope) = showSection("Health")
        try {
            compose.onAllNodesWithText("Refresh")[0].performClick()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Block app notifications"))
            compose.onNodeWithText("Block app notifications").assertIsDisplayed()
        }
        finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun healthContainsDiagnosticsAndNetworkActions() {
        val (_, scope) = showSection("Health")
        try {
            compose.onNodeWithText("Diagnostics").performClick()
            compose.onNodeWithText("No diagnostics recorded").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("VPN settings"))
            compose.onNodeWithText("VPN settings").assertIsDisplayed()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Private DNS settings"))
            compose.onNodeWithText("Private DNS settings").assertIsDisplayed()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun diagnosticsDetailsStayBehindDisclosure() {
        val (_, scope) = showSection("Health", diagnostics = """[{"id":"event","timestamp":1000,"level":"info","message":"Library refreshed","details":"Ready offline"}]""")
        try {
            compose.onNodeWithText("Diagnostics").performClick()
            compose.onNodeWithText("Ready offline").assertDoesNotExist()
            compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("Details"))
            compose.onNodeWithText("Details").performClick()
            compose.onNodeWithText("Ready offline").assertIsDisplayed()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun inlineIconSelectionPersists() {
        val (store, scope) = showSection("This Tablet")
        try {
            compose.onNodeWithContentDescription("cat").performClick()
            compose.waitUntil(5_000) { kotlinx.coroutines.runBlocking { org.json.JSONObject(store.snapshot().values.getValue("openpanel.adminSettings.v1")).optString("tabletIcon") == "cat" } }
            compose.onNodeWithContentDescription("cat").assertIsSelected()
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    @Test fun pickerSelectsWholeRowAndDismisses() {
        var selected = "0"
        compose.setContent { MaterialTheme { NativeValuePicker("Weekdays", "0", listOf(NativePickerOption("0", "Off"), NativePickerOption("30", "30 min")), onChange = { selected = it }) } }
        compose.onNodeWithContentDescription("Weekdays").performClick()
        compose.onNodeWithText("30 min").performClick()
        compose.runOnIdle { assertEquals("30", selected) }
        compose.onNodeWithText("30 min").assertDoesNotExist()
    }

    @Test fun pickerBackDismissesOnlyMenu() {
        compose.setContent { MaterialTheme { NativeValuePicker("Weekdays", "0", listOf(NativePickerOption("0", "Off"), NativePickerOption("30", "30 min")), onChange = {}) } }
        compose.onNodeWithContentDescription("Weekdays").performClick()
        compose.onNodeWithText("30 min").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithText("30 min").assertDoesNotExist()
        compose.onNodeWithContentDescription("Weekdays").assertIsDisplayed()
    }
}


private class AdminScreenDisk : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
    private val values = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
    override val data = values
    override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) = transform(values.value).also { values.value = it }
}
