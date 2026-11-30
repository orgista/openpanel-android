package com.orgista.openpanel

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class NativeQuizEditorScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val previousManaged = ManagedSettingsFile.acceptedContents()
    private var session = true
    private val numbers = """{"name":"Numbers","reward":5,"questions":[{"q":"What is two plus two?","answers":["3","4"],"correct":1}]}"""

    @After fun tearDown() { ManagedSettingsFile.accept(previousManaged); scope.cancel() }

    private fun store(quizzes: String = "[]"): PanelStore {
        val store = PanelStore(QuizScreenDisk(), scope, MutableStateFlow(NativePanelState("standalone", false, null, false, false)))
        runBlocking { store.importWebState(mapOf("openpanel.adminSettings.v1" to "{}", "openpanel.time-limits.v1" to "{}", "openpanel.quizzes.v1" to quizzes)) }
        return store
    }

    private fun show(store: PanelStore, width: Int = 900, height: Int = 1600): NativeAdminRepository {
        val repository = NativeAdminRepository(store, { session })
        compose.setContent {
            val state = store.state.collectAsState().value
            Box(Modifier.widthIn(max = width.dp).heightIn(max = height.dp).fillMaxSize().background(Color(0xFF17181B)).testTag("quiz-viewport")) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    NativeQuizEditor(repository.quizzes(state), repository.isManaged("quizzes"), false,
                        onSave = { editing, original, set -> repository.saveQuiz(editing, original, set) },
                        onRemove = { index, set -> repository.removeQuiz(index, set) })
                }
            }
        }
        return repository
    }

    private fun stored(store: PanelStore) = runBlocking { NativeQuizRepository(store).sets() }
    private fun node(description: String) = compose.onNodeWithContentDescription(description).performScrollTo()
    private fun type(description: String, text: String) = node(description).performTextReplacement(text)
    /** On a 540dp screen the IME leaves little room and its inset animates; act only once the viewport settles. */
    private fun keyboardClosed() {
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        var last: androidx.compose.ui.geometry.Rect? = null
        compose.waitUntil(5_000) {
            val now = compose.onNodeWithTag("quiz-viewport").fetchSemanticsNode().boundsInWindow
            (now == last).also { last = now; if (!it) android.os.SystemClock.sleep(100) }
        }
    }
    private fun tap(text: String) { keyboardClosed(); compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick() }
    private fun shown(text: String) {
        keyboardClosed()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText(text).performScrollTo().assertIsDisplayed() }.isSuccess }
    }
    private fun choose(question: Int, answer: Int) {
        keyboardClosed()
        node("Question $question correct answer").performClick()
        compose.onNode(hasText("Answer $answer") and hasClickAction()).performClick()
    }

    @Test fun createsASetThatTheKidQuizCanRead() {
        val store = store()
        show(store)
        tap("Add quiz")
        compose.onNode(hasText("Add quiz") and hasClickAction()).assertIsNotEnabled()
        node("Quiz reward").assertTextEquals("15")
        type("Quiz name", "  Animals ")
        type("Quiz reward", "10")
        type("Question 1", "Which animal barks?")
        type("Question 1 answer 1", "Cat")
        type("Question 1 answer 2", "Dog")
        node("Question 1 correct answer").assertTextContains("Choose answer")
        choose(1, 2)
        tap("Save quiz")
        compose.waitUntil(5_000) { stored(store).isNotEmpty() }
        assertEquals(listOf(NativeQuizSet("Animals", 10, listOf(NativeQuizQuestion("Which animal barks?", listOf("Cat", "Dog"), 1)))), stored(store))
        compose.onNodeWithText("Animals").assertIsDisplayed()
        compose.onNodeWithText("10 min").assertIsDisplayed()
        compose.onNodeWithContentDescription("Quiz name").assertDoesNotExist()
        assertTrue(runBlocking { NativeQuizRepository(store).canStart(60, System.currentTimeMillis()) })
    }

    @Test fun incompleteDraftShowsTheWebErrorAndSavesNothing() {
        val store = store()
        show(store)
        tap("Add quiz")
        type("Quiz name", "Empty")
        tap("Save quiz")
        shown("Check the questions and answers.")
        type("Question 1", "Pick B")
        type("Question 1 answer 1", "A")
        type("Question 1 answer 2", "B")
        type("Quiz reward", "")
        choose(1, 2)
        tap("Save quiz")
        shown("Check the questions and answers.")
        type("Quiz reward", "61")
        tap("Save quiz")
        shown("Check the questions and answers.")
        assertTrue(stored(store).isEmpty())
        tap("Cancel")
        compose.onNodeWithContentDescription("Quiz name").assertDoesNotExist()
        compose.onNodeWithText("Check the questions and answers.").assertDoesNotExist()
        assertTrue(stored(store).isEmpty())
    }

    @Test fun editsAnswersAndQuestionsWithinTheWebLimits() {
        val store = store("[$numbers]")
        show(store)
        tap("Numbers")
        node("Quiz name").assertTextEquals("Numbers")
        node("Question 1 correct answer").assertTextContains("Answer 2")
        node("Question 1 remove answer").assertIsNotEnabled()
        node("Remove question 1").assertIsNotEnabled()
        node("Question 1 add answer").performClick()
        node("Question 1 add answer").performClick()
        node("Question 1 add answer").assertIsNotEnabled()
        type("Question 1 answer 3", "5")
        type("Question 1 answer 4", "22")
        choose(1, 4)
        node("Question 1 remove answer").performClick()
        node("Question 1 correct answer").assertTextContains("Choose answer")
        choose(1, 2)
        tap("Add question")
        type("Question 2", "What is three plus three?")
        type("Question 2 answer 1", "6")
        type("Question 2 answer 2", "7")
        choose(2, 1)
        node("Remove question 1").assertIsEnabled()
        type("Quiz reward", "20")
        tap("Save quiz")
        compose.waitUntil(5_000) { stored(store).firstOrNull()?.reward == 20 }
        assertEquals(NativeQuizSet("Numbers", 20, listOf(NativeQuizQuestion("What is two plus two?", listOf("3", "4", "5"), 1),
            NativeQuizQuestion("What is three plus three?", listOf("6", "7"), 0))), stored(store).single())
        tap("Numbers")
        node("Remove question 1").performClick()
        node("Question 1").assertTextEquals("What is three plus three?")
        tap("Save quiz")
        compose.waitUntil(5_000) { stored(store).single().questions.size == 1 }
        assertEquals("What is three plus three?", stored(store).single().questions.single().q)
    }

    @Test fun removeNeedsTwoTapsAndCancelKeepsTheSet() {
        val store = store("[$numbers,${numbers.replace("Numbers", "Colors")}]")
        show(store)
        compose.onNodeWithContentDescription("Remove Colors").performClick()
        compose.onNodeWithText("Remove").assertIsDisplayed()
        assertEquals(2, stored(store).size)
        compose.onNodeWithContentDescription("Confirm removing Colors").performClick()
        compose.waitUntil(5_000) { stored(store).size == 1 }
        assertEquals("Numbers", stored(store).single().name)
        compose.onNodeWithText("Colors").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove Numbers").performClick()
        compose.mainClock.advanceTimeBy(4_500)
        compose.waitUntil(6_000) { compose.onAllNodesWithContentDescription("Remove Numbers").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, stored(store).size)
    }

    @Test fun managedSetsAreReadOnly() {
        ManagedSettingsFile.accept("""{"version":2,"quizzes":[{"name":"School set","reward":10,"questions":[{"q":"Pick B","answers":["A","B"],"correct":1}]}]}""")
        val store = store("[$numbers]")
        show(store)
        compose.onNodeWithText("School set").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Numbers").assertDoesNotExist()
        compose.onNodeWithText("Add quiz").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove School set").assertDoesNotExist()
        compose.onNodeWithText("School set").performClick()
        compose.onNodeWithContentDescription("Quiz name").assertDoesNotExist()
    }

    @Test fun twentySetsDisableAdd() {
        val store = store((0 until NativeQuizEditorPolicy.MAX_SETS).joinToString(",", "[", "]") { numbers.replace("Numbers", "Set $it") })
        show(store)
        compose.onNode(hasText("Add quiz") and hasClickAction()).performScrollTo().assertIsNotEnabled()
    }

    @Test fun expiredAdminSessionKeepsTheDraftAndAsksForThePin() {
        val store = store()
        show(store)
        tap("Add quiz")
        type("Quiz name", "Late")
        type("Question 1", "Pick A")
        type("Question 1 answer 1", "A")
        type("Question 1 answer 2", "B")
        choose(1, 1)
        session = false
        tap("Save quiz")
        shown("Enter Admin PIN again.")
        node("Quiz name").assertTextEquals("Late")
        assertTrue(stored(store).isEmpty())
    }

    @Test fun adminContentHostsTheEditorWithManagedHeading() {
        ManagedSettingsFile.accept("""{"version":2,"quizzes":[{"name":"School set","reward":10,"questions":[{"q":"Pick B","answers":["A","B"],"correct":1}]}]}""")
        val store = store()
        val repository = NativeAdminRepository(store, { true })
        compose.setContent { val state = store.state.collectAsState().value; NativeAdminScreen(state, repository, {}, initialSection = "Content") }
        compose.onNodeWithTag("native-admin-list").performScrollToNode(hasText("School set"))
        compose.onNodeWithText("Quizzes · Managed").assertExists()
        compose.onNodeWithText("Quiz editor").assertDoesNotExist()
    }

    /** Phone, tablet and TV viewports, captured for the side-by-side check with the WebView screenshots. */
    @Test fun draftFitsPhoneTabletAndTvWidths() {
        val output = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "quiz-editor").apply { mkdirs() }
        val store = store("[$numbers]")
        val viewport = mutableStateOf(400 to 860)
        val repository = NativeAdminRepository(store, { true })
        compose.setContent {
            val state = store.state.collectAsState().value
            Box(Modifier.widthIn(max = viewport.value.first.dp).heightIn(max = viewport.value.second.dp).fillMaxSize().background(Color(0xFF17181B)).testTag("quiz-viewport")) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp)) {
                    NativeQuizEditor(repository.quizzes(state), false, false, onSave = { _, _, _ -> }, onRemove = { _, _ -> })
                }
            }
        }
        for ((name, size) in listOf("phone" to (400 to 860), "tablet" to (1000 to 760), "tv" to (920 to 500))) {
            viewport.value = size
            tap("Add quiz")
            type("Quiz name", "Animals")
            type("Question 1", "Which animal barks?")
            type("Question 1 answer 1", "Cat")
            type("Question 1 answer 2", "Dog")
            compose.onNodeWithTag("quiz-viewport").captureToImage().asAndroidBitmap()
                .compress(Bitmap.CompressFormat.PNG, 100, File(output, "native-quiz-editor-$name.png").outputStream())
            node("Question 1 correct answer").assertIsDisplayed()
            compose.onNode(hasText("Save quiz") and hasClickAction()).performScrollTo().assertIsDisplayed()
            tap("Cancel")
        }
    }
}

private class QuizScreenDisk : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
    private val values = MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
    override val data = values
    override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) = transform(values.value).also { values.value = it }
}
