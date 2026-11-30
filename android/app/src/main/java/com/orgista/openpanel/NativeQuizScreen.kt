package com.orgista.openpanel

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class QuizSetChoice(val name: String, val reward: Int)
data class QuizScreenState(
    val name: String = "Quiz", val breakMode: Boolean = false,
    val sets: List<QuizSetChoice> = emptyList(), val question: String? = null, val answers: List<String> = emptyList(),
    val questionNumber: Int = 1, val questionCount: Int = 0, val requiresPerfect: Boolean = false,
    val answered: Boolean = false, val correct: Boolean = false, val correctAnswer: String = "",
    val earnedMinutes: Int? = null,
)

@Composable
fun NativeQuizScreen(state: QuizScreenState, remoteMode: Boolean = false,
    onChoose: (Int) -> Unit, onAnswer: (Int) -> Unit, onNext: () -> Unit, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    val finished = state.earnedMinutes != null
    BackHandler { onClose() }
    LaunchedEffect(remoteMode, state.questionNumber, state.answered, finished, state.question) {
        if (remoteMode) { inputMode.requestInputMode(InputMode.Keyboard); withFrameNanos { }; first.requestFocus() }
    }
    Box(Modifier.fillMaxSize().background(SessionBackground).safeDrawingPadding().verticalScroll(rememberScrollState())
        .semantics { paneTitle = if (state.breakMode) "Quiz break" else "Quiz" }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(32.dp), verticalArrangement = Arrangement.Top) {
            // Android accessibility needs a fresh node when the exit action changes.
            key(finished, state.breakMode) {
                SessionButton(if (finished) "Done" else if (state.breakMode) "Admin" else "Back",
                    Modifier.then(if (finished || (state.question == null && state.sets.isEmpty())) Modifier.focusRequester(first) else Modifier), fillAlpha = .12f, fontWeight = FontWeight.Medium, onClick = onClose)
            }
            Text(if (state.breakMode) "Quiz break" else state.name, style = SessionTextStyle, lineHeight = 48.sp, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 24.dp).semantics { heading() })
            if (state.breakMode) Text(state.name, style = SessionTextStyle, lineHeight = 27.sp, color = Color.White, fontSize = 18.sp)
            when {
                finished -> Text("You earned ${state.earnedMinutes} ${if (state.earnedMinutes == 1) "minute" else "minutes"}.", style = SessionTextStyle, lineHeight = 27.sp, color = Color.White, fontSize = 18.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                state.question != null -> {
                    Text("Question ${state.questionNumber} of ${state.questionCount}", style = SessionTextStyle, lineHeight = 27.sp, color = Color.White, fontSize = 18.sp)
                    if (state.requiresPerfect) Text("Answer every question correctly to earn time.", modifier = Modifier.padding(top = 16.dp), style = SessionTextStyle, lineHeight = 27.sp, color = Color.White, fontSize = 18.sp)
                    Text(state.question, style = SessionTextStyle, lineHeight = 36.sp, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp).semantics { heading() })
                    Column(Modifier.padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        state.answers.forEachIndexed { index, answer ->
                            SessionButton(answer, Modifier.fillMaxWidth().then(if (!state.answered && index == 0) Modifier.focusRequester(first) else Modifier), enabled = !state.answered, alignStart = true, fillAlpha = .12f, fontWeight = FontWeight.Medium, onClick = { onAnswer(index) })
                        }
                    }
                    if (state.answered) {
                        Text(if (state.correct) "Correct." else "Correct answer: ${state.correctAnswer}.", style = SessionTextStyle, lineHeight = 27.sp, color = Color.White, fontSize = 18.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        SessionButton("Next", Modifier.focusRequester(first), onClick = onNext)
                    }
                }
                state.sets.isEmpty() -> Text("No quiz questions yet. Ask a parent.", style = SessionTextStyle, lineHeight = 27.sp, color = Color.White, fontSize = 18.sp)
                else -> Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    state.sets.forEachIndexed { index, set ->
                        SessionButton(set.name, Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier), trailingText = "${set.reward} min", fillAlpha = .12f, fontWeight = FontWeight.Medium, onClick = { onChoose(index) })
                    }
                }
            }
        }
    }
}
