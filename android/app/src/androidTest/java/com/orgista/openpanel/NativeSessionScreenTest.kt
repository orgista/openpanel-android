package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NativeSessionScreenTest {
    @Test fun homeRemotePinUsesTheReferenceRectangularKeys() {
        compose.setContent { NativePinScreen(remoteMode = true, rectangularKeys = true, onComplete = {}, onCancel = {}) }
        val key = compose.onNodeWithContentDescription("1").fetchSemanticsNode().boundsInRoot
        assertEquals(1.5f, key.width / key.height, .03f)
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** The outer BackHandler stands in for MainActivity's callback that forwards Back to the WebView. */
    @Test fun unownedSessionLeavesBackToTheWebView() {
        var webBacks = 0
        var nativeCancels = 0
        val owned = mutableStateOf(false)
        compose.setContent {
            BackHandler { webBacks++ }
            NativeSessionContent(owned.value, SessionSurface.Pin, onBack = {}) { NativePinScreen(onComplete = {}, onCancel = { nativeCancels++ }) }
        }
        compose.onNodeWithText("Enter PIN").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { assertEquals(1, webBacks); assertEquals(0, nativeCancels) }
        compose.runOnIdle { owned.value = true }
        compose.onNodeWithText("Enter PIN").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { assertEquals(1, webBacks); assertEquals(1, nativeCancels) }
    }

    @Test fun adminPinOffersForgotPin() {
        var forgot = 0
        compose.setContent { NativePinScreen( onComplete = {}, onCancel = {}, onForgot = { forgot++ }) }
        compose.onNodeWithText("Forgot PIN?").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, forgot) }
    }

    @Test fun pinSubmitsFourDigitsAndClearsWithoutSavingThem() {
        var submitted = ""
        compose.setContent { NativePinScreen(onComplete = { submitted = it }, onCancel = {}) }
        listOf("1", "2", "3", "4").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.runOnIdle { assertEquals("1234", submitted) }
        compose.onNodeWithContentDescription("0 of 4 PIN digits entered").assertExists()
    }

    @Test fun dpadMovesWithinKeypadAndSelects() {
        compose.setContent { NativePinScreen(remoteMode = true, onComplete = {}, onCancel = {}) }
        compose.onNodeWithContentDescription("1").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("2").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithContentDescription("1 of 4 PIN digits entered").assertExists()
    }

    @Test fun kidLockCancelKeepsUnlockAndAdminVisible() {
        compose.setContent { NativeKidLockScreen(clock = "9:41", onComplete = {}, onAdmin = {}, onCancel = {}) }
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        compose.onNodeWithText("Unlock").assertIsDisplayed()
        compose.onNodeWithText("Admin").assertIsDisplayed()
    }

    @Test fun adminLockKeepsClockIdentityAndPinHeading() {
        compose.setContent { NativeKidLockScreen(clock = "9:41 AM", identity = "OpenPanel", admin = true,
            onComplete = {}, onAdmin = {}, onCancel = {}) }
        compose.onNodeWithText("9:41").assertIsDisplayed()
        compose.onNodeWithText("AM").assertIsDisplayed()
        compose.onNodeWithText("OpenPanel").assertIsDisplayed()
        compose.onNodeWithText("Enter PIN").assertIsDisplayed()
        compose.onNodeWithText("Enter Admin PIN").assertDoesNotExist()
    }

    @Test fun switchingFromKidToAdminClearsPendingDigits() {
        val admin = mutableStateOf(false)
        compose.setContent { NativeKidLockScreen(clock = "9:41 AM", admin = admin.value,
            onComplete = {}, onAdmin = {}, onCancel = {}) }
        compose.onNodeWithContentDescription("1").performClick()
        compose.onNodeWithContentDescription("1 of 4 PIN digits entered").assertExists()
        compose.runOnIdle { admin.value = true }
        compose.onNodeWithContentDescription("0 of 4 PIN digits entered").assertExists()
    }

    @Test fun busyPinDisablesKeypad() {
        compose.setContent { NativePinScreen(busy = true, error = "Try again in 60 s.", onComplete = {}, onCancel = {}) }
        compose.onNodeWithContentDescription("1").assertIsNotEnabled()
        compose.onNodeWithText("Try again in 60 s.").assertIsDisplayed()
    }

    @Test fun bedtimeDoesNotOfferQuiz() {
        compose.setContent { NativeTimeLockScreen(true, "Available at 7:00 AM", 10, true, onQuiz = {}, onAdmin = {}) }
        compose.onNodeWithText("Bedtime").assertIsDisplayed()
        compose.onNodeWithText("Quiz").assertDoesNotExist()
        compose.onNodeWithText("Admin").assertIsDisplayed()
    }

    @Test fun timeLockCentersInsideTheSpaceBelowTheHostHeader() {
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                Box(Modifier.fillMaxWidth().height(736.dp).testTag("time-lock-space")) {
                    NativeTimeLockScreen(false, "Available tomorrow", 0, true, onQuiz = {}, onAdmin = {})
                }
            }
        }
        val height = with(compose.density) { compose.onNodeWithTag("time-lock-space").fetchSemanticsNode().boundsInRoot.height.toDp() }
        compose.onNodeWithText("Time’s up").assertTopPositionInRootIsEqualTo((height - 356.dp) / 2)
    }

    @Test fun limitOffersQuizAndParent() {
        var quizzes = 0
        compose.setContent { NativeTimeLockScreen(false, "Available tomorrow", 0, true, onQuiz = { quizzes++ }, onAdmin = {}) }
        compose.onNodeWithText("Quiz").performClick()
        compose.runOnIdle { assertEquals(1, quizzes) }
    }

    @Test fun quizAnswerFeedbackAndNextAreSeparate() {
        var answer = -1
        compose.setContent { NativeQuizScreen(QuizScreenState(name = "Numbers", question = "2 + 2?", answers = listOf("3", "4"), questionNumber = 1, questionCount = 2), onChoose = {}, onAnswer = { answer = it }, onNext = {}, onClose = {}) }
        compose.onNodeWithText("4").performClick()
        compose.runOnIdle { assertEquals(1, answer) }
        compose.onNodeWithText("Next").assertDoesNotExist()
    }

    @Test fun kidPinEditorConfirmsBeforeSaving() {
        var saved: String? = null
        compose.setContent { NativeKidPinEditor(false, onSave = { saved = it }, onCancel = {}) }
        listOf("1", "2", "3", "4").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.onNodeWithText("Confirm kid PIN").assertIsDisplayed()
        compose.runOnIdle { assertEquals(null, saved) }
        listOf("1", "2", "3", "4").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.runOnIdle { assertEquals("1234", saved) }
    }

    @Test fun quizDpadMovesBetweenAnswers() {
        compose.setContent { NativeQuizScreen(QuizScreenState(question = "2 + 2?", answers = listOf("3", "4"), questionCount = 1), remoteMode = true,
            onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }
        compose.onNodeWithText("3").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("4").assertIsFocused()
    }

    @Test fun timeLockDpadStartsAtQuiz() {
        compose.setContent { NativeTimeLockScreen(false, "Available tomorrow", 0, true, remoteMode = true, onQuiz = {}, onAdmin = {}) }
        compose.onNodeWithText("Quiz").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Admin").assertIsFocused()
    }

    @Test fun completedQuizShowsActualReward() {
        compose.setContent { NativeQuizScreen(QuizScreenState(name = "Numbers", earnedMinutes = 0), onChoose = {}, onAnswer = {}, onNext = {}, onClose = {}) }
        compose.onNodeWithText("You earned 0 minutes.").assertIsDisplayed()
        compose.onNodeWithText("Done").assertIsDisplayed()
    }

    @Test fun screensaverWakesOnTapAndShowsNoPinControls() {
        var wakes = 0
        compose.setContent {
            NativeScreensaverScreen(clock = "9:41 AM", identity = "OpenPanel", clockStyle = "digital", onWake = { wakes++ })
        }
        compose.onNodeWithText("9:41").assertIsDisplayed()
        compose.onNodeWithText("AM").assertIsDisplayed()
        compose.onNodeWithText("OpenPanel").assertIsDisplayed()
        compose.onNodeWithText("Enter PIN").assertDoesNotExist()
        compose.onNodeWithText("Unlock").assertDoesNotExist()
        compose.onNodeWithText("Admin").assertDoesNotExist()
        compose.onNodeWithContentDescription("Wake tablet").performClick()
        compose.runOnIdle { assertEquals(1, wakes) }
    }

    @Test fun screensaverWakesOnSwipeUpAndBack() {
        var wakes = 0
        compose.setContent {
            NativeScreensaverScreen(clock = "9:41 AM", clockStyle = "date", onWake = { wakes++ })
        }
        compose.onNodeWithContentDescription("Wake tablet").performTouchInput { swipeUp() }
        compose.runOnIdle { assertEquals(1, wakes) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { assertEquals(2, wakes) }
    }

    @Test fun timeLockOverrideButtonsInvokeActionsAndCancelOnBack() {
        var added = 0
        var ended = 0
        var cancelled = 0
        compose.setContent {
            NativeTimeLockScreen(
                downtime = false, available = "Available tomorrow", earnedMinutes = 5, canQuiz = true,
                overrideOpen = true, onQuiz = {}, onAdmin = {},
                onAddTime = { added++ }, onEndToday = { ended++ }, onCancelOverride = { cancelled++ },
            )
        }
        compose.onNodeWithText("Time Limits").assertIsDisplayed()
        compose.onNodeWithText("Time’s up").assertDoesNotExist()
        compose.onNodeWithText("Add 15 minutes").performClick()
        compose.onNodeWithText("End lock for today").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle {
            assertEquals(1, added)
            assertEquals(1, ended)
            assertEquals(2, cancelled)
        }
    }
    @Test fun screensaverStylesAndEmptyIdentityMatchTheReference() {
        val style = mutableStateOf("date")
        val identity = mutableStateOf("OpenPanel")
        compose.setContent {
            NativeScreensaverScreen(clock = "9:41 AM", identity = identity.value, clockStyle = style.value,
                wallpaperId = if (identity.value.isEmpty()) null else "mist", onWake = {})
        }
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "native-time").apply { mkdirs() }
        for (next in listOf("date", "digital", "analog", "empty")) {
            compose.runOnIdle {
                if (next == "empty") identity.value = "" else style.value = next
            }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Wake tablet").assertIsDisplayed()
            compose.onNodeWithText("Enter PIN").assertDoesNotExist()
            if (next == "empty") compose.onNodeWithText("OpenPanel").assertDoesNotExist()
            else compose.onNodeWithText("OpenPanel").assertIsDisplayed()
            File(folder, "screensaver-$next.png").outputStream().use {
                org.junit.Assert.assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test fun remoteScreensaverWakesOnAnyButton() {
        var wakes = 0
        compose.setContent { NativeScreensaverScreen(clock = "09:41 AM", tabletMode = false, remoteMode = true, onWake = { wakes++ }) }
        compose.onNodeWithText("PRESS ANY BUTTON TO WAKE").assertIsDisplayed()
        compose.onNodeWithContentDescription("Wake tablet").performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(1, wakes) }
    }

    @Test fun timeParentRecoveryCanReturnToPinAndCancel() {
        androidx.test.espresso.intent.Intents.init()
        try {
            androidx.test.espresso.intent.Intents.intending(androidx.test.espresso.intent.matcher.IntentMatchers.hasAction(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH))
                .respondWith(android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,
                    android.content.Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS, arrayListOf("voice answer"))))
            var cancelled = 0
            compose.setContent {
                NativeTimeParentAuth(PanelRuntime.get(compose.activity).pin, "Fixture question", false, false, null,
                    onPin = {}, onAuthenticated = {}, onCancel = { cancelled++ })
            }
            compose.onNodeWithText("Forgot PIN?").performScrollTo().performClick()
            compose.onNodeWithText("Reset PIN").assertIsDisplayed()
            compose.onNodeWithText("Fixture question").assertIsDisplayed()
            compose.onNode(hasSetTextAction()).performTextInput("answer")
            compose.onNodeWithContentDescription("Answer by voice").performClick()
            compose.onNode(hasSetTextAction()).assertTextContains("voice answer")
            compose.onNodeWithText("Back").performClick()
            compose.onNodeWithText("Enter Admin PIN").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(1, cancelled) }
        } finally { androidx.test.espresso.intent.Intents.release() }
    }

    @Test fun shortKidLockCanScrollToEveryPinKey() {
        compose.setContent {
            Box(Modifier.fillMaxWidth().height(360.dp)) {
                NativeKidLockScreen(clock = "9:41 AM", identity = "OpenPanel", clockStyle = "date", onComplete = {}, onAdmin = {}, onCancel = {})
            }
        }
        (listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Clear PIN", "0", "Delete last digit")).forEach {
            compose.onNodeWithContentDescription(it).performScrollTo().assertIsDisplayed().performClick()
        }
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        compose.onNodeWithText("Unlock").assertIsDisplayed()
    }

}
