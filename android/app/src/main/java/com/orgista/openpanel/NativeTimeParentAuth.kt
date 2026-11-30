package com.orgista.openpanel

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun NativeTimeParentAuth(
    repository: NativePinRepository, question: String, remoteMode: Boolean,
    busy: Boolean, error: String?, onPin: (String) -> Unit, onAuthenticated: () -> Unit, onCancel: () -> Unit,
) {
    var recovery by remember { mutableStateOf(false) }
    var showPinError by remember { mutableStateOf(true) }
    var reset by remember { mutableStateOf(false) }
    var authenticated by remember { mutableStateOf(false) }
    DisposableEffect(repository) {
        onDispose { if (recovery && !authenticated) repository.clearAdminSession() }
    }
    var answer by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val cardPadding = if (homeWindowSize().width >= 640) 32.dp else 24.dp
    val keyboard = LocalSoftwareKeyboardController.current
    fun back() {
        keyboard?.hide()
        repository.clearAdminSession()
        recovery = false; reset = false; answer = ""; message = null
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { answer = it }
        }
    }
    fun verifyAnswer() {
        if (checking) return
        checking = true
        scope.launch {
            try {
                if (repository.verifyAdminAnswer(answer)) { keyboard?.hide(); answer = ""; message = null; reset = true }
                else {
                    val wait = repository.lockoutRemaining(NativePinKind.Admin)
                    message = if (wait > 0) "Too many attempts. Try again in ${(wait + 999) / 1000}s." else "That answer doesn't match."
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: AdminPinNotSaved) { message = "Answer accepted, but this device could not update its Admin lock. Try again." }
            catch (_: Exception) { message = "Could not verify admin access. Try again." }
            finally { checking = false }
        }
    }
    when {
        reset -> NativeKidPinEditor(false, remoteMode, admin = true, onSave = {
            repository.changeAdminPin(requireNotNull(it)); authenticated = true; onAuthenticated()
        }, onCancel = { back(); onCancel() })
        !recovery -> NativePinScreen(title = "Enter Admin PIN", remoteMode = remoteMode, busy = busy, error = if (showPinError) error else null,
            onComplete = { showPinError = true; onPin(it) }, onCancel = onCancel, onForgot = { showPinError = false; recovery = true })
        else -> {
            BackHandler { if (!checking) back() }
            Column(Modifier.widthIn(max = 448.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .background(PinMaterial, RoundedCornerShape(28.dp)).border(1.dp, PinHairline, RoundedCornerShape(28.dp)).padding(cardPadding),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Canvas(Modifier.size(24.dp)) {
                        val stroke = 2.dp.toPx()
                        drawCircle(Color(0xFF409CFF), size.minDimension * .42f, style = Stroke(stroke))
                        drawArc(Color(0xFF409CFF), 210f, 270f, false, topLeft = Offset(size.width * .35f, size.height * .27f),
                            size = androidx.compose.ui.geometry.Size(size.width * .3f, size.height * .3f), style = Stroke(stroke, cap = StrokeCap.Round))
                        drawLine(Color(0xFF409CFF), Offset(size.width * .5f, size.height * .55f), Offset(size.width * .5f, size.height * .65f), stroke, StrokeCap.Round)
                        drawCircle(Color(0xFF409CFF), stroke / 2, Offset(size.width * .5f, size.height * .77f))
                    }
                    Text("Reset PIN", style = SessionTextStyle, color = Color.White, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                }
                Text(question.ifEmpty { "Answer your security question" }, style = SessionTextStyle, color = SessionSecondary,
                    fontSize = 16.sp, lineHeight = 24.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp, bottom = 24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicTextField(answer, { answer = it }, enabled = !checking, singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { verifyAnswer() }),
                        textStyle = SessionTextStyle.copy(color = Color.White, fontSize = 16.sp, lineHeight = 24.sp), cursorBrush = SolidColor(Color(0xFF0A84FF)),
                        modifier = Modifier.semantics(mergeDescendants = true) {}.weight(1f).heightIn(min = 48.dp).background(Color(0xFF090909), RoundedCornerShape(10.dp))
                            .border(1.dp, Color(0xFF555555), RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                        decorationBox = { field -> Box {
                            if (answer.isEmpty()) Text("Your answer", color = Color(0xFF777777), fontSize = 16.sp)
                            field()
                        } })
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        SessionButton("", Modifier.fillMaxSize().background(Color(0xFF28292C), RoundedCornerShape(10.dp)), label = "Answer by voice", enabled = !checking, fillAlpha = 0f, radius = 10, onClick = {
                            try {
                                voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT, "Say your recovery answer"))
                            } catch (_: ActivityNotFoundException) { message = "Voice input isn't available right now." }
                            catch (_: SecurityException) { message = "Voice input isn't available right now." }
                        })
                        Canvas(Modifier.size(20.dp)) {
                            val stroke = 2.dp.toPx()
                            drawRoundRect(Color.White, Offset(size.width * .35f, 0f), androidx.compose.ui.geometry.Size(size.width * .3f, size.height * .65f),
                                androidx.compose.ui.geometry.CornerRadius(size.width * .15f), style = Stroke(stroke))
                            drawArc(Color.White, 0f, 180f, false, Offset(size.width * .2f, size.height * .25f),
                                androidx.compose.ui.geometry.Size(size.width * .6f, size.height * .6f), style = Stroke(stroke, cap = StrokeCap.Round))
                            drawLine(Color.White, Offset(size.width * .5f, size.height * .85f), Offset(size.width * .5f, size.height), stroke, StrokeCap.Round)
                        }
                    }
                }
                message?.let { Text(it, style = SessionTextStyle, color = Color(0xFFFFC8C4), fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Assertive }) }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SessionButton("Back", Modifier.weight(1f), enabled = !checking, transparent = true, fontSize = 16,
                        fontWeight = FontWeight.SemiBold, textColor = Color(0xFF0A84FF), onClick = ::back)
                    SessionButton(if (checking) "Checking…" else "Verify", Modifier.weight(1f).height(48.dp).background(Color(0xFF0A84FF), RoundedCornerShape(10.dp)),
                        enabled = !checking, fillAlpha = 0f, fontSize = 16, fontWeight = FontWeight.SemiBold, radius = 10, onClick = ::verifyAnswer)
                }
            }
        }
    }
}
