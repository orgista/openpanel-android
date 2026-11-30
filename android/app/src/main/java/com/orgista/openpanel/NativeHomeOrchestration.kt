package com.orgista.openpanel

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val StartupEaseOut = CubicBezierEasing(.22f, 1f, .36f, 1f)

class NativeHomeOrchestration(private val activity: MainActivity) {
    private val runtime = PanelRuntime.get(activity)
    private val cover = ComposeView(activity)
    private var startup by mutableStateOf(activity.takeNativeStartupAnimation())
    private var saveError by mutableStateOf(false)
    private var enabled by mutableStateOf(true)
    private var awaitingReady = false
    private val managedSources = NativeManagedConfigRepository(activity.applicationContext)
    private var applied: Pair<String?, Boolean>? = null
    private var actionError by mutableStateOf<String?>(null)

    init {
        cover.elevation = 1f
        cover.setOnKeyListener { _, key, _ -> startup && key !in setOf(android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_MUTE) }
        cover.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        activity.findViewById<FrameLayout>(android.R.id.content).addView(cover, ViewGroup.LayoutParams(-1, -1))
        cover.setContent {
            NativeHomeCanvas {
            if (enabled) Box(Modifier.fillMaxSize()) {
                if (startup) NativeStartupAnimation {
                    startup = false
                    updateVisibility()
                    if (awaitingReady) HomeReadyReporter.reportNative(activity)
                }
                val message = if (saveError) "Could not save. Please try again." else actionError
                if (message != null) Text(message, color = Color(0xFFA4A4A8), fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive })
            }
            }
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    var resumed = true
                    // An MDM push (application restrictions changed) is read at once, not on the next minute tick.
                    val restrictions = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
                    val receiver = object : android.content.BroadcastReceiver() {
                        override fun onReceive(context: android.content.Context, intent: android.content.Intent) { restrictions.trySend(Unit) }
                    }
                    androidx.core.content.ContextCompat.registerReceiver(activity, receiver,
                        android.content.IntentFilter(android.content.Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED),
                        androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
                    try { while (true) {
                        if ("home" in runtime.store.state.value.nativeUi) {
                            try {
                                val before = ManagedSettingsFile.acceptedContents()
                                withContext(Dispatchers.IO) {
                                    managedSources.refresh(resumed)
                                    // The web UI used to hand the accepted volume cap to setVolumeLimit(managed).
                                    val cap = ManagedConfigPolicy.managedVolume(ManagedSettingsFile.acceptedSettings())
                                    KioskState.setManagedVolumeLimit(activity, if (cap < 0) null else cap > 0, if (cap > 0) cap else null)
                                    KioskVolumePolicy.enforceTarget(activity)
                                }
                                runtime.nativeManagedReady.value = true
                                if (before != ManagedSettingsFile.acceptedContents()) runtime.managedConfigRevision.value++
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (error: Exception) { reportError("Could not load settings. Please try again.") }
                        }
                        resumed = false
                        kotlinx.coroutines.withTimeoutOrNull(60_000) { restrictions.receive() }
                    } } finally { activity.unregisterReceiver(receiver) }
                }
                launch {
                    combine(runtime.store.state, runtime.store.saveError, runtime.store.loadError) { state, write, read -> Triple(state, write, read) }
                        .collect { (state, write, read) ->
                            enabled = "home" in state.nativeUi
                            saveError = write
                            if (read) actionError = "Could not load settings. Please try again."
                            updateVisibility()
                        }
                }
                launch {
                    runtime.store.state.collect { state ->
                        if (state.loaded && state.imported && "home" in state.nativeUi) {
                            val preferences = try { JSONObject(state.values["openpanel.adminSettings.v1"] ?: "{}") }
                                catch (_: org.json.JSONException) { reportError("Could not load settings. Please try again."); JSONObject() }
                            val next = state.values["openpanel.appMode.v1"] to preferences.optBoolean("manageNotifications", true)
                            if (next != applied) {
                                try {
                                    KioskController.applyManagementMode(activity, next.first ?: KioskState.getMode(activity))
                                    withContext(Dispatchers.IO) { OptionalApps.applyNotificationPolicy(activity, next.second) }
                                    applied = next
                                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (error: Exception) { reportError("Could not apply settings. Please try again.") }
                            }
                        }
                    }
                }
            }
        }
    }

    fun homeReady() {
        awaitingReady = true
        if (!startup) HomeReadyReporter.reportNative(activity)
    }
    fun reportError(message: String = "Could not open. Please try again.") { actionError = message; updateVisibility() }
    fun clearActionError() { if (actionError != null) { actionError = null; updateVisibility() } }
    private fun updateVisibility() {
        cover.isClickable = enabled && startup
        cover.isFocusableInTouchMode = enabled && startup
        cover.visibility = if (enabled && (startup || saveError || actionError != null)) View.VISIBLE else View.GONE
        if (enabled && startup) cover.requestFocus()
        if (cover.visibility == View.VISIBLE) cover.bringToFront()
    }
}

@Composable
fun NativeStartupAnimation(onFinished: () -> Unit) {
    val motion = rememberHomeMotion()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(motion) {
        if (motion) progress.animateTo(1f, tween(3800, easing = LinearEasing))
        onFinished()
    }
    val elapsed = progress.value * 3800
    val alpha = ((3800 - elapsed) / 570).coerceIn(0f, 1f)
    Column(Modifier.fillMaxSize().semantics { contentDescription = "Starting OpenPanel" }.graphicsLayer { this.alpha = alpha }.background(Color(0xFF050607)),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(128.dp)) {
            scale(size.width / 36f, size.height / 36f, Offset.Zero) {
                listOf(Offset(1f, 1f), Offset(1f, 19f), Offset(19f, 19f)).forEachIndexed { index, origin ->
                    val amount = StartupEaseOut.transform(((elapsed - 250 - index * 200) / 550).coerceIn(0f, 1f))
                    scale(.6f + .4f * amount, .6f + .4f * amount, origin + Offset(8f, 8f)) {
                        drawRect(Color(0xFFE2E8F0), origin, Size(16f, 16f), alpha = amount)
                    }
                }
                val amount = StartupEaseOut.transform(((elapsed - 1000) / 700).coerceIn(0f, 1f))
                rotate(90 * (1 - amount), Offset(19f, 17f)) {
                    val quarter = Path().apply {
                        moveTo(19f, 17f); lineTo(19f, 1f)
                        cubicTo(27.84f, 1f, 35f, 8.16f, 35f, 17f); close()
                    }
                    drawPath(quarter, Brush.linearGradient(listOf(Color(0xFF7DD3FC), Color(0xFF3B82F6)), Offset(19f, 1f), Offset(35f, 17f)), alpha = amount)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        Row(Modifier.graphicsLayer { this.alpha = ((elapsed - 1700) / 600).coerceIn(0f, 1f) }, verticalAlignment = Alignment.Bottom) {
            Text("OpenPanel", color = Color(0xFFF5F5F5), fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.9).sp, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(8.dp))
            Text("BY ORGISTA™", color = Color(0xFF888888), fontSize = 9.6.sp, letterSpacing = .96.sp, modifier = Modifier.alignByBaseline())
        }
    }
}
