package com.orgista.openpanel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

private val SheetShadow = Shadow(Color.Black.copy(alpha = .25f), Offset(0f, 2f), 3f)
private val Secondary = Color.White.copy(alpha = .6f)
private val Hairline = Color.White.copy(alpha = .08f)
private val RainBlue = Color(0xFF64D2FF)

/** Forecast detail panel (WeatherSheet in Weather.tsx): sky header with summary, then one row per upcoming day. */
@Composable
fun WeatherSheet(detail: WeatherDetail, animate: Boolean, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        val close = remember { FocusRequester() }
        var focused by remember { mutableStateOf(false) }
        // The dialog window may not hold focus on the first frame, so ask again until the close button has it.
        LaunchedEffect(Unit) { repeat(20) { if (focused) return@LaunchedEffect; runCatching { close.requestFocus() }; delay(50) } }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose).padding(24.dp),
            contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("weather-sheet")
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .semantics { contentDescription = "Weather" },
                shape = RoundedCornerShape(28.dp), color = Color(0xFF1C1C1E), contentColor = Color.White, border = BorderStroke(1.dp, Hairline)) {
                Column {
                    Box(Modifier.fillMaxWidth().heightIn(min = 200.dp)) {
                        WeatherSkyCanvas(detail.condition, detail.phase, open = false, animate = animate, Modifier.matchParentSize())
                        Column(Modifier.padding(horizontal = 28.dp, vertical = 22.dp)) {
                            val shadow = TextStyle(color = Color.White, shadow = SheetShadow)
                            Text(detail.place, style = shadow, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 56.dp))
                            Text(detail.temp, style = shadow, fontSize = 72.sp, lineHeight = 80.sp, fontWeight = FontWeight.Light, letterSpacing = (-1.44).sp)
                            Text(detail.condition.label, style = shadow, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                            if (detail.range.isNotEmpty()) Text(detail.range, style = shadow, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        }
                        Box(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp).size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = .25f))
                            .onFocusChanged { focused = it.isFocused }.focusRequester(close).testTag("weather-close")
                            .semantics { contentDescription = "Close weather"; role = Role.Button }
                            .clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.size(22.dp)) {
                                val u = size.width / 24f
                                drawLine(Color.White, Offset(18 * u, 6 * u), Offset(6 * u, 18 * u), 2 * u, StrokeCap.Round)
                                drawLine(Color.White, Offset(6 * u, 6 * u), Offset(18 * u, 18 * u), 2 * u, StrokeCap.Round)
                            }
                        }
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp).testTag("weather-days")) {
                        detail.days.forEachIndexed { index, day ->
                            if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                            DayRow(day, detail.spanLow, detail.spanHigh, index)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayRow(day: WeatherDayRow, low: Double, high: Double, index: Int) {
    val span = maxOf(1.0, high - low)
    val numbers = TextStyle(fontSize = 17.sp, color = Color.White, fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("weather-day-$index").semantics(mergeDescendants = true) {
        contentDescription = "${day.name}, ${day.condition.label}${day.precip?.let { ", $it% chance of precipitation" } ?: ""}, low ${day.low}, high ${day.high}"
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(day.name, style = numbers, modifier = Modifier.width(72.dp), maxLines = 1)
        Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            WeatherGlyph(day.condition, false, 28.dp)
            day.precip?.let { Text("$it%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = RainBlue) }
        }
        Text(day.low, style = numbers.copy(color = Secondary), textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
        Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = .12f))) {
            val start = ((day.min - low) / span).toFloat().coerceIn(0f, 1f)
            val width = ((day.max - day.min) / span).toFloat().coerceIn(0f, 1f)
            Box(Modifier.fillMaxHeight().fillFraction(start, width).clip(RoundedCornerShape(3.dp))
                .background(Brush.horizontalGradient(listOf(RainBlue, Color(0xFFFFD60A)))))
        }
        Text(day.high, style = numbers, modifier = Modifier.width(44.dp))
    }
}

/** Places a child at [start] of its parent's width with [width] of it (at least 5 dp), like `left: x%; width: y%`. */
private fun Modifier.fillFraction(start: Float, width: Float): Modifier = this.then(Modifier.layout { measurable, constraints ->
    val minWidth = 5.dp.roundToPx()
    val w = maxOf((constraints.maxWidth * width).toInt(), minWidth)
    val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, constraints.maxHeight))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place((constraints.maxWidth * start).toInt(), 0) }
})
