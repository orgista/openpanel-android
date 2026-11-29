package com.orgista.openpanel

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONObject

val OnboardingBg = Color(0xFF040404)
val OnboardingCardBg = Color(0xFF171717)
val OnboardingCardBorder = Color(0xFF262626)
val OnboardingRowBg = Color(0xFF1F1F1F)
val OnboardingPrimary = Color(0xFF1447E6)
val OnboardingTextPrimary = Color(0xFFFAFAFA)
val OnboardingTextSecondary = Color(0xFFA1A1A1)
val OnboardingError = Color(0xFFFFA59C)

@Composable
fun NativeOnboardingScreen(viewModel: NativeOnboardingViewModel, modifier: Modifier = Modifier) {
    MaterialTheme(colorScheme = darkColorScheme(primary = OnboardingPrimary, background = OnboardingBg,
        surface = OnboardingCardBg, onSurface = OnboardingTextPrimary),
        typography = MaterialTheme.typography.copy(bodyLarge = MaterialTheme.typography.bodyLarge.copy(letterSpacing = 0.sp))) {
        NativeOnboardingBody(viewModel, modifier)
    }
}

@Composable
private fun NativeOnboardingBody(viewModel: NativeOnboardingViewModel, modifier: Modifier) {
    LaunchedEffect(viewModel) { viewModel.reload() }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val saved by viewModel.panelState.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    LaunchedEffect(state.step) { scroll.scrollTo(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var refresh by remember { mutableIntStateOf(0) }
    var device by remember { mutableStateOf<NativeAdminDevice?>(null) }
    var apps by remember { mutableStateOf<List<NativeAdminApp>?>(null) }
    var wifiSsid by remember { mutableStateOf<String?>(null) }
    var readError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var optimized by remember { mutableStateOf(false) }
    var keyguardDisabled by remember { mutableStateOf(KioskState.isKeyguardDisabled(context)) }
    val preferences = remember(saved.values["openpanel.adminSettings.v1"]) {
        try { JSONObject(saved.values["openpanel.adminSettings.v1"] ?: "{}") }
        catch (_: org.json.JSONException) { JSONObject() }
    }
    val notifications = preferences.optBoolean("manageNotifications", true)
    val managedNotifications = viewModel.managedNotifications
    fun run(action: suspend () -> Unit) {
        if (working || state.busy) return
        working = true
        actionError = null
        viewModel.clearError()
        scope.launch {
            try { action(); refresh++ }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { actionError = "Could not complete this action. Try again."; viewModel.refreshSession() }
            finally { working = false }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run { viewModel.importPublication(uri) }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) { viewModel.refreshSession(); refresh++ }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.step, refresh, state.authenticationRequired, state.loading) {
        if (state.loading || state.storageError || state.authenticationRequired) return@LaunchedEffect
        readError = null
        try {
            when (state.step) {
                NativeOnboardingStep.Permissions, NativeOnboardingStep.Health -> device = viewModel.readDevice()
                NativeOnboardingStep.Apps -> { apps = null; apps = viewModel.readApps() }
                NativeOnboardingStep.Optional -> wifiSsid = viewModel.readWifiSsid()
                else -> Unit
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { readError = "Could not load this device. Try again." }
    }
    LaunchedEffect(state.step, device?.owner, state.authenticationRequired) {
        if (state.step == NativeOnboardingStep.Health && device?.owner == true && !optimized && !state.authenticationRequired) {
            optimized = true
            run { viewModel.optimizeDevice(notifications) }
        }
    }
    LaunchedEffect(state.storageError) {
        if (state.storageError) while (true) { delay(10_000); viewModel.retrySettings() }
    }
    BackHandler(enabled = !state.isFinished) { if (!working && !state.busy) viewModel.goBack() }
    BoxWithConstraints(modifier.fillMaxSize().background(OnboardingBg).safeDrawingPadding().imePadding().testTag("native-onboarding-screen").semantics { contentDescription = "OpenPanel setup" }) {
        val phone = maxWidth < 600.dp
        val busy = state.busy || working
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(if (state.step == NativeOnboardingStep.Mode) 32.dp else if (state.isTelevision) 20.dp else if (phone) 24.dp else 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (state.step == NativeOnboardingStep.Mode || state.storageError || state.loading) Arrangement.Center else Arrangement.Top) {
            NativeSetupBrand(iconSize = if (state.step == NativeOnboardingStep.Mode) 48.dp else if (state.isTelevision) 28.dp else 40.dp,
                textSize = if (state.step == NativeOnboardingStep.Mode) 36.sp else if (state.isTelevision) 24.sp else if (phone) 30.sp else 36.sp)
            Spacer(Modifier.height(if (state.isTelevision) 8.dp else 16.dp))
            when {
                state.loading -> Text("Checking device capabilities…", color = OnboardingTextSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                state.storageError -> NativeOnboardingRecoveryContent(busy, state.managerResetRequired, onRetry = { run { viewModel.retrySettings() } })
                state.authenticationRequired -> {
                    NativeOnboardingAuthenticationContent(state, viewModel::authenticateAdmin, viewModel::recoverAdmin)
                    SetupButton("Open Wi-Fi settings", primary = false, modifier = Modifier.padding(top = 16.dp), onClick = viewModel::openWifi)
                }
                else -> {
                    if (state.step != NativeOnboardingStep.Mode && state.step != NativeOnboardingStep.Finished) {
                        Text(if (state.mode == "companion") "Secure this device" else if (state.isTelevision) "Set up this TV" else "Set up standalone kiosk",
                            color = Color(0xFFCECECE), fontSize = if (state.isTelevision) 18.sp else 24.sp, lineHeight = if (state.isTelevision) 28.sp else 32.sp, fontWeight = FontWeight.Medium)
                        if (state.mode != "companion") {
                            val totalSteps = if (state.isTelevision) 4 else 6
                            val displayStep = (NativeOnboardingProgress.webStepIndex(state.step, state.isTelevision) + 1).coerceIn(1, totalSteps)
                            Text("Step $displayStep of $totalSteps · ${NativeOnboardingPolicy.stepTitle(state.step)}",
                                color = OnboardingTextSecondary, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
                            Row(Modifier.padding(top = 16.dp, bottom = if (state.isTelevision) 12.dp else 32.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                repeat(totalSteps) { index ->
                                    val current = displayStep - 1
                                    Box(Modifier.height(6.dp).width(if (index <= current) 32.dp else 16.dp)
                                        .background(if (index <= current) OnboardingPrimary.copy(alpha = if (index == current) 1f else .5f) else Color(0xFF3A3A3A), RoundedCornerShape(3.dp)))
                                }
                            }
                        }
                    }
                    (state.error ?: actionError)?.let { SetupMessage(it, error = true) }
                    state.message?.let { SetupMessage(it) }
                    Box(Modifier.widthIn(max = 768.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        key(state.step) {
                            when (state.step) {
                                NativeOnboardingStep.Mode -> NativeModeSetupContent(state.isTelevision, state.isFireOs, busy, viewModel::chooseMode)
                                NativeOnboardingStep.AdminPin -> NativeOnboardingAdminPinContent(state.remoteMode, busy, viewModel::submitAdminPin)
                                NativeOnboardingStep.KidPin -> NativeOnboardingKidPinContent(state.remoteMode, busy, state.kidPinConfigured,
                                    onSet = { value -> viewModel.submitKidPin(value, value) }, onSkip = { run { viewModel.skipKidPin() } })
                                NativeOnboardingStep.Permissions -> NativeOnboardingPermissionsContent(state.isTelevision, state.isFireOs, device,
                                    keyguardDisabled, busy, readError, onRetry = { refresh++ },
                                    onGrant = { viewModel.grantPermission(it); refresh++ }, onKeyguard = { run { viewModel.toggleHideLockScreen(it); keyguardDisabled = it } }, onNext = viewModel::nextStep)
                                NativeOnboardingStep.Health -> NativeOnboardingHealthContent(device, busy, notifications, managedNotifications, readError,
                                    onRefresh = { refresh++ }, onNotifications = { run { viewModel.setNotifications(it) } },
                                    onOptimize = { run { viewModel.optimizeDevice(notifications) } }, onRestore = { run { viewModel.restoreDevice() } },
                                    onOptional = { id, hidden -> run { viewModel.setOptionalApp(id, hidden) } },
                                    onUninstall = { id -> run { viewModel.uninstallOptionalApp(id) } }, onNext = viewModel::nextStep)
                                NativeOnboardingStep.Apps -> NativeOnboardingAppsContent(apps, state.hiddenPackages, busy, readError,
                                    onRetry = { refresh++ }, onNext = viewModel::saveApps)
                                NativeOnboardingStep.Library -> NativeOnboardingLibraryContent(busy,
                                    onImport = { importer.launch(arrayOf("application/epub+zip", "application/pdf", "audio/*", "application/audiobook+zip")) },
                                    onAddCatalog = viewModel::addCatalog, managed = viewModel.managedCatalogs, onNext = viewModel::nextStep)
                                NativeOnboardingStep.Optional -> NativeOnboardingOptionalContent(busy, onOpenWifi = viewModel::openWifi,
                                    onAddYouTube = viewModel::addYouTubeChannel, managed = viewModel.managedYouTube, onFinish = { run { viewModel.finish() } },
                                    wifiSsid = wifiSsid)
                                NativeOnboardingStep.Finished -> Text("Setup complete", color = OnboardingTextPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NativeModeSetupContent(isTelevision: Boolean, isFireOs: Boolean, busy: Boolean = false, onChoose: (String) -> Unit) {
    val first = remember { FocusRequester() }
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    LaunchedEffect(isTelevision) { if (isTelevision) { inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard); withFrameNanos { }; first.requestFocus() } }
    Column(Modifier.widthIn(max = 768.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (isFireOs) "Fire OS standalone kiosk" else "How is this device managed?", color = OnboardingTextSecondary, fontSize = 18.sp, lineHeight = 28.sp,
            modifier = Modifier.padding(bottom = 40.dp))
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if (!isFireOs) ModeCard("I use ArborXR", "ArborXR is the device owner and handles kiosk lockdown. OpenPanel is just the launcher.",
                "monitor", Modifier.weight(1f).focusRequester(first), busy) { onChoose("companion") }
            ModeCard(if (isFireOs) "Use Fire standalone" else if (isTelevision) "Standalone TV" else "Standalone",
                if (isFireOs) "OpenPanel uses the Fire Home redirect and approved kiosk access without managed-device enrollment."
                else if (isTelevision) "No ArborXR. OpenPanel becomes the TV home launcher; kiosk controls remain available in Admin."
                else "No ArborXR. OpenPanel becomes the home launcher and locks the device into kiosk mode itself.",
                if (isTelevision) "tv" else "phone", Modifier.weight(1f).then(if (isFireOs) Modifier.focusRequester(first) else Modifier), busy) { onChoose("standalone") }
        }
        Text(if (isFireOs) "This mode is selected automatically on Fire tablets." else "You can change this later in the Admin Panel.",
            color = Color(0xFF737373), fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 32.dp))
    }
}

@Composable
private fun ModeCard(title: String, detail: String, glyph: String, modifier: Modifier, busy: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxHeight().onFocusChanged { focused = it.isFocused }.border(if (focused) 3.dp else 1.dp,
        if (focused) Color.White else OnboardingCardBorder, RoundedCornerShape(16.dp))
        .background(OnboardingCardBg, RoundedCornerShape(16.dp)).clickable(enabled = !busy, role = Role.Button, onClick = onClick).semantics { contentDescription = title }.padding(28.dp)) {
        Icon(painterResource(when (glyph) { "monitor" -> R.drawable.onboarding_monitor; "tv" -> R.drawable.onboarding_tv; else -> R.drawable.onboarding_smartphone }),
            null, Modifier.size(36.dp), tint = OnboardingPrimary)
        Text(title, color = OnboardingTextPrimary, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
        Text(detail, color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable
fun NativeOnboardingAdminPinContent(remoteMode: Boolean, busy: Boolean, onSave: suspend (String, String, String, String) -> Boolean) {
    var phase by rememberSaveable { mutableIntStateOf(0) }
    var firstPin by rememberSaveable { mutableStateOf("") }
    var confirmation by rememberSaveable { mutableStateOf("") }
    var question by rememberSaveable { mutableIntStateOf(0) }
    var answer by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler { if (!busy) { error = null; if (phase == 2) phase = 1 else { phase = 0; firstPin = ""; confirmation = "" } } }
    if (phase < 2) key(phase) {
        NativePinScreen(title = if (phase == 0) "Set a 4-digit PIN" else "Re-enter to confirm", busy = busy, remoteMode = remoteMode, error = error,
            onComplete = { value ->
                if (phase == 0) { firstPin = value; phase = 1; error = null }
                else if (value == firstPin) { confirmation = value; phase = 2; error = null }
                else { firstPin = ""; confirmation = ""; phase = 0; error = "Those PINs didn't match. Start again." }
            }, onCancel = { firstPin = ""; confirmation = ""; phase = 0; error = null })
    } else SetupCard(512, padding = 28.dp) {
        SetupHeading("Recovery question")
        if (remoteMode) Text("Used to reset the PIN if it's forgotten.", color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        var expanded by remember { mutableStateOf(false) }
        Text("Question", color = OnboardingTextSecondary)
        Box {
            SetupButton(NativeOnboardingPolicy.SECURITY_QUESTIONS[question], !busy, primary = false, modifier = Modifier.fillMaxWidth()) { expanded = true }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                NativeOnboardingPolicy.SECURITY_QUESTIONS.forEachIndexed { index, value ->
                    DropdownMenuItem(text = { Text(value) }, onClick = { question = index; expanded = false })
                }
            }
        }
        SetupField(answer, { answer = it; error = null }, "Answer", busy, Modifier.testTag("onboarding-recovery-answer"))
        error?.let { SetupMessage(it, true) }
        SetupButton("Save PIN & continue", !busy, modifier = Modifier.fillMaxWidth()) {
            if (answer.trim().length < 2) error = "Enter a recovery answer you'll remember."
            else scope.launch { onSave(firstPin, confirmation, NativeOnboardingPolicy.SECURITY_QUESTIONS[question], answer.trim()) }
        }
    }
}

@Composable
fun NativeOnboardingKidPinContent(remoteMode: Boolean, busy: Boolean, configured: Boolean = false, onSet: suspend (String) -> Boolean, onSkip: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) NativeKidPinEditor(false, remoteMode, onSave = { pin -> if (onSet(requireNotNull(pin))) editing = false }, onCancel = { editing = false })
    else SetupCard(512) {
        SetupHeading("Kid PIN (optional)")
        Text("Use a different PIN from Admin to unlock this device.", color = OnboardingTextSecondary)
        SetupButton(if (configured) "Change kid PIN" else "Set kid PIN", !busy, modifier = Modifier.fillMaxWidth()) { editing = true }
        SetupButton(if (configured) "Continue" else "Skip for now", !busy, primary = false, modifier = Modifier.fillMaxWidth(), onClick = onSkip)
    }
}

@Composable
fun NativeOnboardingAuthenticationContent(state: NativeOnboardingUiState, onPin: suspend (String) -> Boolean, onAnswer: suspend (String) -> Boolean) {
    var recovery by rememberSaveable { mutableStateOf(false) }
    var answer by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    if (!recovery) NativePinScreen(title = "Enter Admin PIN", busy = state.busy, error = state.error, remoteMode = state.remoteMode,
        onComplete = { scope.launch { onPin(it) } }, onCancel = {}, onForgot = if (state.missingAdminRecord) null else { { recovery = true } })
    else SetupCard(512, padding = 28.dp) {
        SetupHeading("Recovery question")
        Text(state.recoveryQuestion.orEmpty(), color = OnboardingTextPrimary)
        SetupField(answer, { answer = it }, "Answer", state.busy)
        state.error?.let { SetupMessage(it, true) }
        SetupButton("Continue", !state.busy) { scope.launch { onAnswer(answer) } }
        SetupButton("Back", !state.busy, primary = false) { recovery = false; answer = "" }
    }
}

@Composable
fun NativeOnboardingPermissionsContent(isTelevision: Boolean, isFireOs: Boolean, device: NativeAdminDevice?, keyguardDisabled: Boolean,
    busy: Boolean, error: String?, onRetry: () -> Unit, onGrant: (String) -> Unit, onKeyguard: (Boolean) -> Unit, onNext: () -> Unit) {
    SetupCard(672) {
        Text(if (isTelevision) "Set OpenPanel as this TV's Home app. Optional kiosk and privacy controls stay available in Admin after setup."
            else if (isFireOs) "Grant the Fire Home redirect and kiosk access below. Skip any item now and grant it later from the Admin panel."
            else "Grant these so the kiosk works fully. Managed devices receive supported grants automatically; the rest open the matching Settings screen. Skip any and grant them later from the Admin panel.",
            color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        when {
            error != null -> { SetupMessage(error, true); SetupButton("Retry", !busy, primary = false, onClick = onRetry) }
            device == null -> Text("Checking permissions…", color = OnboardingTextSecondary)
            else -> {
                device.permissions.filter { it.key in NativeOnboardingPolicy.permissionKeysForDevice(isTelevision) }.forEach { row ->
                    SetupRow(verticalPadding = 12.dp) {
                        Icon(painterResource(permissionIcons.getValue(row.key)), null, Modifier.size(24.dp), tint = OnboardingTextSecondary)
                        Column(Modifier.weight(1f)) {
                            Text(if (row.key == "launcher") if (isFireOs) "Fire OS Home redirect" else "Set OpenPanel as Home" else row.title, color = OnboardingTextPrimary)
                            Text(permissionDetail(row.key, device.owner, isFireOs), color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                        if (row.granted) Text("✓ Done", color = Color(0xFF7AC99A), fontSize = 14.sp, lineHeight = 20.sp)
                        else SetupButton(if (device.managed) "Managed" else "Grant", !busy && !device.managed, primary = false,
                            modifier = Modifier.semantics { contentDescription = "Grant ${row.title}" }) { onGrant(row.key) }
                    }
                }
                if (device.owner && !isTelevision) SetupToggle("Hide lock screen", keyguardDisabled, !busy, onKeyguard,
                    "Wake straight into OpenPanel, skipping the swipe lock screen.")
                if (!device.owner && !device.managed && !isTelevision && !isFireOs) {
                    Text("Device Owner", color = OnboardingTextPrimary, fontWeight = FontWeight.Medium)
                    Text("For full managed-device control, provision OpenPanel as Device Owner before setup.", color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
        SetupButton("Continue", !busy, modifier = Modifier.fillMaxWidth(), trailingIcon = R.drawable.onboarding_arrow_right, onClick = onNext)
    }
}

private val permissionIcons = mapOf(
    "launcher" to R.drawable.onboarding_house, "admin" to R.drawable.onboarding_shield,
    "wifi" to R.drawable.onboarding_wifi, "bluetooth" to R.drawable.onboarding_bluetooth,
    "accessibility" to R.drawable.onboarding_accessibility, "notifications" to R.drawable.onboarding_bell_off,
    "overlay" to R.drawable.onboarding_layers, "usage" to R.drawable.onboarding_activity,
    "write" to R.drawable.onboarding_sliders_horizontal, "battery" to R.drawable.onboarding_battery_charging,
)

private fun permissionDetail(key: String, owner: Boolean, fire: Boolean): String = when (key) {
    "launcher" -> if (fire) "Fire OS reserves Home; accessibility returns it to OpenPanel." else "Return to the panel with the Home button."
    "admin" -> if (owner) "OpenPanel has full managed-device control." else "Lets OpenPanel lock the device into kiosk mode."
    "wifi" -> "Scan and join Wi-Fi networks."
    "bluetooth" -> "Pair keyboards, controllers, and audio."
    "accessibility" -> "Keeps the Home button in OpenPanel and blocks the notification shade."
    "notifications" -> "Silences nonessential app notifications."
    "overlay" -> "Lets OpenPanel draw over launched apps when needed."
    "usage" -> "Detects the foreground app so the kiosk can recover focus."
    "write" -> "Controls screen brightness and timeout."
    "battery" -> "Prevents Android from stopping OpenPanel in the background."
    else -> ""
}

@Composable
fun NativeOnboardingHealthContent(device: NativeAdminDevice?, busy: Boolean, notifications: Boolean, notificationsManaged: Boolean,
    error: String?, onRefresh: () -> Unit, onNotifications: (Boolean) -> Unit, onOptimize: () -> Unit, onRestore: () -> Unit,
    onOptional: (String, Boolean) -> Unit, onUninstall: (String) -> Unit, onNext: () -> Unit) {
    var confirm by remember { mutableStateOf<JSONObject?>(null) }
    SetupCard(768) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(R.drawable.onboarding_activity), null, Modifier.size(20.dp), tint = OnboardingPrimary)
                    SetupHeading("Device Health")
                }
                if (device != null) {
                    Text(device.description, color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            SetupButton("Refresh", !busy, primary = false, leadingIcon = R.drawable.onboarding_refresh_cw, onClick = onRefresh)
        }
        if (error != null) { SetupMessage(error, true); SetupButton("Retry", !busy, primary = false, onClick = onRefresh) }
        else if (device == null) Text("Checking device health…", color = OnboardingTextSecondary)
        else {
            Column(Modifier.fillMaxWidth().background(OnboardingRowBg, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SetupUsage("RAM in use", device.ramUsed, device.ramTotal, R.drawable.onboarding_memory_stick, Color(0xFF0077EC))
                HorizontalDivider(color = Color(0xFF2E2E2E), thickness = 1.dp)
                SetupUsage("Storage in use", device.storageUsed, device.storageTotal, R.drawable.onboarding_hard_drive, Color(0xFF008130))
            }
            SetupToggle("Block app notifications", notifications, !busy && !notificationsManaged, onNotifications)
            if (device.owner) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SetupButton("Optimize now", !busy, primary = false, onClick = onOptimize)
                SetupButton("Restore apps", !busy && device.optionalApps.any { it.optBoolean("hidden") }, primary = false, onClick = onRestore)
            } else Text(if (device.managed) "Managed by ArborXR" else "App management unavailable", color = OnboardingTextSecondary)
            SetupHeading("Detected optional apps")
            val optional = device.optionalApps.filter { !it.optBoolean("isSystem") || it.optBoolean("hidden") || it.optBoolean("canUninstall") || device.owner }
            if (optional.isEmpty()) Text("No optional apps", color = OnboardingTextSecondary)
            optional.forEach { app ->
                SetupRow {
                    Column(Modifier.weight(1f)) {
                        Text(app.optString("label"), color = OnboardingTextPrimary)
                        Text(when (app.optString("status")) { "hidden" -> "Hidden"; "disabled-externally" -> "Disabled outside OpenPanel"; else -> "Active" }, color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                    if (device.owner && app.optString("status") != "disabled-externally") SetupButton(if (app.optBoolean("hidden")) "Restore" else "Hide", !busy, primary = false) {
                        onOptional(app.getString("packageName"), !app.optBoolean("hidden"))
                    }
                    if (app.optBoolean("canUninstall") && !device.managed && app.optString("status") != "disabled-externally") SetupButton("Uninstall", !busy, primary = false) { confirm = app }
                }
            }
        }
        SetupButton("Continue", !busy, modifier = Modifier.fillMaxWidth(), trailingIcon = R.drawable.onboarding_arrow_right, onClick = onNext)
    }
    confirm?.let { app -> AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Uninstall ${app.optString("label")}?") },
        confirmButton = { TextButton(onClick = { onUninstall(app.getString("packageName")); confirm = null }) { Text("Uninstall") } },
        dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }) }
}

@Composable
fun NativeOnboardingAppsContent(apps: List<NativeAdminApp>?, hiddenPackages: Set<String>, busy: Boolean, error: String?, onRetry: () -> Unit, onNext: (Set<String>) -> Unit) {
    var selected by remember(apps) { mutableStateOf(apps.orEmpty().filter { it.allowed && it.id !in hiddenPackages }.map { it.id }.toSet()) }
    SetupCard(768) {
        Text("Pick which apps appear in the panel. Editable later in the Admin Panel.", color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        when {
            error != null -> { SetupMessage(error, true); SetupButton("Retry", !busy, primary = false, onClick = onRetry) }
            apps == null -> Text("Loading apps…", color = OnboardingTextSecondary)
            apps.isEmpty() -> Text("No installable apps found yet. You can add them later from the Admin Panel.", color = OnboardingTextSecondary)
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SetupButton("All", !busy, primary = false) { selected = apps.filter { !it.managed || it.allowed }.map { it.id }.toSet() }
                    SetupButton("None", !busy, primary = false) { selected = apps.filter { it.managed && it.allowed }.map { it.id }.toSet() }
                }
                BoxWithConstraints {
                    val columns = if (maxWidth >= 600.dp) 3 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        apps.chunked(columns).forEach { chunk -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            chunk.forEach { app ->
                                Row(Modifier.weight(1f).border(1.dp, if (app.id in selected) OnboardingPrimary else OnboardingCardBorder, RoundedCornerShape(12.dp))
                                    .background(if (app.id in selected) OnboardingPrimary.copy(alpha = .15f) else OnboardingRowBg, RoundedCornerShape(12.dp))
                                    .toggleable(app.id in selected, enabled = !busy && !app.managed, role = Role.Switch) {
                                        selected = if (it) selected + app.id else selected - app.id
                                    }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    app.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(36.dp)) }
                                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                        Text(app.title, color = OnboardingTextPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                                        if (app.managed) Text("Managed", color = OnboardingTextSecondary, fontSize = 12.sp)
                                    }
                                    Checkbox(app.id in selected, onCheckedChange = null)
                                }
                            }
                            repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                        } }
                    }
                }
            }
        }
        SetupButton("Continue with ${selected.size} app${if (selected.size == 1) "" else "s"}", !busy && apps != null && error == null,
            modifier = Modifier.fillMaxWidth()) {
            val ids = apps.orEmpty().map { it.id }.toSet()
            onNext(hiddenPackages.filter { it !in ids }.toSet() + apps.orEmpty().filter { it.id !in selected && !it.managed }.map { it.id })
        }
    }
}

@Composable
fun NativeOnboardingLibraryContent(busy: Boolean, onImport: () -> Unit, onAddCatalog: suspend (String, String) -> Boolean, onNext: () -> Unit, managed: Boolean = false) {
    var url by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    SetupCard(672) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
            Icon(painterResource(R.drawable.onboarding_library), null, Modifier.size(48.dp).background(OnboardingPrimary.copy(alpha = .3f), RoundedCornerShape(12.dp)).padding(12.dp), tint = Color.White)
            Column(Modifier.weight(1f)) {
                SetupHeading("Connect the reading library")
                Spacer(Modifier.height(4.dp))
                Text("No catalog is preloaded. Add an institution's OPDS feed or import a local EPUB, PDF, audiobook, MP3, or AAC file when you want one.", color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        SetupButton("Import a local publication", !busy, primary = false, modifier = Modifier.fillMaxWidth(), leadingIcon = R.drawable.onboarding_upload, onClick = onImport)
        Column(Modifier.fillMaxWidth().background(OnboardingRowBg, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val isWide = maxWidth >= 480.dp
                if (isWide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            SetupField(url, { url = it }, "Institutional OPDS URL (optional)", busy || managed, keyboard = KeyboardType.Uri, placeholder = "https://library.example.org/opds")
                        }
                        SetupButton(if (managed) "Managed by ArborXR" else "Add catalog", !busy && !managed && url.isNotBlank(), primary = false) {
                            scope.launch { if (onAddCatalog(url.trim(), "")) url = "" }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SetupField(url, { url = it }, "Institutional OPDS URL (optional)", busy || managed, keyboard = KeyboardType.Uri, placeholder = "https://library.example.org/opds")
                        SetupButton(if (managed) "Managed by ArborXR" else "Add catalog", !busy && !managed && url.isNotBlank(), primary = false, modifier = Modifier.fillMaxWidth()) {
                            scope.launch { if (onAddCatalog(url.trim(), "")) url = "" }
                        }
                    }
                }
            }
            Text("HTTPS only. Licensed borrowing and DRM require the library's approved authentication connector.", color = OnboardingTextSecondary, fontSize = 12.sp)
        }
        SetupButton("Continue", !busy, modifier = Modifier.fillMaxWidth(), trailingIcon = R.drawable.onboarding_arrow_right, onClick = onNext)
    }
}

@Composable
fun NativeOnboardingOptionalContent(busy: Boolean, onOpenWifi: () -> Unit, onAddYouTube: suspend (String) -> Boolean, onFinish: () -> Unit, managed: Boolean = false, wifiSsid: String? = null) {
    var input by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    SetupCard(672) {
        Text("You can also set these up later from Settings or the Admin Panel.", color = OnboardingTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        Column(Modifier.fillMaxWidth().background(OnboardingRowBg, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.onboarding_wifi), null, Modifier.size(20.dp), tint = OnboardingTextSecondary)
                Text(if (wifiSsid != null) "Connected to $wifiSsid" else "Connect Wi-Fi", color = OnboardingTextPrimary, fontWeight = FontWeight.Medium)
                if (wifiSsid != null) {
                    Icon(painterResource(R.drawable.onboarding_check), null, Modifier.size(16.dp), tint = Color(0xFF7AC99A))
                }
            }
            SetupButton(if (wifiSsid != null) "Change network" else "Open Wi-Fi settings", primary = false, onClick = onOpenWifi)
        }
        Column(Modifier.fillMaxWidth().background(OnboardingRowBg, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.onboarding_youtube), null, Modifier.size(20.dp), tint = OnboardingTextSecondary)
                Text("Add YouTube channels", color = OnboardingTextPrimary, fontWeight = FontWeight.Medium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SetupField(input, { input = it }, "Channel name, @handle, or URL", busy || managed, placeholder = "Channel name, @handle, or URL")
                }
                SetupButton(if (managed) "Managed by ArborXR" else "Add", !busy && !managed && input.isNotBlank(), primary = false) {
                    scope.launch { if (onAddYouTube(input.trim())) input = "" }
                }
            }
        }
        SetupButton("Finish setup", !busy, modifier = Modifier.fillMaxWidth(), trailingIcon = R.drawable.onboarding_check, onClick = onFinish)
    }
}

@Composable
fun NativeOnboardingRecoveryContent(busy: Boolean = false, managerResetRequired: Boolean = false, onRetry: () -> Unit) {
    SetupCard(560) {
        SetupHeading("Could not load settings")
        Text(if (managerResetRequired) "The Admin PIN record could not be recovered. Ask your device manager to clear OpenPanel app data through ArborXR or your MDM, then set up the device again." else "Trying again.", color = OnboardingTextSecondary)
        SetupButton("Retry", !busy, onClick = onRetry)
    }
}

@Composable
private fun SetupCard(maxWidth: Int, padding: Dp = 24.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.widthIn(max = maxWidth.dp).fillMaxWidth(), color = OnboardingCardBg, shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, OnboardingCardBorder)) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@Composable
private fun SetupRow(verticalPadding: Dp = 16.dp, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().background(OnboardingRowBg, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun SetupHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, color = OnboardingTextPrimary, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium, modifier = modifier.semantics { heading() })
}

@Composable
private fun SetupMessage(text: String, error: Boolean = false) {
    Text(text, color = if (error) OnboardingError else OnboardingTextSecondary, fontSize = 14.sp,
        modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun SetupButton(text: String, enabled: Boolean = true, primary: Boolean = true, modifier: Modifier = Modifier, leadingIcon: Int? = null, trailingIcon: Int? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Button(onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = if (primary) OnboardingPrimary else OnboardingCardBorder, contentColor = Color.White),
        shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 48.dp).onFocusChanged { focused = it.isFocused }
            .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(12.dp))) {
        leadingIcon?.let { Icon(painterResource(it), null, Modifier.padding(end = 8.dp).size(16.dp)) }
        Text(text, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium)
        trailingIcon?.let { Icon(painterResource(it), null, Modifier.padding(start = 8.dp).size(16.dp)) }
    }
}

@Composable
private fun SetupField(value: String, onChange: (String) -> Unit, label: String, busy: Boolean, modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text, placeholder: String? = null) {
    OutlinedTextField(value, onChange, label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = OnboardingTextSecondary) } },
        enabled = !busy, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        shape = RoundedCornerShape(12.dp), modifier = modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = OnboardingCardBorder, unfocusedContainerColor = OnboardingCardBorder,
            focusedTextColor = OnboardingTextPrimary, unfocusedTextColor = OnboardingTextPrimary, focusedLabelColor = OnboardingTextSecondary,
            unfocusedLabelColor = OnboardingTextSecondary, focusedBorderColor = OnboardingPrimary, unfocusedBorderColor = Color(0xFF525252)))
}

@Composable
private fun SetupToggle(title: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit, detail: String? = null) {
    SetupRow(verticalPadding = if (detail != null) 12.dp else 16.dp) {
        Icon(painterResource(if (title == "Hide lock screen") R.drawable.onboarding_lock else R.drawable.onboarding_bell_off), null, Modifier.size(24.dp), tint = OnboardingTextSecondary)
        Column(Modifier.weight(1f)) { Text(title, color = OnboardingTextPrimary); detail?.let { Text(it, color = OnboardingTextSecondary, fontSize = 14.sp) } }
        Switch(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun SetupUsage(title: String, used: Long, total: Long, icon: Int, barColor: Color) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val usedFormatted = String.format(locale, "%.1f GB", used / 1_073_741_824.0)
    val totalFormatted = String.format(locale, "of %.1f GB", total / 1_073_741_824.0)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = OnboardingTextSecondary)
            Text(title, color = Color(0xFFD4D4D4), fontSize = 14.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(usedFormatted, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.alignByBaseline())
            Text(totalFormatted, color = Color(0xFF8F8F8F), fontSize = 14.sp, modifier = Modifier.alignByBaseline())
        }
        LinearProgressIndicator(
            progress = { if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(8.dp),
            color = barColor,
            trackColor = Color(0xFF141414),
            strokeCap = StrokeCap.Round
        )
    }
}
