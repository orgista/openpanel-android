package com.orgista.openpanel

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun NativeHomeParentPrompt(runtime: PanelRuntime, launch: Boolean, remote: Boolean, error: String?, busy: Boolean,
    onPin: (String) -> Unit, onAuthenticated: () -> Unit, onCancel: () -> Unit) {
    val television = remote || nativeHomeTelevisionLayout()
    DisposableEffect(runtime) { onDispose { runtime.homeParentBackdrop = null } }
    if (television) NativeTvCanvas { NativeHomeParentPromptContent(runtime, launch, true, error, busy, onPin, onAuthenticated, onCancel) }
    else NativeHomeParentPromptContent(runtime, launch, false, error, busy, onPin, onAuthenticated, onCancel)
}

@Composable
private fun NativeHomeParentPromptContent(runtime: PanelRuntime, launch: Boolean, remote: Boolean, error: String?, busy: Boolean,
    onPin: (String) -> Unit, onAuthenticated: () -> Unit, onCancel: () -> Unit) {
    val panel by runtime.store.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val local = remember(panel.revision) { parsePreferences(panel.values["openpanel.adminSettings.v1"]) }
    val managed = NativeManagedPreferences.tablet(ManagedSettingsFile.acceptedSettings())
    val snapshot by produceState(JSONObject(), context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { NativeHomeStatus(context.applicationContext).apply(JSONObject()) }
    }
    val header = HomeState(loading = false, tabletName = managed.optString("tabletName", local.optString("tabletName")),
        wifi = snapshot.optString("wifi"), bluetooth = snapshot.optString("bluetooth"), battery = snapshot.optString("battery"),
        profileIcon = managed.optString("tabletIcon", local.optString("tabletIcon", "rocket")))
    var step by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf("") }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    var recovering by remember { mutableStateOf(false) }
    var resetFinished by remember { mutableStateOf(false) }
    val scroll = key(step, error) { rememberScrollState() }
    val scope = rememberCoroutineScope()
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if (response.resultCode == android.app.Activity.RESULT_OK) response.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { answer = it; recoveryError = null }
    }
    fun verifyAnswer() {
        if (recovering) return
        recoveryError = null
        recovering = true
        scope.launch {
            try {
                if (runtime.pin.verifyAdminAnswer(answer)) { answer = ""; recoveryError = null; step = 2 }
                else {
                    val wait = runtime.pin.lockoutRemaining(NativePinKind.Admin)
                    recoveryError = if (wait > 0) "Try again in ${(wait + 999) / 1000} s." else "That answer doesn't match."
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { recoveryError = "Could not verify admin access. Try again." }
            finally { recovering = false }
        }
    }
    DisposableEffect(Unit) { onDispose { if (step == 2 && !resetFinished) runtime.pin.clearAdminSession() } }
    fun close() { runtime.pin.clearAdminSession(); onCancel() }
    fun settings(section: String) { close(); runtime.settingsRoute.value = NativeSettingsRoute(true, section) }
    BackHandler { if (!recovering) { if (step == 0) close() else { step = 0; answer = ""; runtime.pin.clearAdminSession() } } }
    Box(Modifier.fillMaxSize().imePadding()) {
    val backdrop = runtime.homeParentBackdrop
    if (remote && backdrop != null) Image(backdrop.asImageBitmap(), null, Modifier.fillMaxSize().blur(28.dp), contentScale = ContentScale.Crop)
    else HomeWallpaper(local.optString("wallpaperId", "mist"))
    Column(Modifier.fillMaxSize()) {
        if (remote) {
            HomeHeader(header, true, false, { settings("wifi") }, { settings("wifi") }, { settings("bluetooth") })
            Spacer(Modifier.height(12.dp))
        } else Box(Modifier.height(64.dp)) {
            FloatingHeader(header, homeWindowSize().width < 600, { settings("wifi") }, { settings("wifi") }, { settings("bluetooth") })
        }
        Column(Modifier.weight(1f).fillMaxWidth().background(Color(0xB8080A0E)).verticalScroll(scroll).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            if (launch) Text("Ask a parent", color = Color.White, fontSize = 56.sp, lineHeight = 84.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            when (step) {
                0 -> NativePinScreen(title = "Enter Admin PIN", error = error, busy = busy, remoteMode = remote, rectangularKeys = remote,
                    onComplete = onPin, onCancel = ::close, onForgot = if (remote) null else ({ step = 1 }))
                1 -> Surface(color = PinMaterial, shape = RoundedCornerShape(if (remote) 16.dp else 28.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, PinHairline),
                    modifier = Modifier.widthIn(max = if (remote) 512.dp else 448.dp).fillMaxWidth()) {
                    val accent = if (remote) Color(0xFF1447E6) else Color(0xFF0088FF)
                    Column(Modifier.padding(horizontal = if (remote) 16.dp else 32.dp, vertical = if (remote) 12.dp else 32.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(24.dp).border(2.dp, Color(0xFF60A5FA), CircleShape), contentAlignment = Alignment.Center) {
                                Text("?", color = Color(0xFF60A5FA), fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text("Reset PIN", color = Color.White, fontSize = if (remote) 24.sp else 28.sp,
                                lineHeight = if (remote) 32.sp else 34.sp, fontWeight = if (remote) FontWeight.Medium else FontWeight.Bold)
                        }
                        Spacer(Modifier.height(if (remote) 8.dp else 24.dp))
                        Text(parsePreferences(panel.values["openpanel.admin.v1"]).optString("question"), color = SessionSecondary,
                            fontSize = 16.sp, lineHeight = 24.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            NativeSettingsTextField(answer, { answer = it }, "Your answer", "Your answer", !recovering,
                                Modifier.weight(1f), backgroundColor = Color(0xFF09090B), onDone = ::verifyAnswer)
                            IconButton(onClick = {
                                try { voice.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say your recovery answer")) }
                                catch (_: android.content.ActivityNotFoundException) { recoveryError = "Voice input isn't available right now." }
                            }, enabled = !recovering, modifier = Modifier.size(48.dp).background(if (remote) Color(0xFF23355E) else Color(0xFF29292C), RoundedCornerShape(8.dp))
                                .semantics { contentDescription = "Answer by voice" }) { AdminMicrophone() }
                        }
                        Spacer(Modifier.height(16.dp))
                        recoveryError?.let {
                            Text(it, color = Color(0xFFFCA5A5), fontSize = 14.sp, modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Assertive })
                            Spacer(Modifier.height(16.dp))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { answer = ""; recoveryError = null; step = 0 }, enabled = !recovering,
                                modifier = Modifier.weight(1f).height(if (remote) 40.dp else 48.dp), shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = if (remote) Color(0xFF282828) else Color.Transparent, contentColor = if (remote) SessionSecondary else accent)) {
                                Text("Back", fontSize = if (remote) 16.sp else 17.sp, fontWeight = FontWeight.Medium)
                            }
                            Button(onClick = ::verifyAnswer, enabled = !recovering,
                                modifier = Modifier.weight(1f).height(if (remote) 40.dp else 48.dp), shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White,
                                    disabledContainerColor = accent.copy(alpha = .5f), disabledContentColor = Color.White.copy(alpha = .5f))) {
                                Text(if (recovering) "Checking…" else "Verify", fontSize = if (remote) 16.sp else 17.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                2 -> NativeKidPinEditor(remove = false, remoteMode = remote, admin = true, rectangularKeys = remote, firstTitle = "Set a New PIN", confirmTitle = "Confirm New PIN",
                    onSave = { value -> runtime.pin.changeAdminPin(requireNotNull(value)); resetFinished = true; onAuthenticated() }, onCancel = ::close)
            }
            if (remote && step == 0) TextButton(onClick = { step = 1 }, modifier = Modifier.height(20.dp), contentPadding = PaddingValues(0.dp)) {
                Text("Forgot PIN?", color = SessionSecondary, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
    }
    }
}

private fun parsePreferences(value: String?): JSONObject = try { JSONObject(value ?: "{}") }
    catch (_: org.json.JSONException) { JSONObject() }
