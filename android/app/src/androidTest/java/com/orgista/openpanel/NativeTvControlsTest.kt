package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NativeTvControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun pickerSelectsWithDpadAndBackRestoresTrigger() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            NativeTvCanvas {
                var value by remember { mutableStateOf("30") }
                NativeValuePicker("Weekdays", value, listOf(NativePickerOption("0", "Off"), NativePickerOption("30", "30 min"), NativePickerOption("60", "1 h")), onChange = { value = it })
            }
        }
        compose.onNodeWithContentDescription("Weekdays").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithContentDescription("Weekdays").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("native-tv-picker-list").assertIsDisplayed()
        compose.onNode(hasText("30 min") and isSelected()).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.onNodeWithContentDescription("Weekdays").assertTextContains("1 h").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNode(hasText("1 h") and isSelected()).assertIsFocused()
        Espresso.pressBack()
        compose.onNodeWithContentDescription("Weekdays").assertIsFocused()
        compose.onNode(hasText("1 h") and isSelected()).assertDoesNotExist()
    }

    @Test fun televisionPasswordStaysInNetworkRowAndSubmits() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            compose.activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        var connected: JSONObject? = null
        compose.setContent {
            NativeTvCanvas {
                NativeSettingsContent(PanelState(), NativeConnectivityState(networks = listOf(NativeWifiNetwork("Current", 80, connected = true), NativeWifiNetwork("Guest", 50), NativeWifiNetwork("Home", 30, secured = true))),
                    onAction = { action, value -> if (action == "connect") connected = JSONObject(value) }, onPreference = { _, _ -> }, onClose = {}, television = true)
            }
        }
        compose.onNodeWithText("Browse networks").performClick()
        compose.onNodeWithText("Home").performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText("Join").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Network password").performClick()
        compose.waitUntil(5_000) {
            androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        }
        compose.waitUntil(5_000) {
            val field = compose.onNodeWithContentDescription("Network password").fetchSemanticsNode()
            field.boundsInRoot.height >= field.size.height - 1
        }
        compose.onNodeWithContentDescription("Network password").assertIsDisplayed().performTextInput("password")
        compose.onNodeWithText("Show").performClick()
        compose.onNodeWithText("Hide").assertIsDisplayed()
        compose.onNodeWithText("Join").performClick()
        compose.runOnIdle { assertEquals("Home", connected?.getString("ssid")); assertEquals("password", connected?.getString("password")) }
        compose.onNodeWithText("Network password").assertDoesNotExist()
        compose.onNodeWithText("Home").performClick()
        compose.onNodeWithContentDescription("Network password").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Network password").assertDoesNotExist()
    }
}
