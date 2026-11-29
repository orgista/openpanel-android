package com.orgista.openpanel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Editing rules of QuizEditor.tsx and quizzes.ts; validity itself is NativeQuizRules.valid. */
object NativeQuizEditorPolicy {
    const val MAX_SETS = 20
    const val MAX_QUESTIONS = 50
    const val MAX_ANSWERS = 4
    const val MIN_ANSWERS = 2

    fun blankQuestion() = NativeQuizQuestion("", listOf("", ""), -1)
    fun blankSet() = NativeQuizSet("", 15, listOf(blankQuestion()))

    fun trimmed(set: NativeQuizSet) = set.copy(name = set.name.trim(), questions = set.questions.map { question ->
        question.copy(q = question.q.trim(), answers = question.answers.map(String::trim))
    })

    /** Removing the last answer clears the correct choice when it pointed at that answer, as on the web. */
    fun removeAnswer(question: NativeQuizQuestion) = question.copy(answers = question.answers.dropLast(1),
        correct = if (question.correct == question.answers.lastIndex) -1 else question.correct)

    fun encode(sets: List<NativeQuizSet>): String = JSONArray(sets.map(::encodeSet)).toString()

    fun encodeSet(set: NativeQuizSet): JSONObject = JSONObject().put("name", set.name).put("reward", set.reward)
        .put("questions", JSONArray(set.questions.map { JSONObject().put("q", it.q).put("answers", JSONArray(it.answers)).put("correct", it.correct) }))

    /** A draft may be incomplete; it is only validated when saved. */
    fun decodeDraft(value: JSONObject): NativeQuizSet {
        val questions = value.getJSONArray("questions")
        return NativeQuizSet(value.getString("name"), value.getInt("reward"), (0 until questions.length()).map { index ->
            val question = questions.getJSONObject(index)
            val answers = question.getJSONArray("answers")
            NativeQuizQuestion(question.getString("q"), (0 until answers.length()).map { answers.getString(it) }, question.getInt("correct"))
        })
    }
}

private data class QuizDraft(val editing: Int?, val original: NativeQuizSet?, val set: NativeQuizSet)

private val QuizDraftSaver = Saver<QuizDraft?, String>(
    save = { draft -> draft?.let { JSONObject().put("editing", it.editing ?: -1)
        .put("original", it.original?.let(NativeQuizEditorPolicy::encodeSet) ?: JSONObject.NULL)
        .put("set", NativeQuizEditorPolicy.encodeSet(it.set)).toString() } ?: "" },
    restore = { saved -> if (saved.isEmpty()) null else JSONObject(saved).let { value ->
        QuizDraft(value.getInt("editing").takeIf { it >= 0 }, value.optJSONObject("original")?.let(NativeQuizEditorPolicy::decodeDraft),
            NativeQuizEditorPolicy.decodeDraft(value.getJSONObject("set")))
    } },
)

private val QuizAccent = Color(0xFF0A84FF)
private val QuizDestructive = Color(0xFFFF453A)
private val QuizGroup = Color(118, 118, 128).copy(alpha = .18f)
private val QuizHairline = Color.White.copy(alpha = .08f)
private val QuizSecondary = Color.White.copy(alpha = .6f)
private val QuizFieldBackground = Color(0xFF171717)
private val QuizFieldBorder = Color(0xFF525252)

/** The Admin Content quiz editor. Managed sets are listed read-only. */
@Composable
fun NativeQuizEditor(quizzes: List<NativeQuizSet>, managed: Boolean, disabled: Boolean,
                     onSave: suspend (editing: Int?, original: NativeQuizSet?, set: NativeQuizSet) -> Unit,
                     onRemove: suspend (index: Int, set: NativeQuizSet) -> Unit) {
    var draft by rememberSaveable(stateSaver = QuizDraftSaver) { mutableStateOf<QuizDraft?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val locked = disabled || saving
    fun perform(failure: String, action: suspend () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try { action(); error = null }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (denied: SecurityException) { error = "Enter Admin PIN again." }
            catch (failed: Exception) { error = failure }
            finally { saving = false }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(QuizGroup)) {
            quizzes.forEachIndexed { index, quiz ->
                if (index > 0) QuizDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    QuizPlainButton(quiz.name, Color.White, enabled = !managed && !locked, modifier = Modifier.weight(1f), fill = true, emphasized = true) {
                        draft = QuizDraft(index, quiz, quiz); error = null
                    }
                    Text("${quiz.reward} min", color = QuizSecondary, fontSize = 17.sp)
                    if (!managed) QuizRemoveButton(quiz.name, locked) {
                        perform("Could not remove quiz. Try again.") { onRemove(index, quiz); draft = null }
                    }
                }
            }
            if (!managed) {
                if (quizzes.isNotEmpty()) QuizDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    QuizPlainButton("Add quiz", QuizAccent, enabled = !locked && quizzes.size < NativeQuizEditorPolicy.MAX_SETS && draft == null,
                        icon = "M5 12h14 M12 5v14", modifier = Modifier.weight(1f), fill = true) {
                        draft = QuizDraft(null, null, NativeQuizEditorPolicy.blankSet()); error = null
                    }
                }
            }
        }
        val current = draft
        if (current != null && !managed) QuizDraftCard(current.set, locked, onChange = { draft = current.copy(set = it) },
            onCancel = { draft = null; error = null }) {
            val next = NativeQuizEditorPolicy.trimmed(current.set)
            if (!NativeQuizRules.valid(next)) error = "Check the questions and answers."
            else perform("Could not save quiz. Try again.") { onSave(current.editing, current.original, next); draft = null }
        }
        error?.let { Text(it, color = Color(0xFFFFC8C4), fontSize = 17.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
    }
}

@Composable
private fun QuizDraftCard(set: NativeQuizSet, locked: Boolean, onChange: (NativeQuizSet) -> Unit, onCancel: () -> Unit, onSave: () -> Unit) {
    fun change(index: Int, question: NativeQuizQuestion) = onChange(set.copy(questions = set.questions.mapIndexed { i, current -> if (i == index) question else current }))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(QuizGroup).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        QuizField("Name", "Quiz name", set.name, 80, locked) { onChange(set.copy(name = it)) }
        QuizField("Reward (min)", "Quiz reward", if (set.reward > 0) set.reward.toString() else "", 2, locked, numeric = true) {
            onChange(set.copy(reward = it.toIntOrNull() ?: 0))
        }
        set.questions.forEachIndexed { index, question ->
            val number = index + 1
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                HorizontalDivider(color = QuizHairline)
                Text("QUESTION $number", color = QuizSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .78.sp,
                    modifier = Modifier.semantics { heading() })
                QuizField("Question", "Question $number", question.q, 500, locked, minLines = 3) { change(index, question.copy(q = it)) }
                question.answers.forEachIndexed { answerIndex, answer ->
                    QuizField("Answer ${answerIndex + 1}", "Question $number answer ${answerIndex + 1}", answer, 200, locked) { text ->
                        change(index, question.copy(answers = question.answers.mapIndexed { i, current -> if (i == answerIndex) text else current }))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Correct answer", color = Color.White, fontSize = 17.sp)
                    NativeValuePicker("Question $number correct answer", if (question.correct in question.answers.indices) question.correct.toString() else "Choose answer",
                        question.answers.indices.map { NativePickerOption(it.toString(), "Answer ${it + 1}") }, enabled = !locked) { change(index, question.copy(correct = it.toInt())) }
                }
                FlowRow(Modifier.fillMaxWidth().offset(x = (-12).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuizPlainButton("Add answer", QuizAccent, !locked && question.answers.size < NativeQuizEditorPolicy.MAX_ANSWERS,
                        description = "Question $number add answer") { change(index, question.copy(answers = question.answers + "")) }
                    QuizPlainButton("Remove answer", QuizAccent, !locked && question.answers.size > NativeQuizEditorPolicy.MIN_ANSWERS,
                        description = "Question $number remove answer") { change(index, NativeQuizEditorPolicy.removeAnswer(question)) }
                    QuizPlainButton("Remove question", QuizDestructive, !locked && set.questions.size > 1,
                        description = "Remove question $number") { onChange(set.copy(questions = set.questions.filterIndexed { i, _ -> i != index })) }
                }
            }
        }
        Row(Modifier.offset(x = (-12).dp)) {
            QuizPlainButton("Add question", QuizAccent, !locked && set.questions.size < NativeQuizEditorPolicy.MAX_QUESTIONS, icon = "M5 12h14 M12 5v14") {
                onChange(set.copy(questions = set.questions + NativeQuizEditorPolicy.blankQuestion()))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            HorizontalDivider(color = QuizHairline)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                QuizPlainButton("Cancel", QuizAccent, true, onClick = onCancel)
                QuizPlainButton("Save quiz", Color.White, !locked, filled = true, onClick = onSave)
            }
        }
    }
}

@Composable
private fun QuizDivider() = HorizontalDivider(Modifier.padding(start = 16.dp), color = QuizHairline)

@Composable
private fun QuizField(label: String, description: String, value: String, maxLength: Int, locked: Boolean,
                      numeric: Boolean = false, minLines: Int = 1, onChange: (String) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = Color.White.copy(alpha = .7f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        BasicTextField(value, onValueChange = { text -> onChange((if (numeric) text.filter(Char::isDigit) else text).take(maxLength)) },
            enabled = !locked, singleLine = minLines == 1, minLines = minLines, interactionSource = interaction,
            textStyle = TextStyle(color = Color.White, fontSize = 17.sp), cursorBrush = SolidColor(QuizAccent),
            keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = if (minLines > 1) 96.dp else 48.dp)
                    .background(QuizFieldBackground, RoundedCornerShape(10.dp))
                    .border(1.dp, if (focused) QuizAccent else QuizFieldBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = if (minLines > 1) Alignment.TopStart else Alignment.CenterStart) { inner() }
            })
    }
}

@Composable
private fun QuizPlainButton(text: String, color: Color, enabled: Boolean, modifier: Modifier = Modifier, icon: String? = null,
                            filled: Boolean = false, fill: Boolean = false, emphasized: Boolean = false, description: String? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else .5f)
        .border(if (focused) 3.dp else 0.dp, if (focused) QuizAccent else Color.Transparent, RoundedCornerShape(10.dp))
        .background(if (filled) QuizAccent else Color.Transparent, RoundedCornerShape(10.dp))
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
        .padding(horizontal = if (fill) 0.dp else if (filled) 20.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        icon?.let { QuizGlyph(it, color, Modifier.size(20.dp)) }
        Text(text, color = color, fontSize = 17.sp, fontWeight = if (filled || emphasized) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** Two-step remove like RemoveButton.tsx: arm, then confirm within four seconds. */
@Composable
private fun QuizRemoveButton(title: String, locked: Boolean, onRemove: () -> Unit) {
    var armed by remember(title) { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { delay(4_000); armed = false } }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (!focused) armed = false }
    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).alpha(if (locked) .5f else 1f)
        .border(if (focused) 3.dp else 0.dp, if (focused) QuizAccent else Color.Transparent, RoundedCornerShape(8.dp))
        .background(if (armed) Color(0xFFE7000B) else Color.Transparent, RoundedCornerShape(8.dp))
        .clickable(interactionSource = interaction, indication = null, enabled = !locked, role = Role.Button) {
            if (armed) { armed = false; onRemove() } else armed = true
        }
        .semantics { contentDescription = if (armed) "Confirm removing $title" else "Remove $title" }
        .padding(horizontal = if (armed) 16.dp else 12.dp), contentAlignment = Alignment.Center) {
        if (armed) Text("Remove", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        else QuizGlyph("M3 6h18 M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6 M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2 M10 11v6 M14 11v6", QuizDestructive, Modifier.size(16.dp))
    }
}

@Composable
private fun QuizGlyph(path: String, tint: Color, modifier: Modifier) {
    val vector = remember(path) {
        ImageVector.Builder(path.take(16), 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = null, stroke = SolidColor(Color.White),
            strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
    }
    Icon(vector, contentDescription = null, modifier = modifier, tint = tint)
}
