package com.orgista.openpanel

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The date, clock, tablet identity and greeting shared by the kid lock and the screensaver. */
@Composable
private fun LockFace(clock: String, identity: String, icon: String, avatarColor: Color, clockStyle: String, screensaver: Boolean = false) {
    val height = homeWindowSize().height
    val tvCanvas = LocalTvCanvasApplied.current
    // The old TV page kept the small clock; 10 percent of the 1600 dp canvas height would be 90 dp.
    // On the TV canvas the old screensaver drew its date, meridiem, avatar, name and greeting about 1.6 times larger than the tablet.
    val big = screensaver && tvCanvas
    val width = homeWindowSize().width
    val clockSize = if (screensaver) minOf(height * .22f, width * .27f) else if (tvCanvas) 56f else (height * .1f).coerceIn(56f, 100f)
    val now = remember(clock) { java.util.Calendar.getInstance() }
    val hour = now.get(java.util.Calendar.HOUR_OF_DAY)
    val greeting = when (hour) { in 5..11 -> "Good Morning"; in 12..16 -> "Good Afternoon"; in 17..20 -> "Good Evening"; else -> "Good Night" }
    if (clockStyle != "digital") Text(java.text.SimpleDateFormat("EEEE, MMMM d", LocalConfiguration.current.locales[0]).format(now.time), color = Color.White.copy(alpha = .92f), fontSize = if (big) 44.sp else 28.sp,
        fontWeight = if (screensaver) FontWeight.SemiBold else FontWeight.Normal, lineHeight = if (big) 54.sp else 35.sp)
    if (clockStyle == "analog") Canvas(Modifier.size(if (screensaver) minOf(height * .45f, width * .7f).dp else 120.dp).semantics { contentDescription = clock }) {
        val radius = size.minDimension / 2
        drawCircle(Color.White, radius * .94f, style = Stroke(radius * .012f))
        fun hand(degrees: Double, length: Float, width: Float) {
            val angle = Math.toRadians(degrees - 90)
            drawLine(Color.White, center, Offset(center.x + kotlin.math.cos(angle).toFloat() * radius * length,
                center.y + kotlin.math.sin(angle).toFloat() * radius * length), width, StrokeCap.Round)
        }
        repeat(12) {
            val angle = Math.toRadians(it * 30.0 - 90)
            fun point(distance: Float) = Offset(center.x + kotlin.math.cos(angle).toFloat() * radius * distance,
                center.y + kotlin.math.sin(angle).toFloat() * radius * distance)
            drawLine(Color.White, point(.78f), point(.86f), radius * .03f)
        }
        hand((hour % 12) * 30.0 + now.get(java.util.Calendar.MINUTE) / 2.0, .48f, radius * .06f)
        hand(now.get(java.util.Calendar.MINUTE) * 6.0, .7f, radius * .04f)
    } else {
        val period = java.text.DateFormatSymbols(LocalConfiguration.current.locales[0]).amPmStrings.firstOrNull { it.isNotEmpty() && clock.endsWith(it) }
        Layout(content = {
            Text(if (period == null) clock else clock.removeSuffix(period).trim(), style = SessionTextStyle,
                fontSize = clockSize.sp, lineHeight = clockSize.sp,
                letterSpacing = (-clockSize * .055f).sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = .92f))
            if (period != null) Text(period, style = SessionTextStyle, fontSize = if (big) 40.sp else 28.sp, lineHeight = if (big) 40.sp else 28.sp,
                fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = .78f))
        }) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val time = measurables[0].measure(loose)
            val meridiem = measurables.getOrNull(1)?.measure(loose)
            val timeWidth = (time.width - (clockSize * .055f).sp.roundToPx()).coerceAtLeast(0)
            val lineHeight = clockSize.sp.roundToPx()
            layout(timeWidth, lineHeight) {
                // CSS allows a line box shorter than the font's ascent and descent.
                time.placeRelative(0, (lineHeight - time.height) / 2)
                meridiem?.let {
                    val periodLineHeight = (if (big) 40.sp else 28.sp).roundToPx()
                    it.placeRelative(timeWidth + 14.dp.roundToPx(), lineHeight - (height * .032f).dp.roundToPx() - periodLineHeight + (periodLineHeight - it.height) / 2)
                }
            }
        }
    }

    if (identity.isNotEmpty()) Column(Modifier.padding(top = if (screensaver) 16.dp else 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(if (big) 107.dp else 64.dp).background(avatarColor, CircleShape), contentAlignment = Alignment.Center) { HomeSymbol(icon, Modifier.size(if (big) 62.dp else 37.dp)) }
        Text(identity, style = SessionTextStyle, lineHeight = if (big) 54.sp else 33.sp, color = Color.White, fontSize = if (big) 36.sp else 22.sp, fontWeight = FontWeight.SemiBold)
    }
    if (!screensaver && clockStyle != "analog") Text(greeting, style = SessionTextStyle, lineHeight = 41.4.sp, color = Color.White.copy(alpha = .92f), fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun NativeKidLockScreen(
    clock: String, identity: String = "", icon: String = "rocket", avatarColor: Color = Color(0xFF597A96),
    admin: Boolean = false, clockStyle: String = "digital", wallpaperId: String? = "mist", error: String? = null, busy: Boolean = false, remoteMode: Boolean = false,
    onComplete: (String) -> Unit, onAdmin: () -> Unit, onCancel: () -> Unit,
) {
    var showPin by remember { mutableStateOf(true) }
    BackHandler { if (admin) onCancel() else showPin = false }
    val scroll = key(admin) { rememberScrollState() }
    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        SessionWallpaper(wallpaperId, Modifier.offset { IntOffset(0, -scroll.value) })
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 24.dp)
            .semantics { paneTitle = "Kid lock" }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            LockFace(clock, identity, icon, avatarColor, clockStyle)
            if (showPin || admin) key(admin) {
                NativePinScreen(title = "Enter PIN", error = error, busy = busy, remoteMode = remoteMode, scrollContainer = false,
                    onComplete = onComplete, backdrop = { PinWallpaperBackdrop(wallpaperId, scroll) },
                    onCancel = { if (admin) onCancel() else showPin = false })
            } else SessionButton("Unlock", onClick = { showPin = true })
            if (!admin) SessionButton("Admin", Modifier.height(48.dp), transparent = true, fontSize = 16, fontWeight = FontWeight.Medium, onClick = onAdmin)
        }
    }
}

/** The sleep screen of a tablet without a kid PIN: it shows no PIN controls and any touch, swipe or Back wakes it. */
@Composable
fun NativeScreensaverScreen(
    clock: String, identity: String = "", icon: String = "rocket", avatarColor: Color = Color(0xFF597A96),
    clockStyle: String = "digital", wallpaperId: String? = "mist", tabletMode: Boolean = true, remoteMode: Boolean = false, onWake: () -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    val wake by rememberUpdatedState(onWake)
    BackHandler { wake() }
    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds()
        .semantics { contentDescription = "Wake tablet"; onClick(label = "Wake") { wake(); true } }
        .focusRequester(first).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyUp && (!tabletMode || it.key in setOf(Key.Enter, Key.DirectionCenter, Key.Spacebar))) {
                wake(); true
            } else false
        }.focusable()
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                // A tap and a swipe both end with every finger lifted, so each wakes exactly once.
                do { val event = awaitPointerEvent() } while (event.changes.any { it.pressed })
                wake()
            }
        }) {
        if (!tabletMode) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(clock, style = SessionTextStyle, fontSize = 48.sp, lineHeight = 48.sp, fontWeight = FontWeight.Light, color = Color(0xFF9E9E9E))
                Text(if (remoteMode) "PRESS ANY BUTTON TO WAKE" else "TAP ANYWHERE TO WAKE", style = SessionTextStyle,
                    fontSize = 14.sp, letterSpacing = 1.4.sp, color = Color(0xFF424242), modifier = Modifier.padding(top = 12.dp))
            }
            return@Box
        }
        SessionWallpaper(wallpaperId)
        val height = homeWindowSize().height
        Column(Modifier.fillMaxWidth().padding(top = (height * .14f).dp).semantics { paneTitle = "Screensaver" },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LockFace(clock, identity, icon, avatarColor, clockStyle, screensaver = true)
        }
        if (clockStyle != "analog") {
            val hour = remember(clock) { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
            val greeting = when (hour) { in 5..11 -> "Good Morning"; in 12..16 -> "Good Afternoon"; in 17..20 -> "Good Evening"; else -> "Good Night" }
            val tvSaver = LocalTvCanvasApplied.current
            Text(greeting, style = SessionTextStyle, lineHeight = if (tvSaver) 66.sp else 41.4.sp, color = Color.White.copy(alpha = .92f),
                fontSize = if (tvSaver) 56.sp else 36.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = (height * .1f).dp))
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).size(120.dp, 5.dp)
            .background(Color.White.copy(alpha = .6f), RoundedCornerShape(3.dp)))
    }
}

/** The web's .time-warning banner: a status line that takes no touches and no focus. */
@Composable
fun NativeTimeWarning() {
    Text("5 minutes left", style = SessionTextStyle, color = Color.White, fontSize = 16.sp, lineHeight = 24.sp,
        modifier = Modifier.background(Color(0xFF1C1C1E).copy(alpha = .72f), RoundedCornerShape(14.dp))
            .padding(horizontal = 24.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
fun NativeTimeLockScreen(
    downtime: Boolean, available: String, earnedMinutes: Int, canQuiz: Boolean, remoteMode: Boolean = false, wallpaperId: String = "mist",
    onQuiz: () -> Unit, onAdmin: () -> Unit,
    overrideOpen: Boolean = false, onAddTime: () -> Unit = {}, onEndToday: () -> Unit = {}, onCancelOverride: () -> Unit = {},
) {
    val first = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    // A lock cannot be dismissed with Back; Back only closes the parent's override choices.
    BackHandler { if (overrideOpen) onCancelOverride() }
    LaunchedEffect(remoteMode, overrideOpen) { if (remoteMode) { inputMode.requestInputMode(InputMode.Keyboard); withFrameNanos { }; first.requestFocus() } }
    val window = homeWindowSize()
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.matchParentSize()) {
            SessionWallpaper(wallpaperId, Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(y = (-64).dp)
                .requiredSize(window.width.dp, window.height.dp), locked = false)
        }
        Column(Modifier.fillMaxSize().background(Color(0xFF080A0E).copy(alpha = .72f)).verticalScroll(rememberScrollState())
            .semantics { paneTitle = "Time Limits" }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (overrideOpen) 12.dp else 16.dp, Alignment.CenterVertically)) {
            if (overrideOpen) {
                Text("Time Limits", style = SessionTextStyle, lineHeight = 42.sp, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                SessionButton("Add 15 minutes", Modifier.widthIn(min = 220.dp).focusRequester(first), fontSize = 18, fontWeight = FontWeight.SemiBold, radius = 26, onClick = onAddTime)
                SessionButton("End lock for today", Modifier.widthIn(min = 220.dp), fontSize = 18, fontWeight = FontWeight.SemiBold, radius = 26, onClick = onEndToday)
                SessionButton("Cancel", Modifier.widthIn(min = 220.dp), fontSize = 18, fontWeight = FontWeight.SemiBold, radius = 26, onClick = onCancelOverride)
            } else {
                Text(if (downtime) "Bedtime" else "Time’s up", style = SessionTextStyle, lineHeight = 84.sp, color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(available, style = SessionTextStyle, lineHeight = 36.sp, color = Color.White.copy(alpha = .72f), fontSize = 24.sp, modifier = Modifier.padding(bottom = 16.dp))
                Text("Earned today $earnedMinutes min", style = SessionTextStyle, lineHeight = 36.sp, color = Color.White.copy(alpha = .72f), fontSize = 24.sp, modifier = Modifier.padding(bottom = 16.dp))
                if (!downtime && canQuiz) SessionButton("Quiz", Modifier.widthIn(min = 220.dp).focusRequester(first), fontSize = 18, fontWeight = FontWeight.SemiBold, radius = 26, onClick = onQuiz)
                SessionButton("Admin", Modifier.widthIn(min = 220.dp).then(if (downtime || !canQuiz) Modifier.focusRequester(first) else Modifier), fontSize = 18, fontWeight = FontWeight.SemiBold, radius = 26, onClick = onAdmin)
            }
        }
    }
}
