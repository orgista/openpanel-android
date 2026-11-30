package com.orgista.openpanel

import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val SessionBackground = Color(0xFF0C0F14)
val SessionSecondary = Color.White.copy(alpha = .6f)

/** PIN digits intentionally use remember, never saveable state or a ViewModel. */
@Composable
fun NativePinScreen(
    title: String = "Enter PIN", error: String? = null, busy: Boolean = false,
    remoteMode: Boolean = false, onComplete: (String) -> Unit, onCancel: () -> Unit, onForgot: (() -> Unit)? = null, backdrop: (@Composable () -> Unit)? = null, rectangularKeys: Boolean = remoteMode,
    scrollContainer: Boolean = true,
) {
    var digits by remember(title) { mutableStateOf("") }
    val keyFocus = remember { List(12) { FocusRequester() } }
    val cancelFocus = remember { FocusRequester() }
    val first = keyFocus[0]
    val inputMode = LocalInputModeManager.current
    val height = homeWindowSize().height
    val scroll = rememberScrollState()
    val compact = height <= 700
    val short = height <= 480
    val cardPadding = if (rectangularKeys || compact) 16.dp else 24.dp
    val rowGap = if (rectangularKeys) 8.dp else if (short) 4.dp else if (compact) 8.dp else 12.dp
    val keySize = (height * .095f).coerceIn(if (short) 36f else 52f, if (short) 48f else 76f).dp
    val digit: (String) -> Unit = { value ->
        if (!busy && digits.length < 4) {
            val next = digits + value
            if (next.length == 4) { digits = ""; onComplete(next) } else digits = next
        }
    }
    BackHandler { if (!busy) onCancel() }
    LaunchedEffect(remoteMode) { if (remoteMode) { inputMode.requestInputMode(InputMode.Keyboard); withFrameNanos { }; first.requestFocus() } }
    Surface(color = if (backdrop == null) PinMaterial else Color.Transparent, shape = RoundedCornerShape(if (rectangularKeys) 24.dp else 28.dp), border = androidx.compose.foundation.BorderStroke(1.dp, PinHairline),
        shadowElevation = 25.dp,
        modifier = Modifier.widthIn(max = 448.dp).fillMaxWidth()
            .then(if (scrollContainer) Modifier.heightIn(max = height.dp).verticalScroll(scroll) else Modifier).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount != 0) false
            else when (val code = event.nativeKeyEvent.keyCode) {
                in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> { digit((code - android.view.KeyEvent.KEYCODE_0).toString()); true }
                android.view.KeyEvent.KEYCODE_DEL, android.view.KeyEvent.KEYCODE_FORWARD_DEL -> { if (!busy) digits = digits.dropLast(1); true }
                else -> false
            }
        }) {
        Box {
            if (backdrop != null) Box(Modifier.matchParentSize()) {
                backdrop()
                Box(Modifier.fillMaxSize().background(PinMaterial))
            }
            Column(Modifier.padding(horizontal = cardPadding + 1.dp, vertical = if (rectangularKeys) 12.dp else if (short) 9.dp else cardPadding + 1.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = SessionTextStyle, fontSize = if (rectangularKeys) 24.sp else if (short) 22.sp else 28.sp, lineHeight = if (rectangularKeys) 32.sp else if (short) 26.sp else 34.sp, fontWeight = if (rectangularKeys) FontWeight.SemiBold else FontWeight.Bold, color = Color(0xFFFAFAFA), modifier = Modifier.semantics { heading() })
                if (remoteMode) Text("Use the D-pad and OK on the TV remote.", fontSize = 14.sp, color = SessionSecondary, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = if (rectangularKeys) 20.dp else if (short) 6.dp else if (compact) 12.dp else 20.dp, bottom = if (rectangularKeys) 12.dp else if (short) 6.dp else if (compact) 14.dp else 24.dp).semantics { contentDescription = "${digits.length} of 4 PIN digits entered" }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(4) { index ->
                        Box(Modifier.size(13.dp).graphicsLayer {
                            // Tailwind's scale property survives the touch styles' transform reset.
                            val scale = if (index < digits.length) 1f else if (index == digits.length) .9f else .75f
                            scaleX = scale; scaleY = scale
                        }.border(1.5.dp, if (!rectangularKeys) Color.White else if (index == digits.length) Color(0xFF60A5FA) else Color.Transparent, CircleShape)
                            .background(if (index < digits.length) Color.White else if (rectangularKeys && index != digits.length) Color(0xFF525252) else Color.Transparent, CircleShape))
                    }
                }
                if (error != null && digits.isEmpty()) Text(error, color = if (rectangularKeys) Color(0xFFF87171) else Color(0xFFFFC8C4), fontSize = if (rectangularKeys) 13.sp else 14.sp, modifier = Modifier.padding(bottom = if (rectangularKeys) 8.dp else 16.dp).semantics { liveRegion = LiveRegionMode.Assertive })
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("clear", "0", "delete")).forEachIndexed { row, keys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(if (rectangularKeys) 8.dp else 20.dp), modifier = Modifier.padding(bottom = if (row == 3) 0.dp else rowGap)) {
                        keys.forEachIndexed { column, key ->
                            val index = row * 3 + column
                            SessionButton(if (key == "clear") "Clear" else if (key == "delete") "" else key,
                                modifier = (if (rectangularKeys) Modifier.size(96.dp, 64.dp) else Modifier.size(keySize)).focusRequester(keyFocus[index]).onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) false else {
                                        val target = when (event.key) {
                                            Key.DirectionLeft -> row * 3 + (column - 1).coerceAtLeast(0)
                                            Key.DirectionRight -> row * 3 + (column + 1).coerceAtMost(2)
                                            Key.DirectionUp -> (row - 1).coerceAtLeast(0) * 3 + column
                                            Key.DirectionDown -> if (row == 3) -1 else index + 3
                                            else -> null
                                        }
                                        if (target == null) false else { if (target == -1) cancelFocus.requestFocus() else keyFocus[target].requestFocus(); true }
                                    }
                                },
                                enabled = !busy, round = !rectangularKeys, radius = 16, fillAlpha = if (rectangularKeys && key in setOf("clear", "delete")) .06f else .14f, deleteIcon = key == "delete", label = when (key) { "clear" -> "Clear PIN"; "delete" -> "Delete last digit"; else -> key },
                                fontSize = if (rectangularKeys) { if (key == "clear") 16 else 26 } else if (key == "clear") { if (short) 13 else 17 } else if (short) 22 else 30,
                                fontWeight = if (key == "clear" || key == "delete") FontWeight.Medium else FontWeight.Normal) {
                                when (key) { "clear" -> digits = ""; "delete" -> digits = digits.dropLast(1); else -> digit(key) }
                            }
                        }
                    }
                }
                SessionButton("Cancel", Modifier.fillMaxWidth().padding(top = if (short) 4.dp else if (compact) 8.dp else 16.dp).height(48.dp).focusRequester(cancelFocus).onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) { keyFocus[10].requestFocus(); true } else false
                }, enabled = !busy, transparent = true, fontSize = 16, fontWeight = FontWeight.Medium, onClick = onCancel)
                if (onForgot != null) SessionButton("Forgot PIN?", Modifier.fillMaxWidth().padding(top = 4.dp).height(48.dp), enabled = !busy, transparent = true, fontSize = 14, fontWeight = FontWeight.Medium, onClick = onForgot)
            }
        }
    }
}

@Composable
fun SessionButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, round: Boolean = false,
    transparent: Boolean = false, label: String? = null, fontSize: Int = 20, deleteIcon: Boolean = false, alignStart: Boolean = false, trailingText: String? = null, fontWeight: FontWeight = FontWeight.Normal,
    fillAlpha: Float = .14f, radius: Int = 12, textColor: Color? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val motion = LocalHomeMotion.current
    val scale by animateFloatAsState(if (pressed && motion) .94f else 1f, if (motion) spring(stiffness = 800f) else snap(), label = "Session press")
    val shape = if (round) CircleShape else RoundedCornerShape(radius.dp)
    Box(modifier.defaultMinSize(minWidth = 48.dp, minHeight = if (transparent) 48.dp else 52.dp).graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else .5f }
        .onFocusChanged { focused = it.isFocused }.clip(shape)
        .background(if (pressed) Color.White.copy(alpha = .32f) else if (transparent) Color.Transparent else Color.White.copy(alpha = fillAlpha))
        .border(if (focused) 3.dp else 0.dp, if (focused) Color(0xFF9CCBFF) else Color.Transparent, shape)
        .clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick)
        .semantics { if (label != null) contentDescription = label }
        .padding(horizontal = if (round) 0.dp else 24.dp, vertical = if (round) 0.dp else 12.dp), contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.Center) {
        if (trailingText != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text, color = Color.White, style = SessionTextStyle, fontSize = fontSize.sp, lineHeight = (fontSize * 1.5f).sp, fontWeight = fontWeight)
            Text(trailingText, color = Color.White, style = SessionTextStyle, fontSize = fontSize.sp, lineHeight = (fontSize * 1.5f).sp, fontWeight = fontWeight)
        } else if (deleteIcon) Box(Modifier.size(24.dp).drawWithCache {
            val unit = size.width / 24f
            val path = Path().apply {
                moveTo(10 * unit, 5 * unit)
                lineTo(3 * unit, 12 * unit)
                lineTo(10 * unit, 19 * unit)
                lineTo(20 * unit, 19 * unit)
                cubicTo(21.105f * unit, 19 * unit, 22 * unit, 18.105f * unit, 22 * unit, 17 * unit)
                lineTo(22 * unit, 7 * unit)
                cubicTo(22 * unit, 5.895f * unit, 21.105f * unit, 5 * unit, 20 * unit, 5 * unit)
                close()
            }
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                drawPath(path, Color.White, style = stroke)
                drawLine(Color.White, Offset(size.width * .5f, size.height * (9f / 24)), Offset(size.width * .75f, size.height * (15f / 24)), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(size.width * .75f, size.height * (9f / 24)), Offset(size.width * .5f, size.height * (15f / 24)), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }) else Text(text, color = textColor ?: if (transparent) SessionSecondary else Color.White, style = SessionTextStyle, fontSize = fontSize.sp, lineHeight = (fontSize * 1.5f).sp, fontWeight = fontWeight,
            modifier = if (label != null) Modifier.clearAndSetSemantics {} else Modifier)
    }
}

@Composable
fun NativeKidPinEditor(remove: Boolean, remoteMode: Boolean = false, admin: Boolean = false,
    onSave: suspend (String?) -> Unit, onCancel: () -> Unit, rectangularKeys: Boolean = remoteMode, firstTitle: String? = null, confirmTitle: String? = null) {
    var firstPin by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun save(value: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try { onSave(value) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: AdminAuthRequired) { error = "Ask a parent to unlock Admin again." }
            catch (_: IllegalArgumentException) { error = if (admin) "Use a different PIN from the kid PIN." else "Use a different four-digit PIN from Admin."; firstPin = null }
            catch (_: AdminPinNotSaved) { error = "Could not save the PIN on this device. Try again." }
            catch (_: Exception) { error = "Could not save PIN. Try again." }
            finally { busy = false }
        }
    }
    if (remove) Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Remove kid PIN?", color = Color.White, fontSize = 24.sp)
        error?.let { Text(it, color = Color(0xFFFFC8C4), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
        SessionButton("Remove", enabled = !busy, onClick = { save(null) })
        SessionButton("Cancel", enabled = !busy, onClick = onCancel)
    } else key(firstPin == null) {
        NativePinScreen(title = if (firstPin == null) firstTitle ?: if (admin) "Set a 4-digit PIN" else "New kid PIN"
                else confirmTitle ?: if (admin) "Re-enter to confirm" else "Confirm kid PIN", remoteMode = remoteMode, rectangularKeys = rectangularKeys,
            busy = busy, error = error, onCancel = onCancel, onComplete = { value ->
                if (firstPin == null) { firstPin = value; error = null }
                else if (firstPin != value) { firstPin = null; error = "PINs do not match." }
                else { firstPin = null; save(value) }
            })
    }
}
