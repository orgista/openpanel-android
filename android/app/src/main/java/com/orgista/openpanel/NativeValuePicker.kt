package com.orgista.openpanel

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

data class NativePickerOption(val value: String, val label: String)

/** The menu belongs to its trigger, so window changes keep it anchored and Back dismisses only the list. */
@Composable
fun NativeValuePicker(label: String, value: String, options: List<NativePickerOption>, enabled: Boolean = true,
                      onChange: (String) -> Unit) {
    val television = LocalTvCanvasApplied.current
    val canvasDensity = LocalDensity.current
    val trigger = remember { FocusRequester() }
    var restoreFocus by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    val rowHeight = with(LocalDensity.current) { (if (television) 80.dp else 48.dp).roundToPx() }
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val below = anchorBounds.bottom + gap
                val y = if (below + popupContentSize.height <= windowSize.height) below else anchorBounds.top - gap - popupContentSize.height
                val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
                return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                    y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
            }
        }
    }
    fun dismiss() { expanded = false; restoreFocus = true }
    LaunchedEffect(expanded, restoreFocus) {
        if (!expanded && restoreFocus) { trigger.requestFocus(); restoreFocus = false }
    }
    LaunchedEffect(expanded) {
        if (expanded) {
            withFrameNanos { }
            scroll.scrollTo((options.indexOfFirst { it.value == value }.coerceAtLeast(0) * rowHeight - rowHeight * 2).coerceAtLeast(0))
            if (!television && options.any { it.value == value }) focus.requestFocus()
        }
    }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled,
            modifier = Modifier.focusRequester(trigger).then(if (television) Modifier.tvFocusRing(RoundedCornerShape(12.dp)) else Modifier).heightIn(min = 48.dp).semantics { contentDescription = label }) {
            Text(options.firstOrNull { it.value == value }?.label ?: value, fontSize = 17.sp, color = if (enabled) Color(0xFFB6BAC2) else Color(0xFF777B83))
            Spacer(Modifier.width(8.dp))
            Canvas(Modifier.size(16.dp)) {
                val tint = Color(0xFFB6BAC2)
                drawLine(tint, Offset(4.dp.toPx(), 6.dp.toPx()), Offset(8.dp.toPx(), 2.dp.toPx()), 1.5.dp.toPx())
                drawLine(tint, Offset(8.dp.toPx(), 2.dp.toPx()), Offset(12.dp.toPx(), 6.dp.toPx()), 1.5.dp.toPx())
                drawLine(tint, Offset(4.dp.toPx(), 10.dp.toPx()), Offset(8.dp.toPx(), 14.dp.toPx()), 1.5.dp.toPx())
                drawLine(tint, Offset(8.dp.toPx(), 14.dp.toPx()), Offset(12.dp.toPx(), 10.dp.toPx()), 1.5.dp.toPx())
            }
        }
        if (television && expanded) {
            Popup(popupPositionProvider = position,
                onDismissRequest = { dismiss() }, properties = PopupProperties(focusable = true)) {
                NativeWindowBars()
                CompositionLocalProvider(LocalDensity provides canvasDensity) {
                    val window = LocalWindowInfo.current
                    val inputMode = LocalInputModeManager.current
                    LaunchedEffect(window.isWindowFocused) {
                        if (window.isWindowFocused && options.isNotEmpty()) {
                            inputMode.requestInputMode(InputMode.Keyboard)
                            focus.requestFocus()
                        }
                    }
                    val shape = RoundedCornerShape(24.dp)
                    Column(Modifier.testTag("native-tv-picker-list").width(240.dp).heightIn(max = 640.dp).clip(shape)
                        .background(Color(0xFF27272A)).border(1.dp, Color(0xFF48484A), shape).verticalScroll(scroll)) {
                        options.forEachIndexed { index, option ->
                            val selected = option.value == value
                            Row(Modifier.fillMaxWidth().height(80.dp)
                                .then(if (selected || options.none { it.value == value } && index == 0) Modifier.focusRequester(focus) else Modifier)
                                .tvFocusRing(RoundedCornerShape(8.dp)).semantics { this.selected = selected }
                                .clickable { onChange(option.value); dismiss() }.padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(option.label, color = Color.White, fontSize = 20.sp, modifier = Modifier.weight(1f))
                                if (selected) Canvas(Modifier.size(24.dp)) {
                                    drawLine(Color(0xFF0088FF), Offset(3.dp.toPx(), 12.dp.toPx()), Offset(9.dp.toPx(), 18.dp.toPx()), 3.dp.toPx())
                                    drawLine(Color(0xFF0088FF), Offset(9.dp.toPx(), 18.dp.toPx()), Offset(22.dp.toPx(), 5.dp.toPx()), 3.dp.toPx())
                                }
                            }
                            if (index < options.lastIndex) HorizontalDivider(color = Color(0xFF48484A))
                        }
                    }
                }
            }
        }
        DropdownMenu(expanded = expanded && !television, onDismissRequest = { expanded = false }, offset = DpOffset(0.dp, 8.dp), scrollState = scroll,
            modifier = Modifier.heightIn(max = 320.dp).widthIn(min = 200.dp)) {
            NativeWindowBars()
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) },
                    trailingIcon = { if (option.value == value) Canvas(Modifier.size(20.dp)) {
                        drawLine(Color(0xFF3298FF), Offset(3.dp.toPx(), 10.dp.toPx()), Offset(8.dp.toPx(), 15.dp.toPx()), 2.dp.toPx())
                        drawLine(Color(0xFF3298FF), Offset(8.dp.toPx(), 15.dp.toPx()), Offset(17.dp.toPx(), 5.dp.toPx()), 2.dp.toPx())
                    } },
                    onClick = { onChange(option.value); expanded = false },
                    modifier = Modifier.height(48.dp).background(if (option.value == value) Color(0xFF3298FF).copy(alpha = .14f) else Color.Transparent).then(if (option.value == value) Modifier.focusRequester(focus) else Modifier).semantics { selected = option.value == value })
            }
        }
    }
}
