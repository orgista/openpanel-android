package com.orgista.openpanel

import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

data class NativeSettingsRoute(val open: Boolean = false, val section: String = "wifi", val admin: Boolean = false)

object NativeSettingsPolicy {
    val publicSections = setOf("wifi", "bluetooth", "appearance", "weather")
    private val adminSections = setOf("admin", "tablet", "apps", "content", "time", "general", "health", "diagnostics", "network")
    fun preferenceAllowed(field: String, value: Any?, admin: Boolean): Boolean =
        field in setOf("wallpaperId", "clockStyle", "lockBackground", "lockScreenEnabled", "weatherEnabled", "weatherPlace", "weatherUnit") &&
            (field != "lockScreenEnabled" || value == true || admin)
    fun enabled(flags: Set<String>) = "settings" in flags || "admin" in flags || "home" in flags
    fun owns(flags: Set<String>, section: String) =
        ("settings" in flags || "home" in flags) && section in publicSections || ("admin" in flags || "home" in flags) && section in adminSections
}

class NativeSettingsSlot(activity: MainActivity) {
    var host: NativeSettingsHost? = null
        private set
    init {
        activity.lifecycleScope.launch {
            PanelRuntime.get(activity).store.state.first { it.loaded && NativeSettingsPolicy.enabled(it.nativeUi) }
            host = try { NativeSettingsHost(activity) }
            catch (error: Exception) { Log.e("OpenPanel", "Native settings unavailable", error); null }
        }
    }
    fun userActivity() { host?.userActivity() }
}

@Composable
fun NativeSettingsContent(owned: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    if (!owned) return
    BackHandler(onBack = onBack)
    content()
}

/** Native routes own settings navigation, device actions and Admin grants. */
class NativeSettingsHost(private val activity: MainActivity) {
    private val runtime = PanelRuntime.get(activity)
    private val connectivity by lazy { NativeConnectivityRepository(activity) }
    private val admin by lazy { NativeAdminRepository(runtime.store, runtime.pin, activity) }
    private var state by mutableStateOf(PanelState())
    private var owned by mutableStateOf(false)
    private var section by mutableStateOf("wifi")
    private var authenticated by mutableStateOf(false)
    private var localSection: String? by mutableStateOf(null)
    private var previousRoute = NativeSettingsRoute()
    private var failed = false
    private var wasAdmin = false
    private var adminRequest: String? = null
    private val writes = runtime.store.adminSettingsMutex
    private var recomposer: Recomposer? = null
    private val handler = CoroutineExceptionHandler { _, error -> fallback(error) }
    private val cover = object : FrameLayout(activity) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            try { super.onMeasure(widthMeasureSpec, heightMeasureSpec) }
            catch (error: Exception) { fallback(error); setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec)) }
        }
        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            try { super.dispatchDraw(canvas) } catch (error: Exception) { fallback(error) }
        }
    }

    init {
        cover.visibility = View.GONE
        cover.contentDescription = "Native settings"
        cover.isClickable = true
        activity.findViewById<FrameLayout>(android.R.id.content).addView(cover, ViewGroup.LayoutParams(-1, -1))
        compose()
        activity.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                adminRequest?.let(runtime::cancelPinRequest)
                if (adminRequest != null || wasAdmin) runtime.pin.clearAdminSession()
                adminRequest = null
                recomposer?.cancel()
            }
        })
        activity.lifecycleScope.launch {
            runtime.nativeActions.collect { result ->
                if (result.requestId != null && result.requestId == adminRequest) {
                    adminRequest = null
                    if (result.action == "authenticated" && runtime.settingsRoute.value.open && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        localSection = null
                        runtime.settingsRoute.value = NativeSettingsRoute(true, "admin", true)
                    } else runtime.pin.clearAdminSession()
                }
            }
        }
        activity.lifecycleScope.launch(handler) {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val ticks = runtime.settingsRoute.flatMapLatest { route ->
                    if (route.open) flow { while (true) { emit(Unit); delay(500) } } else flowOf(Unit)
                }
                combine(runtime.store.state, runtime.settingsRoute, runtime.pinRequest, ticks) { saved, route, request, _ -> Triple(saved, route, request) }
                    .collect { (saved, route, request) ->
                        try {
                            if (route != runtime.settingsRoute.value) return@collect
                            if (route != previousRoute) {
                                if (!route.open) {
                                    if (wasAdmin) runtime.pin.clearAdminSession()
                                    wasAdmin = false
                                }
                                localSection = null
                                if (failed) { failed = false; compose() }
                                previousRoute = route
                            }
                            state = saved.copy(revision = saved.revision + runtime.managedConfigRevision.value)
                            section = localSection ?: route.section
                            authenticated = runtime.pin.adminSessionActive()
                            if (wasAdmin && !authenticated) { wasAdmin = false; close(); return@collect }
                            if (authenticated && route.admin && section !in NativeSettingsPolicy.publicSections && !wasAdmin) { wasAdmin = true; runtime.pin.allowRenewal() }
                            val nextOwned = (section in NativeSettingsPolicy.publicSections || authenticated && route.admin) && !("onboarding" in saved.nativeUi && NativeOnboardingPolicy.required(saved, runtime.readNative().managementMode)) && saved.imported && route.open && !failed && request == null && NativeSettingsPolicy.owns(saved.nativeUi, section)
                            show(nextOwned)
                        } catch (error: CancellationException) { throw error }
                        catch (error: Exception) { fallback(error) }
                    }
            }
        }
    }

    private fun compose() {
        recomposer?.cancel()
        (cover.getChildAt(0) as? ComposeView)?.let {
            try { it.disposeComposition() } catch (error: Exception) { Log.w("OpenPanel", "Could not dispose settings", error) }
        }
        cover.removeAllViews()
        val next = Recomposer(AndroidUiDispatcher.CurrentThread + SupervisorJob() + handler)
        recomposer = next
        val view = ComposeView(activity)
        cover.addView(view, ViewGroup.LayoutParams(-1, -1))
        view.setParentCompositionContext(next)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        activity.lifecycleScope.launch(AndroidUiDispatcher.CurrentThread + handler) { next.runRecomposeAndApplyChanges() }
        view.setContent {
            // Read before the TV canvas scales the density, or a TV window measures as a tablet.
            val television = nativeHomeTelevisionLayout()
            MaterialTheme {
                NativeHomeCanvas {
                NativeSettingsContent(owned, ::close) {
                    if (section in NativeSettingsPolicy.publicSections) {
                        NativeSettingsScreen(state, connectivity, ::preference, ::close, initialTab = section, onAdmin = { navigate("admin") }, television = television, adminSession = authenticated)
                    } else {
                        NativeAdminScreen(state, admin, ::close, initialSection = adminSection(section), onSettings = ::navigate, onExitAdmin = ::exitAdmin)
                    }
                }
                }
            }
        }
    }

    private fun adminSection(value: String): String = when (value) {
        "time" -> "Time Limits"
        "tablet" -> "This Tablet"
        "network" -> "Network privacy"
        "admin" -> "Apps"
        else -> value.replaceFirstChar { it.uppercase() }
    }

    private fun navigate(next: String) {
        if (next == "admin" && "home" in state.nativeUi) {
            if (runtime.pin.adminSessionActive()) {
                localSection = null
                runtime.settingsRoute.value = NativeSettingsRoute(true, "admin", true)
            } else if (adminRequest == null) {
                runtime.homeParentBackdrop = NativeHomeBackdrop.capture(cover)
                adminRequest = "home-settings:${java.util.UUID.randomUUID()}"
                runtime.requestPin("admin", requireNotNull(adminRequest))
            }
            return
        }
        if (!NativeSettingsPolicy.owns(state.nativeUi, next) || next == "admin" && (!runtime.pin.adminSessionActive() || !runtime.settingsRoute.value.admin)) {
            localSection = next; section = next; show(false)
        } else { localSection = next; section = next }
    }

    private fun preference(field: String, value: Any?) = action { withContext(Dispatchers.IO) {
        // Public appearance/weather updates may not alter Admin's other fields.
        requireAdmin(NativeSettingsPolicy.preferenceAllowed(field, value, runtime.pin.adminSessionActive()))
        if (NativeManagedPreferences.tablet(ManagedSettingsFile.acceptedSettings()).has(field)) return@withContext
        writes.withLock {
            val current = runtime.store.snapshot()
            val preferences = JSONObject(current.values["openpanel.adminSettings.v1"] ?: "{}")
            requireAdmin(NativeSettingsPolicy.preferenceAllowed(field, value, runtime.pin.adminSessionActive()))
            preferences.put(field, value ?: JSONObject.NULL)
            runtime.store.updateState(mapOf("openpanel.adminSettings.v1" to preferences.toString())) { }
        }
    } }

    private fun exitAdmin() {
        runtime.pin.clearAdminSession(); wasAdmin = false; authenticated = false
        if ("home" in state.nativeUi) {
            localSection = null
            runtime.settingsRoute.value = NativeSettingsRoute(true, "wifi")
        } else navigate("wifi")
    }

    private fun close() {
        show(false)
        adminRequest?.let(runtime::cancelPinRequest)
        adminRequest = null
        localSection = null
        wasAdmin = false
        previousRoute = NativeSettingsRoute()
        runtime.settingsRoute.value = NativeSettingsRoute()
        runtime.pin.clearAdminSession()
    }

    private fun show(visible: Boolean) {
        owned = visible
        cover.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) cover.bringToFront()
    }

    private fun action(block: suspend () -> Unit) {
        activity.lifecycleScope.launch(handler) {
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { runtime.store.reportSaveError(); Log.w("OpenPanel", "Native setting could not be saved", error) }
        }
    }

    private fun fallback(error: Throwable) {
        Log.e("OpenPanel", "Native settings failed", error)
        failed = true
        activity.runOnUiThread { show(false) }
    }

    private var lastActivity = 0L
    fun userActivity() {
        if (!owned) return
        if (authenticated) runtime.pin.touchAdminSession()
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastActivity < 1_000) return
        lastActivity = now
        runtime.userActivity()
    }
}
