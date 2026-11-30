package com.orgista.openpanel

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class NativeQuizEditorTest {
    private val question = NativeQuizQuestion("What is two plus two?", listOf("3", "4"), 1)
    private val numbers = NativeQuizSet("Numbers", 5, listOf(question))

    /** Each case mirrors a branch of validQuizSet in quizzes.ts. */
    @Test fun validationMatchesTheWebLimits() {
        fun q(text: String = "Q", answers: List<String> = listOf("A", "B"), correct: Int = 0) = NativeQuizQuestion(text, answers, correct)
        fun set(name: String = "N", reward: Int = 15, questions: List<NativeQuizQuestion> = listOf(q())) = NativeQuizSet(name, reward, questions)
        val valid = listOf(set(name = "x".repeat(80)), set(reward = 1), set(reward = 60), set(questions = List(50) { q() }),
            set(questions = listOf(q(answers = List(4) { "A$it" }, correct = 3))), set(questions = listOf(q(text = "q".repeat(500), answers = listOf("a".repeat(200), "B")))))
        val invalid = listOf(set(name = ""), set(name = "   "), set(name = "x".repeat(81)), set(reward = 0), set(reward = 61),
            set(questions = emptyList()), set(questions = List(51) { q() }), set(questions = listOf(q(text = " "))),
            set(questions = listOf(q(text = "q".repeat(501)))), set(questions = listOf(q(answers = listOf("A")))),
            set(questions = listOf(q(answers = List(5) { "A$it" }))), set(questions = listOf(q(answers = listOf("A", " ")))),
            set(questions = listOf(q(answers = listOf("a".repeat(201), "B")))), set(questions = listOf(q(correct = -1))),
            set(questions = listOf(q(correct = 2))))
        valid.forEach { assertTrue(it.toString(), NativeQuizRules.valid(it)) }
        invalid.forEach { assertFalse(it.toString(), NativeQuizRules.valid(it)) }
    }

    @Test fun draftsTrimLikeTheWebAndRemoveAnswerClearsItsChoice() {
        val draft = NativeQuizSet("  Animals ", 10, listOf(NativeQuizQuestion(" Which barks? ", listOf(" Dog", "Cat ", " Cow "), 2)))
        val trimmed = NativeQuizEditorPolicy.trimmed(draft)
        assertEquals(NativeQuizSet("Animals", 10, listOf(NativeQuizQuestion("Which barks?", listOf("Dog", "Cat", "Cow"), 2))), trimmed)
        assertEquals(-1, NativeQuizEditorPolicy.removeAnswer(trimmed.questions[0]).correct)
        assertEquals(listOf("Dog", "Cat"), NativeQuizEditorPolicy.removeAnswer(trimmed.questions[0]).answers)
        assertEquals(0, NativeQuizEditorPolicy.removeAnswer(trimmed.questions[0].copy(correct = 0)).correct)
        assertFalse(NativeQuizRules.valid(NativeQuizEditorPolicy.blankSet()))
        assertEquals(15, NativeQuizEditorPolicy.blankSet().reward)
    }

    @Test fun encodingIsTheWebStorageFormat() {
        val stored = JSONArray(NativeQuizEditorPolicy.encode(listOf(numbers)))
        val set = stored.getJSONObject(0)
        assertEquals(setOf("name", "reward", "questions"), set.keys().asSequence().toSet())
        assertEquals(setOf("q", "answers", "correct"), set.getJSONArray("questions").getJSONObject(0).keys().asSequence().toSet())
        assertEquals(numbers, NativeQuizEditorPolicy.decodeDraft(set))
    }

    @Test fun createEditAndRemovePersistForTheKidQuiz() = withStore { store, reopen ->
        var session = true
        val admin = NativeAdminRepository(store, { session })
        val kid = NativeQuizRepository(store)
        admin.saveQuiz(null, null, numbers)
        val animals = NativeQuizSet("Animals", 10, listOf(NativeQuizQuestion("Which barks?", listOf("Cat", "Dog"), 1)))
        admin.saveQuiz(null, null, animals)
        assertEquals(listOf(numbers, animals), kid.sets())
        val edited = animals.copy(reward = 20, questions = animals.questions + NativeQuizQuestion("Which meows?", listOf("Cat", "Dog", "Cow"), 0))
        admin.saveQuiz(1, animals, edited)
        assertEquals(listOf(numbers, edited), kid.sets())
        admin.removeQuiz(0, numbers)
        assertEquals(listOf(edited), kid.sets())
        assertEquals(listOf(edited), NativeQuizRepository(reopen()).sets())
        assertTrue(kid.canStart(60, System.currentTimeMillis()))
        session = false
        try { admin.removeQuiz(0, edited); fail("Expired session") } catch (expected: SecurityException) { }
        try { admin.saveQuiz(null, null, numbers); fail("Expired session") } catch (expected: SecurityException) { }
        assertEquals(listOf(edited), kid.sets())
    }

    @Test fun invalidSetsStaleEditsAndTheTwentySetLimitAreRejected() = withStore { store, _ ->
        val admin = NativeAdminRepository(store, { true })
        try { admin.saveQuiz(null, null, numbers.copy(reward = 0)); fail("Invalid reward") } catch (expected: IllegalArgumentException) { }
        assertNull(store.snapshot().values["openpanel.quizzes.v1"])
        repeat(NativeQuizEditorPolicy.MAX_SETS) { admin.saveQuiz(null, null, numbers.copy(name = "Set $it")) }
        try { admin.saveQuiz(null, null, numbers); fail("Twenty-one sets") } catch (expected: IllegalArgumentException) { }
        try { admin.saveQuiz(0, numbers, numbers.copy(reward = 9)); fail("Stale edit") } catch (expected: IllegalArgumentException) { }
        try { admin.removeQuiz(1, numbers.copy(name = "Set 0")); fail("Stale remove") } catch (expected: IllegalArgumentException) { }
        assertEquals(NativeQuizEditorPolicy.MAX_SETS, NativeQuizRepository(store).sets().size)
    }

    @Test fun managedQuizSetsAreReadOnlyAndShownInsteadOfLocal() = withStore { store, _ ->
        val previous = ManagedSettingsFile.acceptedContents()
        try {
            val admin = NativeAdminRepository(store, { true })
            admin.saveQuiz(null, null, numbers)
            ManagedSettingsFile.accept("""{"version":2,"quizzes":[{"name":"Managed","reward":10,"questions":[{"q":"Pick B","answers":["A","B"],"correct":1}]}]}""")
            assertTrue(admin.isManaged("quizzes"))
            assertEquals(listOf("Managed"), admin.quizzes(store.snapshot()).map { it.name })
            try { admin.saveQuiz(null, null, numbers.copy(name = "Local")); fail("Managed") } catch (expected: IllegalArgumentException) { }
            try { admin.removeQuiz(0, admin.quizzes(store.snapshot())[0]); fail("Managed") } catch (expected: IllegalArgumentException) { }
            assertEquals(listOf(numbers), JSONArray(store.snapshot().values.getValue("openpanel.quizzes.v1")).let { stored ->
                (0 until stored.length()).map { NativeQuizEditorPolicy.decodeDraft(stored.getJSONObject(it)) }
            })
        } finally { ManagedSettingsFile.accept(previous) }
    }

    @Test fun unreadableLocalQuizzesStartFromAnEmptyListLikeGetQuizzes() = withStore { store, _ ->
        store.updateState(mapOf("openpanel.quizzes.v1" to "{broken")) { }
        val admin = NativeAdminRepository(store, { true })
        assertTrue(admin.quizzes(store.snapshot()).isEmpty())
        admin.saveQuiz(null, null, numbers)
        assertEquals(listOf(numbers), admin.quizzes(store.snapshot()))
    }

    private fun withStore(block: suspend (PanelStore, () -> PanelStore) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val disk = QuizMemoryDisk()
            val native = MutableStateFlow(NativePanelState("standalone", false, null, false, false))
            val store = PanelStore(disk, scope, native)
            store.importWebState(emptyMap())
            block(store) { PanelStore(disk, scope, native) }
        } finally { scope.cancel() }
    }
}

private class QuizMemoryDisk : DataStore<Preferences> {
    private val values = MutableStateFlow(emptyPreferences())
    override val data = values
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = transform(values.value).also { values.value = it }
}
