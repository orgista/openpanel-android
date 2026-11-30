package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NativeSettingsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun phoneKeepsSidebarAndFiveWallpaperColumns() {
        var selected = ""
        compose.setContent {
            Box(Modifier.width(411.dp)) {
                NativeSettingsContent(PanelState(), NativeConnectivityState(),
                    onAction = { _, _ -> }, onPreference = { field, value -> if (field == "wallpaperId") selected = value as String },
                    onClose = {}, initialTab = "appearance")
            }
        }
        compose.onNodeWithText("Admin").assertIsDisplayed()
        val row = listOf("Block Hills", "Space", "Dinosaur Valley", "Reef", "Race Track").map {
            compose.onNodeWithContentDescription(it).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        row.forEach { bounds ->
            org.junit.Assert.assertTrue("Wallpaper grid lost its five-column row", kotlin.math.abs((bounds.top - row.first().top).value) < 1f)
            org.junit.Assert.assertTrue("Wallpaper overlaps the sidebar", bounds.left >= 180.dp)
        }
        compose.onNodeWithContentDescription("Race Track").performTouchInput { click() }
        compose.runOnIdle { assertEquals("racing", selected) }
    }

    @Test fun phoneWifiKeepsIdentityStatusAndForgetReachable() {
        var forgotten = ""
        compose.setContent {
            Box(Modifier.width(411.dp)) {
                NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(
                    NativeWifiNetwork("Home", 80, secured = true, connected = true, canForget = true),
                    NativeWifiNetwork("School", 50, secured = true, connected = true))),
                    onAction = { action, value -> if (action == "forget") forgotten = value }, onPreference = { _, _ -> }, onClose = {})
            }
        }
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.onNodeWithText("School").assertIsDisplayed()
        compose.onNodeWithText("Managed").assertIsDisplayed()
        compose.onAllNodesWithText("Connected").assertCountEquals(2).fetchSemanticsNodes().indices.forEach {
            compose.onAllNodesWithText("Connected")[it].assertIsDisplayed()
        }
        compose.onNodeWithText("Forget").performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onNodeWithText("Forget Home?").isDisplayed() }
        compose.onNodeWithText("Forget Home?").assertIsDisplayed()
        compose.onAllNodesWithText("Forget", useUnmergedTree = true).onLast().performTouchInput { click() }
        compose.runOnIdle { assertEquals("Home", forgotten) }
    }

    @Test fun wifiShowsConnectedManagedSignalAndForgetWithoutAdmin() {
        var forgotten = ""
        compose.setContent {
            NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(
                NativeWifiNetwork("Home", 80, secured = true, connected = true, canForget = true),
                NativeWifiNetwork("School", 50, secured = true, connected = true))),
                onAction = { action, value -> if (action == "forget") forgotten = value }, onPreference = { _, _ -> }, onClose = {})
        }
        compose.onAllNodesWithText("Connected")[0].assertIsDisplayed()
        compose.onNodeWithText("Managed").assertIsDisplayed()
        compose.onNodeWithContentDescription("Excellent signal").assertExists()
        compose.onNodeWithText("Forget").performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Forget Home?").isDisplayed() }
        compose.onNodeWithText("Forget Home?").assertIsDisplayed()
        compose.onAllNodesWithText("Forget", useUnmergedTree = true).onLast().performClick()
        compose.runOnIdle { assertEquals("Home", forgotten) }
    }

    @Test fun securedNetworkRequiresEightCharacterPassword() {
        var connects = 0
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(NativeWifiNetwork("Home", 80, secured = true))),
            onAction = { action, _ -> if (action == "connect") connects++ }, onPreference = { _, _ -> }, onClose = {}) }
        compose.onNodeWithText("Home").performClick()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText("Password").performTextInput("password")
        compose.onNodeWithText("Connect").performClick()
        compose.runOnIdle { assertEquals(1, connects) }
    }

    @Test fun bluetoothHasPairedAndAvailableSectionsAndToggle() {
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(bluetoothEnabled = true, devices = listOf(
            NativeBtDevice("a", "Headphones", paired = true), NativeBtDevice("b", "Controller", listenOrPlay = true))),
            onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}, initialTab = "bluetooth") }
        compose.onNodeWithText("Paired devices").assertIsDisplayed()
        compose.onNodeWithText("Available devices").assertIsDisplayed()
        compose.onNodeWithText("Unpair").assertIsDisplayed()
        compose.onNodeWithText("Pair").assertIsDisplayed()
    }

    @Test fun appearanceChoosesWallpaperWithoutAdmin() {
        var selected: Any? = null
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(), onAction = { _, _ -> },
            onPreference = { name, value -> if (name == "wallpaperId") selected = value }, onClose = {}, initialTab = "appearance") }
        compose.onNodeWithContentDescription("Slate").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("slate", selected) }
    }

    @Test fun availableNetworkIsNotMislabelledManaged() {
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(NativeWifiNetwork("Cafe", 60))),
            onAction = { _, _ -> }, onPreference = { _, _ -> }, onClose = {}) }
        compose.onNodeWithText("Cafe").assertIsDisplayed()
        compose.onNodeWithText("Managed").assertDoesNotExist()
    }

    @Test fun bluetoothDiscoveryDoesNotDisableWeatherSearch() {
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(scanning = true, scanKind = "bluetooth"), onAction = { _, _ -> },
            onPreference = { _, _ -> }, onClose = {}, initialTab = "weather") }
        compose.onNodeWithContentDescription("City").performTextInput("Paris")
        compose.onNodeWithText("Search").assertIsEnabled()
    }

    @Test fun managedWeatherUsesWireSchemaAndDisablesItsControls() {
        val previous = ManagedSettingsFile.acceptedContents()
        ManagedSettingsFile.accept("""{"version":2,"weather":{"enabled":true,"unit":"celsius","place":{"name":"Paris","country":"France","latitude":48.86,"longitude":2.35}}}""")
        try {
            compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(), onAction = { _, _ -> },
                onPreference = { _, _ -> }, onClose = {}, initialTab = "weather") }
            compose.onNodeWithContentDescription("Show weather").assertIsOn().assertIsNotEnabled()
            compose.onNodeWithContentDescription("City").assertIsNotEnabled()
            compose.onNodeWithText("°C").assertIsNotEnabled()
            compose.onNodeWithText("Paris, France").assertIsDisplayed()
        } finally { ManagedSettingsFile.accept(previous) }
    }

    @Test fun weatherOffersCitySearch() {
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(), onAction = { _, _ -> },
            onPreference = { _, _ -> }, onClose = {}, initialTab = "weather") }
        compose.onNodeWithContentDescription("City").assertIsDisplayed()
        compose.onNodeWithText("Search").assertIsDisplayed()
    }
    @Test fun choosingCityEnablesWeatherWithoutAdmin() {
        val changes = mutableMapOf<String, Any?>()
        val place = org.json.JSONObject().put("name", "Paris").put("country", "France").put("latitude", 48.86).put("longitude", 2.35)
        compose.setContent { NativeSettingsContent(PanelState(), NativeConnectivityState(places = listOf(place.toString())),
            onAction = { _, _ -> }, onPreference = { field, value -> changes[field] = value }, onClose = {}, initialTab = "weather") }
        compose.onNodeWithText("Paris, France").performClick()
        compose.runOnIdle {
            assertEquals("Paris", (changes["weatherPlace"] as org.json.JSONObject).getString("name"))
            assertEquals(true, changes["weatherEnabled"])
        }
    }

    @Test fun televisionUsesConnectivityTabsAndCollapsedWifiList() {
        var admin = false
        var scans = 0
        compose.setContent {
            NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(NativeWifiNetwork("Home", 80, secured = false))),
                onAction = { action, _ -> if (action == "wifi") scans++ }, onPreference = { _, _ -> },
                onClose = {}, onAdmin = { admin = true }, television = true)
        }
        compose.onNodeWithText("Wi-Fi network list is collapsed").assertIsDisplayed()
        compose.onNodeWithText("Appearance").assertDoesNotExist()
        compose.onNodeWithText("Home").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, scans) }
        compose.onNodeWithText("Browse networks").performClick()
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, scans) }
        compose.onAllNodesWithText("Bluetooth").onFirst().performClick()
        compose.onNodeWithContentDescription("Bluetooth enabled").assertIsDisplayed()
        compose.onNodeWithText("Admin Mode").performClick()
        compose.runOnIdle { assertEquals(true, admin) }
    }

}
