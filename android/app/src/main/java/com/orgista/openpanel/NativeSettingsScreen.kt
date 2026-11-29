package com.orgista.openpanel

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

private val SettingsAccent = Color(0xFF0088FF)
private val SettingsSecondary = Color(0xFFB6B6BA)
private val SettingsGroup = Color(0xFF27272A)

@Composable
fun NativeSettingsScreen(
    state: PanelState, repository: NativeConnectivityRepository,
    onPreference: (String, Any?) -> Unit, onClose: () -> Unit,
    initialTab: String = "wifi", onAdmin: () -> Unit = {}, television: Boolean = false, adminSession: Boolean = false,
) {
    val connectivity by repository.state.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(repository) {
        while (true) { repository.refreshWifiConnection(); delay(2_000) }
    }
    NativeSettingsContent(state, connectivity, onAction = { action, value ->
        scope.launch {
            when (action) {
                "wifi" -> repository.scanWifi()
                "bluetooth" -> repository.scanBluetooth()
                "connect" -> { val input = JSONObject(value); repository.connect(input.getString("ssid"), input.optString("password")) }
                "forget" -> repository.forget(value)
                "pair", "unpair" -> repository.pair(value, action == "unpair")
                "toggle" -> repository.toggleBluetooth(value == "true")
                "city" -> repository.searchCity(value)
            }
        }
    }, onPreference = onPreference, onClose = onClose, initialTab = initialTab, onAdmin = onAdmin, television = television, adminSession = adminSession)
}

@Composable
fun NativeSettingsContent(
    state: PanelState, connectivity: NativeConnectivityState,
    onAction: (String, String) -> Unit, onPreference: (String, Any?) -> Unit,
    onClose: () -> Unit, initialTab: String = "wifi", onAdmin: () -> Unit = {}, television: Boolean = false, adminSession: Boolean = false,
) {
    var tab by rememberSaveable(initialTab) { mutableStateOf(initialTab.takeIf { it in setOf("wifi", "bluetooth", "appearance", "weather") } ?: "wifi") }
    var wifiExpanded by rememberSaveable { mutableStateOf(!television) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    val scanning = connectivity.scanning && (connectivity.scanKind == null || connectivity.scanKind == tab)
    LaunchedEffect(tab) { if (tab == "bluetooth" || tab == "wifi" && !television) onAction(tab, "") }
    var joining by remember { mutableStateOf<NativeWifiNetwork?>(null) }
    var forgetting by remember { mutableStateOf<String?>(null) }
    var unpairing by remember { mutableStateOf<NativeBtDevice?>(null) }
    val managed = remember(ManagedSettingsFile.acceptedContents()) { NativeManagedPreferences.tablet(ManagedSettingsFile.acceptedSettings()) }
    val preferences = remember(state.values["openpanel.adminSettings.v1"], managed?.toString()) {
        JSONObject(state.values["openpanel.adminSettings.v1"] ?: "{}").apply {
            managed?.keys()?.forEach { key -> put(key, managed.get(key)) }
        }
    }
    val savePreference: (String, Any?) -> Unit = { field, value -> if (managed?.has(field) != true) onPreference(field, value) }
    val sections = listOf("wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "appearance" to "Appearance", "weather" to "Weather")
    BackHandler { when { joining != null -> joining = null; forgetting != null -> forgetting = null; unpairing != null -> unpairing = null; else -> onClose() } }
    MaterialTheme(colorScheme = darkColorScheme(primary = SettingsAccent, onPrimary = Color.White, secondary = SettingsAccent, onSecondary = Color.White, secondaryContainer = SettingsAccent, onSecondaryContainer = Color.White, surface = SettingsGroup, background = Color(0xFF18181A), onSurface = Color.White, onBackground = Color.White)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(if (television) Color(0xFF171717) else Color(0xFF18181A)).safeDrawingPadding().imePadding().semantics { paneTitle = "Settings" }) {
            val wide = !television && maxWidth >= 700.dp
            val sidebarWidth = if (maxWidth >= 1_000.dp) 280.dp else 220.dp
            val navigation: @Composable () -> Unit = {
                sections.forEach { (key, title) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (tab == key) SettingsAccent.copy(alpha = .18f) else Color.Transparent)
                        .clickable { tab = key }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp).semantics { selected = tab == key },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(30.dp).background(SettingsGroup, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                            SettingsGlyph(key, if (tab == key) SettingsAccent else Color.White)
                        }
                        Text(title, color = if (tab == key) SettingsAccent else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onAdmin).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(30.dp).background(SettingsGroup, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { SettingsGlyph("admin", Color.White) }
                    Text("Admin", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
            }
            Row(Modifier.fillMaxSize()) {
                if (wide) Column(Modifier.width(sidebarWidth).fillMaxHeight().background(Color(0xFF121314)).padding(16.dp).verticalScroll(rememberScrollState())) {
                    Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 32.dp))
                    navigation()
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth().padding(start = if (television) 16.dp else 32.dp, top = if (television) 14.dp else 26.dp, end = if (television) 16.dp else 20.dp, bottom = if (television) 14.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (television) "Settings" else sections.first { it.first == tab }.second, fontSize = if (television) 24.sp else 28.sp, fontWeight = if (television) FontWeight.Medium else FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f).semantics { heading() })
                        IconButton(onClick = onClose, modifier = Modifier.size(if (television) 40.dp else 48.dp).semantics { contentDescription = "Close settings" }) {
                            Canvas(Modifier.size(24.dp)) { drawLine(SettingsSecondary, Offset(5.dp.toPx(), 5.dp.toPx()), Offset(19.dp.toPx(), 19.dp.toPx()), 2.dp.toPx()); drawLine(SettingsSecondary, Offset(19.dp.toPx(), 5.dp.toPx()), Offset(5.dp.toPx(), 19.dp.toPx()), 2.dp.toPx()) }
                        }
                    }
                    if (!wide && !television) ScrollableTabRow(selectedTabIndex = sections.indexOfFirst { it.first == tab }, edgePadding = 8.dp, containerColor = Color.Transparent) {
                        sections.forEach { (key, title) -> Tab(selected = tab == key, onClick = { tab = key }, text = { Text(title) }) }
                        Tab(selected = false, onClick = onAdmin, text = { Text("Admin") })
                    }
                    if (television) HorizontalDivider(color = SettingsGroup)
                    if (television) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        sections.take(2).forEach { (key, title) ->
                            Button(onClick = { tab = key }, shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = if (tab == key) Color(0xFF1447E6) else SettingsGroup), modifier = Modifier.tvFocusRing(RoundedCornerShape(8.dp)).semantics { selected = tab == key }) {
                                val tint = if (tab == key) Color.White else SettingsSecondary
                                SettingsGlyph(key, tint); Spacer(Modifier.width(8.dp)); Text(title, fontSize = 16.sp, color = tint, fontWeight = FontWeight.Medium)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        FilledTonalButton(onClick = { if (tab == "wifi") wifiExpanded = true; onAction(tab, "") },
                            enabled = !scanning && (tab != "bluetooth" || connectivity.bluetoothEnabled), colors = ButtonDefaults.filledTonalButtonColors(containerColor = SettingsGroup, contentColor = SettingsSecondary), modifier = Modifier.tvFocusRing(RoundedCornerShape(8.dp)), shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                            SettingsGlyph("refresh", SettingsSecondary); Spacer(Modifier.width(8.dp))
                            Text(if (scanning) "Scanning…" else if (tab == "bluetooth") "Scan for devices" else if (wifiExpanded) "Refresh networks" else "Browse networks", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (television) HorizontalDivider(color = SettingsGroup)
                    Column(Modifier.weight(1f).fillMaxWidth().then(if (television) Modifier.onSizeChanged { viewportHeight = it.height } else Modifier).verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 32.dp else 16.dp, vertical = 16.dp), verticalArrangement = if (television && tab == "wifi" && !wifiExpanded) Arrangement.Center else Arrangement.spacedBy(12.dp)) {
                        when (tab) {
                            "wifi" -> if (television && !wifiExpanded) {
                                Box(Modifier.fillMaxWidth().heightIn(min = 192.dp), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 512.dp)) {
                                        SettingsGlyph("wifi", Color(0xFF737373), 36.dp)
                                        Spacer(Modifier.height(16.dp))
                                        Text("Wi-Fi network list is collapsed", color = Color(0xFFD4D4D4), fontSize = 16.sp)
                                        Spacer(Modifier.height(8.dp))
                                        Text("Select Browse networks to scan and navigate available Wi-Fi. Leave it collapsed to move directly to Admin Mode.", color = SettingsSecondary, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                }
                            } else {
                                if (!television) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    FilledTonalButton(onClick = { onAction("wifi", "") }, enabled = !scanning,
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = SettingsGroup, contentColor = SettingsSecondary), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                                        SettingsGlyph("refresh", SettingsSecondary); Spacer(Modifier.width(8.dp)); Text(if (scanning) "Scanning…" else "Refresh networks")
                                    }
                                }
                                if (connectivity.networks.isEmpty() && !scanning && connectivity.error == null) Text("No networks found", color = SettingsSecondary)
                                connectivity.networks.forEach { network ->
                                    val editing = television && joining?.ssid == network.ssid
                                    val connect = {
                                        if (network.secured) joining = network else onAction("connect", JSONObject().put("ssid", network.ssid).put("password", "").toString())
                                    }
                                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SettingsGroup)
                                        .then(if (editing) Modifier.border(3.dp, Color(0xFFD4D4D8), RoundedCornerShape(12.dp)) else Modifier)) {
                                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SettingsGroup).clickable(enabled = !network.connected, onClick = connect).heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                            WifiSignal(network.signal)
                                            Column(Modifier.weight(1f)) {
                                                Text(network.ssid, color = Color.White, fontSize = 17.sp)
                                                if (NativeConnectivityRules.isManaged(network)) Text("Managed", fontSize = 14.sp, color = SettingsSecondary)
                                            }
                                            if (network.secured) SettingsGlyph("lock", SettingsSecondary)
                                            if (television && !network.connected) Button(onClick = connect, shape = RoundedCornerShape(6.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1447E6)),
                                                modifier = Modifier.tvFocusRing(RoundedCornerShape(6.dp))) { Text("Connect") }
                                            if (network.connected && television) Text("Connected", fontSize = 14.sp, color = Color(0xFF4ADE80), fontWeight = FontWeight.Medium,
                                                modifier = Modifier.background(Color(0xFF14532D).copy(alpha = .35f), RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
                                            else if (network.connected) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                SettingsGlyph("check", SettingsSecondary)
                                                Text("Connected", fontSize = 14.sp, color = SettingsSecondary, fontWeight = FontWeight.Medium)
                                            }
                                            if (network.canForget && television) TextButton(onClick = { forgetting = network.ssid }, shape = RoundedCornerShape(6.dp),
                                                colors = ButtonDefaults.textButtonColors(containerColor = Color(0xFF7F1D1D).copy(alpha = .4f), contentColor = Color(0xFFF87171)),
                                                modifier = Modifier.tvFocusRing(RoundedCornerShape(6.dp))) { Text("Forget") }
                                            else if (network.canForget) TextButton(onClick = { forgetting = network.ssid }) { Text("Forget", color = SettingsAccent) }
                                        }
                                        if (editing) NativeTvWifiPassword(network.ssid, viewportHeight, onCancel = { joining = null }) { password ->
                                            onAction("connect", JSONObject().put("ssid", network.ssid).put("password", password).toString())
                                            joining = null
                                        }
                                    }
                                }
                            }
                            "bluetooth" -> {
                                if (!television) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    FilledTonalButton(onClick = { onAction("bluetooth", "") }, enabled = connectivity.bluetoothEnabled && !scanning,
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = SettingsGroup, contentColor = SettingsSecondary), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                                        SettingsGlyph("refresh", SettingsSecondary); Spacer(Modifier.width(8.dp)); Text(if (scanning) "Scanning…" else "Scan for devices")
                                    }
                                }
                                Row(Modifier.fillMaxWidth().heightIn(min = if (television) 88.dp else 0.dp).background(SettingsGroup, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SettingsGlyph("bluetooth", SettingsAccent)
                                    Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        Text("Bluetooth", color = Color.White, fontSize = 17.sp)
                                        Text(if (connectivity.bluetoothEnabled) "On" else "Off", color = SettingsSecondary, fontSize = 14.sp)
                                    }
                                    Switch(thumbContent = {}, colors = settingsSwitchColors(television), checked = connectivity.bluetoothEnabled, onCheckedChange = { onAction("toggle", it.toString()) }, modifier = Modifier.semantics { contentDescription = "Bluetooth enabled" })
                                }
                                if (!connectivity.bluetoothEnabled) Text("Turn on Bluetooth to scan.", color = SettingsSecondary)
                                val touch = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK != Configuration.UI_MODE_TYPE_TELEVISION
                                val devices = NativeConnectivityRules.bluetooth(connectivity.devices, touch)
                                if (devices.isEmpty() && connectivity.bluetoothEnabled && !scanning) {
                                    Box(Modifier.fillMaxWidth().background(SettingsGroup, RoundedCornerShape(12.dp)).padding(32.dp), contentAlignment = Alignment.Center) { Text("No devices found", color = SettingsSecondary) }
                                }
                                if (devices.isNotEmpty()) listOf(true to "Paired devices", false to "Available devices").forEach { (paired, title) ->
                                    Text(title, color = SettingsSecondary, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                                    devices.filter { it.paired == paired }.forEach { device ->
                                        Row(Modifier.fillMaxWidth().heightIn(min = if (television) 88.dp else 0.dp).background(SettingsGroup, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) { Text(device.name, color = Color.White, fontSize = 17.sp); if (device.connected) Text("Connected", color = SettingsSecondary, fontSize = 14.sp) }
                                            TextButton(onClick = { if (paired) unpairing = device else onAction("pair", device.address) }) { Text(if (paired) "Unpair" else "Pair") }
                                        }
                                    }
                                }
                            }
                            "appearance" -> AppearanceSettings(preferences, savePreference, managed, adminSession)
                            "weather" -> WeatherSettings(preferences, connectivity.copy(scanning = scanning), onAction, savePreference, managed)
                        }
                        if (tab in setOf("wifi", "bluetooth", "weather") && (tab != "wifi" || wifiExpanded)) {
                            connectivity.error?.let { Text(it, color = Color(0xFFFFB4AB), modifier = Modifier.padding(12.dp)) }
                            connectivity.notice?.let { Text(it, color = SettingsSecondary, modifier = Modifier.background(SettingsGroup, RoundedCornerShape(12.dp)).padding(16.dp)) }
                            if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    if (television) HorizontalDivider(color = SettingsGroup)
                    if (television) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
                        FilledTonalButton(onClick = onAdmin, colors = ButtonDefaults.filledTonalButtonColors(containerColor = SettingsGroup, contentColor = SettingsSecondary), modifier = Modifier.tvFocusRing(RoundedCornerShape(8.dp)), shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                            SettingsGlyph("admin", SettingsSecondary); Spacer(Modifier.width(8.dp)); Text("Admin Mode", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        joining?.takeUnless { television }?.let { network ->
            var password by remember(network.ssid) { mutableStateOf("") }
            AlertDialog(onDismissRequest = { joining = null }, title = { NativeWindowBars(); Text(network.ssid) }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    if (password.isNotEmpty() && password.length < 8) Text("Wi-Fi passwords have at least 8 characters.")
                }
            }, confirmButton = { TextButton(enabled = password.length >= 8, onClick = { onAction("connect", JSONObject().put("ssid", network.ssid).put("password", password).toString()); password = ""; joining = null }) { Text("Connect") } }, dismissButton = { TextButton(onClick = { password = ""; joining = null }) { Text("Cancel") } })
        }
        forgetting?.let { ssid -> AlertDialog(onDismissRequest = { forgetting = null }, title = { NativeWindowBars(); Text("Forget $ssid?") }, confirmButton = { TextButton(onClick = { onAction("forget", ssid); forgetting = null }) { Text("Forget") } }, dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } }) }
        unpairing?.let { device -> AlertDialog(onDismissRequest = { unpairing = null }, title = { NativeWindowBars(); Text("Unpair ${device.name}?") }, confirmButton = { TextButton(onClick = { onAction("unpair", device.address); unpairing = null }) { Text("Unpair") } }, dismissButton = { TextButton(onClick = { unpairing = null }) { Text("Cancel") } }) }
    }
}

@Composable
private fun WifiSignal(signal: Int) {
    val bars = NativeConnectivityRules.signalBars(signal)
    val label = listOf("Weak", "Fair", "Good", "Excellent")[bars - 1]
    Canvas(Modifier.size(20.dp).semantics { contentDescription = "$label signal" }) {
        repeat(4) { index ->
            val height = size.height * (index + 1) / 5
            drawRoundRect(if (index < bars) SettingsSecondary else Color(0xFF5E626A), Offset(size.width * index / 4, size.height - height), Size(size.width * .15f, height), CornerRadius(1.dp.toPx()))
        }
    }
}

@Composable
private fun SettingsGlyph(kind: String, tint: Color, dimension: androidx.compose.ui.unit.Dp = 20.dp) {
    Canvas(Modifier.size(dimension).semantics { if (kind == "lock") contentDescription = "Secured" }) {
        val unit = size.width / 20
        val stroke = Stroke(1.6f * unit)
        if (kind == "lock") {
            drawRoundRect(tint, Offset(4 * unit, 8 * unit), Size(12 * unit, 10 * unit), CornerRadius(2 * unit), style = stroke)
            drawArc(tint, 180f, 180f, false, Offset(6 * unit, 2 * unit), Size(8 * unit, 12 * unit), style = stroke)
        } else if (kind == "bluetooth") {
            val path = Path().apply { moveTo(10 * unit, 1 * unit); lineTo(16 * unit, 6 * unit); lineTo(4 * unit, 15 * unit); moveTo(10 * unit, 19 * unit); lineTo(16 * unit, 14 * unit); lineTo(4 * unit, 5 * unit); moveTo(10 * unit, 1 * unit); lineTo(10 * unit, 19 * unit) }
            drawPath(path, tint, style = stroke)
        } else if (kind == "refresh") {
            drawArc(tint, 30f, 270f, false, Offset(3 * unit, 3 * unit), Size(14 * unit, 14 * unit), style = stroke)
            val path = Path().apply { moveTo(12 * unit, 3 * unit); lineTo(17 * unit, 3 * unit); lineTo(17 * unit, 8 * unit) }
            drawPath(path, tint, style = stroke)
        } else if (kind == "admin") {
            val path = Path().apply { moveTo(10 * unit, 2 * unit); lineTo(17 * unit, 5 * unit); lineTo(17 * unit, 11 * unit); quadraticTo(17 * unit, 16 * unit, 10 * unit, 19 * unit); quadraticTo(3 * unit, 16 * unit, 3 * unit, 11 * unit); lineTo(3 * unit, 5 * unit); close() }
            drawPath(path, tint, style = stroke)
        } else if (kind == "check") {
            val path = Path().apply { moveTo(3 * unit, 10 * unit); lineTo(8 * unit, 15 * unit); lineTo(17 * unit, 5 * unit) }
            drawPath(path, tint, style = stroke)
        } else if (kind == "wifi") {
            listOf(18f, 12f, 6f).forEach { diameter ->
                drawArc(tint, 225f, 90f, false, Offset((20 - diameter) / 2 * unit, (17 - diameter / 2) * unit), Size(diameter * unit, diameter * unit), style = stroke)
            }
            drawCircle(tint, 1.3f * unit, Offset(10 * unit, 17 * unit))
        } else if (kind == "appearance") {
            drawCircle(tint, 8 * unit, style = stroke)
            listOf(Offset(7 * unit, 6 * unit), Offset(13 * unit, 6 * unit), Offset(5 * unit, 11 * unit), Offset(15 * unit, 11 * unit)).forEach { drawCircle(tint, 1.2f * unit, it) }
        } else if (kind == "weather") {
            drawCircle(tint, 4 * unit, Offset(7 * unit, 7 * unit), style = stroke)
            drawRoundRect(tint, Offset(5 * unit, 10 * unit), Size(14 * unit, 7 * unit), CornerRadius(3 * unit), style = stroke)
        }
    }
}

private val NativeWallpaperChoices = listOf(
    "voxel" to "Block Hills", "space" to "Space", "dinos" to "Dinosaur Valley", "reef" to "Reef", "racing" to "Race Track", "forest" to "Glow Forest", "aurora" to "Aurora", "candy" to "Candy Land", "robots" to "Night City", "jungle" to "Waterfall", "castle" to "Sky Castle", "seatown" to "Sea Town", "backyard" to "Backyard", "rescuetown" to "Harbor Town", "meadow" to "Meadow Path", "herocity" to "Hero City", "icekingdom" to "Ice Kingdom", "platformer" to "Sky Islands", "brickcity" to "Brick City", "blockworld" to "Block World", "nightcity" to "Gothic City", "comicheroes" to "Comic Heroes", "neonstage" to "Neon Stage", "toyroom" to "Toy Room", "doodlecity" to "Doodle City", "dragonisle" to "Dragon Isle", "webcity" to "Web City",
    "slate" to "Slate", "sage" to "Sage", "clay" to "Clay", "dusk" to "Dusk", "rose" to "Rose", "ocean" to "Ocean", "mist" to "Mist", "tide" to "Tide", "bloom" to "Bloom", "sand" to "Sand", "arcs" to "Arcs", "folds" to "Folds",
)

@Composable
private fun AppearanceSettings(preferences: JSONObject, onPreference: (String, Any?) -> Unit, managedTablet: JSONObject?, adminSession: Boolean) {
    val current = preferences.optString("wallpaperId", "mist")
    val context = LocalContext.current
    val photos by produceState<List<Pair<String, String>>>(emptyList(), context) {
        value = withContext(Dispatchers.IO) {
            try { TabletPhotoStore(java.io.File(context.filesDir, "tablet-photos")).files().mapIndexed { index, file -> "photo:${file.nameWithoutExtension}" to "Photo ${index + 1}" } }
            catch (error: java.io.IOException) { android.util.Log.w("OpenPanel", "Photo choices unavailable", error); emptyList() }
        }
    }
    val managed = ManagedSettingsFile.acceptedSettings()
    val seasons = managed?.optJSONArray("seasons")
    val today = LocalDate.now().toString().substring(5)
    val ordered = remember(seasons?.toString()) { (0 until (seasons?.length() ?: 0)).map { seasons!!.getJSONObject(it) }.sortedBy { it.optString("from") } }
    val season = ordered.lastOrNull { it.optString("from") <= today } ?: ordered.lastOrNull()
    val seasonal = season?.optJSONArray("wallpapers")
    if (seasonal != null && seasonal.length() > 0) {
        Text("Seasonal · ${season.optString("name")}", color = SettingsSecondary, modifier = Modifier.semantics { heading() })
        val slot = current.removePrefix("season:").takeIf { current.startsWith("season:") && it.matches(Regex("[0-9]+")) }?.toLongOrNull()
        val selected = slot?.let { "season:${it % seasonal.length()}" } ?: current
        WallpaperGrid((0 until seasonal.length()).map { "season:$it" to "Seasonal ${it + 1}" }, selected, onPreference, (0 until seasonal.length()).associate { "season:$it" to seasonal.getString(it) }, enabled = managedTablet?.has("wallpaperId") != true)
    }
    Text("WALLPAPER", fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = .78.sp, color = SettingsSecondary, modifier = Modifier.clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString("Wallpaper"); heading() })
    WallpaperGrid(NativeWallpaperChoices + photos, current, onPreference, enabled = managedTablet?.has("wallpaperId") != true)
    Text("LOCK SCREEN", fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = .78.sp, color = SettingsSecondary, modifier = Modifier.padding(top = 16.dp).clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString("Lock screen"); heading() })
    Row(Modifier.fillMaxWidth().background(SettingsGroup, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Show lock screen", color = Color.White, modifier = Modifier.weight(1f))
        Switch(thumbContent = {}, colors = settingsSwitchColors(), checked = preferences.optBoolean("lockScreenEnabled", true), enabled = managedTablet?.has("lockScreenEnabled") != true &&
                NativeSettingsPolicy.preferenceAllowed("lockScreenEnabled", !preferences.optBoolean("lockScreenEnabled", true), adminSession),
            onCheckedChange = { onPreference("lockScreenEnabled", it) }, modifier = Modifier.semantics { contentDescription = "Show lock screen" })
    }
    if (!preferences.optBoolean("lockScreenEnabled", true)) return
    Text("CLOCK STYLE", fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = .78.sp, color = SettingsSecondary, modifier = Modifier.padding(top = 16.dp).clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString("Clock style"); heading() })
    listOf("digital" to "Digital", "date" to "Date", "analog" to "Analog").forEach { (value, title) ->
        Row(Modifier.fillMaxWidth().clickable(enabled = managedTablet?.has("clockStyle") != true) { onPreference("clockStyle", value) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(preferences.optString("clockStyle", "date") == value, enabled = managedTablet?.has("clockStyle") != true, onClick = { onPreference("clockStyle", value) }); Text(title, color = Color.White)
        }
    }
    Text("Lock background", color = SettingsSecondary, modifier = Modifier.semantics { heading() })
    listOf("wallpaper" to "Same as wallpaper", "black" to "Dimmed black").forEach { (value, title) ->
        Row(Modifier.fillMaxWidth().clickable(enabled = managedTablet?.has("lockBackground") != true) { onPreference("lockBackground", value) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(preferences.optString("lockBackground", "wallpaper") == value, enabled = managedTablet?.has("lockBackground") != true, onClick = { onPreference("lockBackground", value) }); Text(title, color = Color.White)
        }
    }
}

@Composable
private fun WallpaperGrid(choices: List<Pair<String, String>>, current: String, onPreference: (String, Any?) -> Unit, resolved: Map<String, String> = emptyMap(), enabled: Boolean = true) {
    BoxWithConstraints {
        val columns = (maxWidth / 170.dp).toInt().coerceIn(2, 5)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            choices.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (id, title) ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).border(if (current == id) 3.dp else 1.dp, if (current == id) SettingsAccent else Color.Transparent, RoundedCornerShape(12.dp))
                            .clickable(enabled = enabled) { onPreference("wallpaperId", id) }.semantics { selected = current == id; contentDescription = title }) {
                            WallpaperThumbnail(resolved[id] ?: id)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun WallpaperThumbnail(id: String) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(null, id) {
        value = withContext(Dispatchers.IO) {
            try {
                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                val localFile = when {
                    id.matches(Regex("photo:[0-9a-f-]{36}")) -> java.io.File(context.filesDir, "tablet-photos/${id.removePrefix("photo:")}.jpg")
                    id.startsWith("file:") && ManagedWallpaperFiles.validName(id.removePrefix("file:")) -> {
                        val folder = ManagedSettingsFile.read(context).optString("folderPath")
                        val file = java.io.File(folder, id.removePrefix("file:"))
                        file.takeIf { folder.isNotEmpty() && it.canonicalFile.parentFile == java.io.File(folder).canonicalFile }
                    }
                    else -> null
                }
                if (localFile != null) return@withContext BitmapFactory.decodeFile(localFile.absolutePath, options)
                val files = context.assets.list("wallpapers").orEmpty()
                val asset = "$id.thumb.jpg".takeIf { it in files } ?: "$id.jpg".takeIf { it in files }
                if (asset?.contains(".thumb.") == true) options.inSampleSize = 1
                asset?.let { context.assets.open("wallpapers/$it").use { input -> BitmapFactory.decodeStream(input, null, options) } }
            } catch (error: java.io.IOException) { android.util.Log.w("OpenPanel", "Wallpaper thumbnail unavailable", error); null }
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(wallpaperBrush(id))) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

@Composable
private fun WeatherSettings(preferences: JSONObject, connectivity: NativeConnectivityState, onAction: (String, String) -> Unit, onPreference: (String, Any?) -> Unit, managedTablet: JSONObject) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedPlace by remember { mutableStateOf<String?>(null) }
    val place = preferences.optJSONObject("weatherPlace")
    val country = LocalConfiguration.current.locales[0].country
    Row(Modifier.fillMaxWidth().background(SettingsGroup, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Show weather", modifier = Modifier.weight(1f), color = Color.White)
        Switch(thumbContent = {}, colors = settingsSwitchColors(), checked = preferences.optBoolean("weatherEnabled"), enabled = place != null && !managedTablet.has("weatherEnabled"), onCheckedChange = { onPreference("weatherEnabled", it) }, modifier = Modifier.semantics { contentDescription = "Show weather" })
    }
    Text(if (managedTablet.has("weatherPlace")) "PLACE · MANAGED" else "PLACE", fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = .78.sp, color = SettingsSecondary, modifier = Modifier.padding(top = 16.dp).clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString(if (managedTablet.has("weatherPlace")) "Place · Managed" else "Place"); heading() })
    place?.let { Text(listOf(it.optString("name"), it.optString("region"), it.optString("country")).filter(String::isNotBlank).joinToString(", "), color = Color.White) }
    Row(Modifier.fillMaxWidth().background(SettingsGroup, RoundedCornerShape(12.dp)).padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NativeSettingsTextField(query, { query = it.take(80) }, "City", "City or town", !managedTablet.has("weatherPlace"), Modifier.weight(1f), onDone = { if (query.isNotBlank() && !connectivity.scanning) { selectedPlace = null; onAction("city", query) } })
        TextButton(enabled = query.isNotBlank() && !connectivity.scanning && !managedTablet.has("weatherPlace"), onClick = { selectedPlace = null; onAction("city", query) }) { Text("Search") }
    }
    if (selectedPlace == null) connectivity.places.forEach { raw ->
        val result = remember(raw) { JSONObject(raw) }
        TextButton(enabled = !managedTablet.has("weatherPlace"), onClick = { onPreference("weatherPlace", result); if (place == null) onPreference("weatherEnabled", true); query = ""; selectedPlace = raw }, modifier = Modifier.fillMaxWidth()) {
            Text(listOf(result.optString("name"), result.optString("region"), result.optString("country")).filter(String::isNotBlank).joinToString(", "))
        }
    }
    Text("UNITS", fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = .78.sp, color = SettingsSecondary, modifier = Modifier.padding(top = 16.dp).clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString("Units"); heading() })
    Row(Modifier.widthIn(max = 240.dp).fillMaxWidth().background(SettingsGroup, RoundedCornerShape(10.dp)).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf("fahrenheit" to "°F", "celsius" to "°C").forEach { (value, title) ->
            FilterChip(border = null, modifier = Modifier.weight(1f).heightIn(min = 48.dp), colors = FilterChipDefaults.filterChipColors(selectedContainerColor = SettingsAccent, selectedLabelColor = Color.White), enabled = !managedTablet.has("weatherUnit"), selected = preferences.optString("weatherUnit", if (country == "US") "fahrenheit" else "celsius") == value, onClick = { onPreference("weatherUnit", value) }, label = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text(title) } })
        }
    }
}

@Composable
private fun settingsSwitchColors(television: Boolean = false) = SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = if (television) Color(0xFF1447E6) else Color(0xFF30D158),
    uncheckedThumbColor = Color(0xFFEEEEF0), uncheckedTrackColor = Color(0xFF343438), uncheckedBorderColor = Color.Transparent,
    disabledUncheckedBorderColor = Color.Transparent, disabledCheckedBorderColor = Color.Transparent, disabledUncheckedThumbColor = Color(0xFF909094), disabledUncheckedTrackColor = Color(0xFF343438),
)

/** D-pad focus ring for the TV settings buttons: a white 3 dp outline, as the old TV page drew it. */
internal fun Modifier.tvFocusRing(shape: androidx.compose.ui.graphics.Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(3.dp, Color.White, shape) else Modifier)
}

@Composable
private fun NativeTvWifiPassword(ssid: String, viewportHeight: Int, onCancel: () -> Unit, onJoin: (String) -> Unit) {
    var password by remember(ssid) { mutableStateOf("") }
    var visible by remember(ssid) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val bringIntoView = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(viewportHeight, focused) { if (focused) bringIntoView.bringIntoView() }
    val valid = password.length >= 8
    fun join() { if (valid) { keyboard?.hide(); onJoin(password); password = "" } }
    Row(Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(value = password, onValueChange = { password = it }, singleLine = true,
            cursorBrush = androidx.compose.ui.graphics.SolidColor(SettingsAccent),
            textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { join() }),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .onFocusChanged { focused = it.isFocused }.tvFocusRing(RoundedCornerShape(10.dp))
                .semantics { contentDescription = "Network password" },
            decorationBox = { field ->
                Row(Modifier.fillMaxWidth().background(Color(0xFF0A0A0A), RoundedCornerShape(10.dp))
                    .border(1.dp, Color(0xFF52525B), RoundedCornerShape(10.dp)).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (password.isEmpty()) Text("Network password", color = Color(0xFF71717A), fontSize = 16.sp)
                        field()
                    }
                    TextButton(onClick = { visible = !visible }, modifier = Modifier.tvFocusRing(RoundedCornerShape(8.dp))) {
                        Text(if (visible) "Hide" else "Show", color = SettingsSecondary, fontSize = 12.sp)
                    }
                }
            })
        Button(onClick = { join() }, enabled = valid, shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1447E6), disabledContainerColor = Color(0xFF1447E6).copy(alpha = .4f)),
            modifier = Modifier.tvFocusRing(RoundedCornerShape(10.dp))) { Text("Join") }
        OutlinedButton(onClick = { keyboard?.hide(); password = ""; onCancel() }, shape = RoundedCornerShape(10.dp),
            modifier = Modifier.tvFocusRing(RoundedCornerShape(10.dp))) { Text("Cancel", color = SettingsSecondary) }
    }
}
