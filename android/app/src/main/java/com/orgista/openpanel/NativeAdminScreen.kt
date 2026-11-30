package com.orgista.openpanel

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val AdminBackground = Color(0xFF17181B)
private val AdminRowBackground = Color(0xFF25272C)

@Composable
fun NativeAdminScreen(state: PanelState, repository: NativeAdminRepository, onClose: () -> Unit,
                      initialSection: String = "Apps", onSettings: (String) -> Unit = {}, onExitAdmin: () -> Unit = onClose) {
    val television = LocalTvCanvasApplied.current
    var section by rememberSaveable(initialSection) {
        mutableStateOf(if (television && initialSection in listOf("This Tablet", "Time Limits")) "General" else initialSection)
    }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<NativeAdminApp>>(emptyList()) }
    var device by remember { mutableStateOf(NativeAdminDevice()) }
    var content by remember { mutableStateOf(NativeAdminContent()) }
    var refresh by remember { mutableIntStateOf(0) }
    var diagnosticsOpen by rememberSaveable { mutableStateOf(false) }
    var kidEditor by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val artworkLoader = remember(context) { HomeArtworkLoader.create(context) }
    DisposableEffect(artworkLoader) { onDispose { artworkLoader.shutdown() } }
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val clockFormat = remember(configuration.locales.toLanguageTags(), android.text.format.DateFormat.is24HourFormat(context)) { android.text.format.DateFormat.getTimeFormat(context) }
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action(); refresh++ }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (denied: SecurityException) { error = "Enter Admin PIN again." }
            catch (failed: Exception) { error = "Could not save. Try again." }
            finally { busy = false }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run { repository.importPublication(uri) }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) run { repository.addPhoto(uri) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.values["openpanel.adminSettings.v1"], state.values["openpanel.appMode.v1"], refresh) {
        try { apps = repository.apps(state); device = repository.readDevice(); content = repository.content() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failed: Exception) { error = "Could not read device settings. Try again." }
    }
    BackHandler(onBack = onClose)
    val preferences = remember(state.values["openpanel.adminSettings.v1"], state.revision) {
        JSONObject(state.values["openpanel.adminSettings.v1"] ?: "{}").apply {
            listOf(repository.managedSection("tablet"), repository.managedSection("kiosk")).forEach { managed -> managed.keys().forEach { put(it, managed.get(it)) } }
        }
    }
    val localLimits = remember(state.values["openpanel.time-limits.v1"]) { JSONObject(state.values["openpanel.time-limits.v1"] ?: "{}") }
    val managedKiosk = remember(state.revision) { repository.managedSection("kiosk") }
    val managedLimits = remember(state.revision) { repository.managedSection("timeLimits") }
    val limits = remember(localLimits, managedLimits) { JSONObject(localLimits.toString()).apply { managedLimits.keys().forEach { put(it, managedLimits.get(it)) } } }
    val sections = listOf("This Tablet", "Apps", "Content", "Time Limits", "General", "Health")
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF0088FF), background = AdminBackground, surface = AdminRowBackground, onSurface = Color.White, onBackground = Color.White)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize().background(if (television) Color(0xFF171717) else AdminBackground).safeDrawingPadding().imePadding()) {
                val wide = !television && maxWidth >= 700.dp
                val sidebarWidth = 280.dp
                Row(Modifier.fillMaxSize()) {
                    if (wide) Column(Modifier.testTag("native-admin-sidebar").width(sidebarWidth).fillMaxHeight().background(Color.Black.copy(alpha = .14f)).padding(horizontal = 16.dp, vertical = 20.dp)) {
                        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 28.dp))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            (listOf("Wi-Fi", "Bluetooth", "Appearance", "Weather") + sections).forEach { label ->
                                val selected = section == label
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (selected) Color(0xFF0088FF).copy(alpha = .18f) else Color.Transparent)
                                    .clickable { if (label in sections) { section = label; error = null } else onSettings(nativeSettingsId(label)) }
                                    .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    AdminNavigationGlyph(label, if (selected) Color(0xFF0088FF) else Color.White)
                                    Text(label, color = if (selected) Color(0xFF0088FF) else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        TextButton(onClick = onExitAdmin, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AdminNavigationGlyph("Exit Admin", Color(0xFFB6BAC2))
                                Text("Exit Admin", color = Color(0xFFB6BAC2), fontSize = 17.sp)
                            }
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth().padding(start = if (wide) 32.dp else 16.dp, top = if (television) 14.dp else 28.dp, end = if (television) 16.dp else 20.dp, bottom = if (television) 14.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (television) "Admin Panel" else section, fontSize = if (television) 24.sp else 28.sp, fontWeight = if (television) FontWeight.Medium else FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                            IconButton(onClick = onClose, modifier = Modifier.size(if (television) 40.dp else 48.dp).semantics { contentDescription = "Close settings" }) {
                                Canvas(Modifier.size(24.dp)) {
                                    drawLine(Color(0xFFB6BAC2), Offset(5.dp.toPx(), 5.dp.toPx()), Offset(19.dp.toPx(), 19.dp.toPx()), 2.dp.toPx())
                                    drawLine(Color(0xFFB6BAC2), Offset(19.dp.toPx(), 5.dp.toPx()), Offset(5.dp.toPx(), 19.dp.toPx()), 2.dp.toPx())
                                }
                            }
                        }
                        if (television) {
                            HorizontalDivider(color = Color(0xFF262626))
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Apps", "Content", "General", "Health").forEach { label ->
                                    val selected = section == label
                                    val tint = if (selected) Color.White else Color(0xFFA3A3A3)
                                    Button(onClick = { section = label; error = null }, shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = if (selected) Color(0xFF1447E6) else Color(0xFF262626)),
                                        modifier = Modifier.tvFocusRing(RoundedCornerShape(8.dp)).semantics { this.selected = selected }) {
                                        AdminNavigationGlyph(if (label == "General") "This Tablet" else label, tint)
                                        Spacer(Modifier.width(8.dp))
                                        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = tint)
                                    }
                                }
                            }
                            HorizontalDivider(color = Color(0xFF262626))
                        }
                        if (!wide && !television) {
                            var menu by remember { mutableStateOf(false) }
                            Box(Modifier.padding(horizontal = 16.dp)) {
                                TextButton(onClick = { menu = true }) { Text("Sections") }
                                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                    NativeWindowBars()
                                    sections.forEach { label -> DropdownMenuItem(text = { Text(label) }, onClick = { section = label; menu = false }) }
                                    listOf("Wi-Fi", "Bluetooth", "Appearance", "Weather").forEach { label -> DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onSettings(nativeSettingsId(label)) }) }
                                    DropdownMenuItem(text = { Text("Exit Admin") }, onClick = { menu = false; onExitAdmin() })
                                }
                            }
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)) }
                        key(section) {
                            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("native-admin-list"), contentPadding = PaddingValues(start = if (wide) 32.dp else 16.dp, end = if (wide) 32.dp else 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val visibleSections = if (television && section == "General") listOf("This Tablet", "Time Limits", "General") else listOf(section)
                                for (contentSection in visibleSections) when (contentSection) {
                                    "This Tablet" -> {
                                        item { AdminTextSetting("Tablet name", preferences.optString("tabletName"), busy || repository.managedSection("tablet").has("tabletName")) { name -> run { withContext(Dispatchers.IO) { repository.setPreference("tabletName", name.trim().take(24)) } } } }
                                        item { AdminHeading("Icon") }
                                        item { AdminAvatarChoices(preferences.optString("tabletIcon", "rocket"), preferences.optString("tabletColor", "#597a96"), busy || repository.managedSection("tablet").has("tabletIcon")) { run { repository.setPreference("tabletIcon", it) } } }
                                        item { AdminHeading("Color") }
                                        item { AdminColorChoices(preferences.optString("tabletColor", "#597a96"), busy || repository.managedSection("tablet").has("tabletColor")) { run { repository.setPreference("tabletColor", it) } } }
                                        item { AdminHeading("Kid PIN") }
                                        item { AdminActionRow(if (state.values["openpanel.kid-pin.v1"] == null) "Set kid PIN" else "Change kid PIN", "Open", !busy) { kidEditor = false } }
                                        if (state.values["openpanel.kid-pin.v1"] != null) item { AdminActionRow("Remove kid PIN", "Remove", !busy) { kidEditor = true } }
                                        item { AdminHeading("Photos") }
                                        item { AdminActionRow("Add photo", "${device.photos.size}/12", !busy && device.photos.size < 12) { photoPicker.launch(arrayOf("image/*")) } }
                                        items(device.photos, key = { it }) { id -> AdminConfirmAction("Photo ${device.photos.indexOf(id) + 1}", "Remove", busy) { run { repository.removePhoto(id) } } }
                                    }
                                    "Apps" -> {
                                        item { AdminHeading("Allowed Applications") }
                                        if (apps.none { it.allowed }) item { AdminEmptyState("No allowed apps") }
                                        items(apps.filter { it.allowed }, key = { "allowed:${it.id}" }) { app -> AdminAppRow(app, busy) { run { repository.setAppVisible(app.id, false) } } }
                                        item { AdminHeading("Available Applications") }
                                        if (apps.none { !it.allowed }) item { AdminEmptyState("No additional apps") }
                                        items(apps.filter { !it.allowed }, key = { "available:${it.id}" }) { app -> AdminAppRow(app, busy) { run { repository.setAppVisible(app.id, true) } } }
                                    }
                                    "Content" -> {
                                        item { AdminHeading("Books & Audio") }
                                        item { AdminToggleRow("Show Books & Audio on Home" + if (managedKiosk.has("libraryEnabled")) " · Managed" else "", preferences.optBoolean("libraryEnabled"), busy || managedKiosk.has("libraryEnabled")) { run { repository.setPreference("libraryEnabled", it) } } }
                                        item { AdminLocalFiles(!busy) { importer.launch(arrayOf("application/epub+zip", "application/pdf", "application/audiobook+zip", "audio/mpeg", "audio/mp4", "audio/aac")) } }
                                        item { AdminHeading("Institutional catalogs" + if (repository.isManaged("catalogs")) " · Managed" else "") }
                                        if (!repository.isManaged("catalogs")) item { AdminAddSource("Catalog address", "Catalog name", busy, "Add OPDS") { url, title -> run { repository.addCatalog(url, title) } } }
                                        items(content.catalogs, key = { "catalog:${it.optString("id")}" }) { catalog ->
                                            AdminCatalogRow(catalog, repository.isManaged("catalogs"), busy) { run { repository.removeCatalog(catalog.getString("id")) } }
                                        }
                                        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { AdminHeading("Offline on this device (${content.publications.size})") }; TextButton(onClick = { refresh++ }, enabled = !busy) { AdminContentGlyph("refresh"); Spacer(Modifier.width(8.dp)); Text("Refresh") } } }
                                        if (content.publications.isEmpty()) item { AdminLibraryEmptyState() }
                                        items(content.publications, key = { "publication:${it.optString("id")}" }) { publication ->
                                            AdminPublicationRow(publication, busy, onOpen = { run { repository.openPublication(publication.getString("id")) } }, onRemove = { run { repository.removePublication(publication.getString("id")) } })
                                        }
                                        item { AdminHeading("YouTube Videos, Channels & Playlists") }
                                        item { AdminToggleRow("Same channel recommendations" + if (managedKiosk.has("allowSameChannelRecommendations")) " · Managed" else "", preferences.optBoolean("allowSameChannelRecommendations", true), busy || managedKiosk.has("allowSameChannelRecommendations")) { run { repository.setPreference("allowSameChannelRecommendations", it) } } }
                                        item {
                                            AdminRecommendations(preferences, busy, managedKiosk,
                                                onRecommend = { run { repository.setPreference("recommendAfter", it) } },
                                                onAutoplay = { run { repository.setPreference("autoplayNext", it) } },
                                                onClear = { run { repository.clearHistory() } })
                                        }
                                        item { AdminHeading("Links" + if (repository.isManaged("links")) " · Managed" else "") }
                                        if (!repository.isManaged("links")) item { AdminAddSource("Link URL", "Link title", busy) { url, title -> run { repository.addLink(url, title) } } }
                                        items(content.links, key = { "link:${it.first}" }) { link ->
                                            if (repository.isManaged("links")) AdminValueRow(link.second, "Managed")
                                            else AdminConfirmAction(link.second, "Remove", busy) { run { repository.removeLink(link.first) } }
                                        }
                                        val sources = NativeAdminContentPolicy.sources(JSONArray(state.values["openpanel.youtube.v2"] ?: "[]"), if (repository.isManaged("youtubeChannels")) content.channels else null)
                                        if (repository.isManaged("youtubeChannels")) item { Text("Channels · Managed", color = Color(0xFFB6BAC2), modifier = Modifier.padding(16.dp)) }
                                        item { AdminChannelVerification(repository, busy || repository.isManaged("youtubeChannels"), sources, artworkLoader) { channel -> run { repository.addYouTube(channel.getString("sourceUrl"), channel.getString("title"), channel.optString("thumbnailUrl").takeIf { it.isNotBlank() && it != "null" }) } } }
                                        item { AdminAddSource("YouTube URL", "Title (optional)", busy || repository.isManaged("youtubeChannels"), voiceUrl = true) { url, title -> run { withContext(Dispatchers.IO) { repository.addYouTube(url, title) } } } }
                                        item { AdminHeading("Allowed YouTube Sources (${sources.length()})") }
                                        if (sources.length() == 0) item { Text("No approved sources", color = Color(0xFF9D9DA0), textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
                                        val rewards = JSONObject(state.values["openpanel.video-rewards.v1"] ?: "{}")
                                        items(sources.length(), key = { "youtube:${sources.getJSONObject(it).getString("id")}" }) { index ->
                                            val source = sources.getJSONObject(index)
                                            val id = source.getString("id")
                                            AdminYouTubeSource(source, rewards.optInt(id), busy, artworkLoader,
                                                onRemove = { run { repository.removeYouTube(id) } },
                                                onReward = { run { repository.setVideoReward(id, it) } })
                                        }
                                        val quizzesManaged = repository.isManaged("quizzes")
                                        item { AdminHeading(if (quizzesManaged) "Quizzes · Managed" else "Quizzes") }
                                        item(key = "quiz-editor") {
                                            NativeQuizEditor(repository.quizzes(state), quizzesManaged, busy,
                                                onSave = { editing, original, set -> repository.saveQuiz(editing, original, set) },
                                                onRemove = { index, set -> repository.removeQuiz(index, set) })
                                        }
                                    }
                                    "Time Limits" -> {
                                        item { AdminHeading("Daily limit") }
                                        item {
                                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AdminRowBackground)) {
                                                listOf("weekdayMinutes" to "Weekdays", "weekendMinutes" to "Weekends").forEach { (field, label) ->
                                                    val current = limits.optInt(field)
                                                    AdminPickerRow(label, current.toString(), nativeBudgetOptions(current), busy || managedLimits.has(field)) { run { repository.setLimit(field, it.toInt()) } }
                                                    AdminGroupDivider()
                                                }
                                                if (repository.quizzes(state).isNotEmpty()) {
                                                    AdminPickerRow("Quiz break every", limits.optInt("quizBreakMinutes").toString(), listOf(0, 20, 30, 45, 60).map { NativePickerOption(it.toString(), if (it == 0) "Off" else nativeDuration(it)) }, busy || managedLimits.has("quizBreakMinutes")) { run { repository.setLimit("quizBreakMinutes", it.toInt()) } }
                                                    AdminGroupDivider()
                                                }
                                                AdminValueRow("Used today", nativeDuration((JSONObject(state.values["openpanel.time-usage.v1"] ?: "{}").optLong("usedMs") / 60000).toInt()))
                                                AdminGroupDivider()
                                                val earned = JSONObject(state.values["openpanel.earned-time.v1"] ?: "{}").optInt("minutes")
                                                var removeEarned by remember { mutableStateOf(false) }
                                                AdminValueRow("Earned today", nativeDuration(minOf(earned, limits.optInt("earnedCapMinutes", 60)))) {
                                                    if (earned > 0) TextButton(enabled = !busy, onClick = { if (removeEarned) { removeEarned = false; run { repository.removeEarned() } } else removeEarned = true }) { Text(if (removeEarned) "Confirm remove" else "Remove") }
                                                }
                                                if (removeEarned) TextButton(onClick = { removeEarned = false }) { Text("Cancel") }
                                                AdminGroupDivider()
                                                val cap = limits.optInt("earnedCapMinutes", 60)
                                                AdminPickerRow("Daily earned cap", cap.toString(), (listOf(0,15,30,45,60,75,90,105,120) + listOfNotNull(cap.takeIf { it in 0..120 })).distinct().sorted().map { NativePickerOption(it.toString(), if (it == 0) "None" else nativeDuration(it)) }, busy || managedLimits.has("earnedCapMinutes")) { run { repository.setLimit("earnedCapMinutes", it.toInt()) } }
                                            }
                                        }
                                        item { AdminHeading("Downtime") }
                                        item {
                                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AdminRowBackground)) {
                                                AdminToggleRow("Downtime", limits.optBoolean("downtimeEnabled"), busy || managedLimits.has("downtimeEnabled")) { run { repository.setLimit("downtimeEnabled", it) } }
                                                if (limits.optBoolean("downtimeEnabled")) listOf("start" to "From", "end" to "Until").forEach { (field, label) ->
                                                    AdminGroupDivider()
                                                    val current = limits.optString(field, if (field == "start") "20:00" else "07:00")
                                                    AdminPickerRow(label, current, nativeTimeOptions(current, clockFormat), busy || managedLimits.has(field), pickerLabel = if (field == "start") "Downtime start" else "Downtime end") { run { repository.setLimit(field, it) } }
                                                }
                                            }
                                        }
                                    }

                                    "General" -> {
                                        if (!device.managed) item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { run { repository.openSystemSettings() } }, enabled = !busy) { Text("Full system settings") } } }
                                        item { AdminHeading("Screen Saver") }
                                        item { AdminNumberRow("Start after", "Screen saver minutes", preferences.optInt("inactivityTimeoutMinutes", 8), 1..60, "minutes", busy || managedKiosk.has("inactivityTimeoutMinutes")) { run { repository.setPreference("inactivityTimeoutMinutes", it) } } }
                                        item { AdminHeading("Volume Limit") }
                                        item { AdminToggleRow("Maximum volume", device.volumeEnabled, busy || managedKiosk.has("volumeLimitPercent")) { run { repository.setVolume(it, device.volumePercent) } } }
                                        if (device.volumeEnabled) item { AdminVolumeControls(device.volumePercent, busy || managedKiosk.has("volumeLimitPercent"), { run { repository.setVolume(true, it) } }, { run { repository.testVolume() } }) }
                                        item { AdminActionRow("Export settings", "Export", !busy) { run { repository.exportSettings() } } }
                                        item { AdminHeading("Notification Sound") }
                                        items(NotificationSounds.TONES.toList(), key = { "tone:${it.id}" }) { tone ->
                                            val allowed = !busy && !repository.isManaged("notificationSound") && device.permissions.any { it.key == "write" && it.granted }
                                            AdminActionRow(tone.title, if (!allowed) "Not allowed" else if (device.notificationSound == tone.id) "Selected" else "Use", allowed) { run { repository.setNotificationSound(tone.id) } }
                                        }
                                        if (!LandscapeOrientationLock.isFireDevice(android.os.Build.MANUFACTURER, android.os.Build.BRAND)) item { AdminPickerRow("Management mode", state.values["openpanel.appMode.v1"] ?: "companion", listOf(NativePickerOption("standalone", "Standalone"), NativePickerOption("companion", "Companion (ArborXR)")), busy || device.managed) { run { repository.setMode(it) } } }
                                        if (state.values["openpanel.appMode.v1"] == "standalone") {
                                            item { AdminActionRow("Kiosk Lock", "Refresh status", !busy) { refresh++ } }
                                            item { AdminActionRow(if (device.kiosk) "Unlock kiosk" else "Lock device into kiosk", if (device.managed) "Managed by ArborXR" else "Change", !busy && !device.managed) { run { repository.setKiosk(!device.kiosk) } } }
                                            if (device.owner && !device.managed && !LandscapeOrientationLock.isFireDevice(android.os.Build.MANUFACTURER, android.os.Build.BRAND)) item { AdminConfirmAction("Remove Device Owner", "Remove", busy) { run { repository.clearDeviceOwner() } } }
                                        }
                                        item { AdminHeading("Permissions & device access") }
                                        items(device.permissions, key = { it.key }) { permission -> AdminActionRow(permission.title, if (permission.granted) "Granted" else if (device.managed) "Managed by ArborXR" else "Grant", !busy && !device.managed && !permission.granted) { run { repository.grant(permission.key) } } }
                                        item { AdminHeading("Admin Access") }
                                        item { AdminConfirmAction("Reset Admin setup…", "Reset Admin setup", busy) { run { withContext(Dispatchers.IO) { repository.resetAdmin() }; onClose() } } }
                                    }
                                    "Health" -> {
                                        val entries = JSONArray(state.values["openpanel.diagnostics.v1"] ?: "[]")
                                        item { AdminActionRow("Diagnostics", "${entries.length()} entries", !busy) { diagnosticsOpen = !diagnosticsOpen } }
                                        if (diagnosticsOpen) {
                                            item { AdminActionRow("Diagnostics", "Refresh", !busy) { refresh++ } }
                                            item { AdminConfirmAction("Clear diagnostics", "Clear", busy) { run { repository.clearDiagnostics() } } }
                                            if (entries.length() == 0) item { AdminValueRow("No diagnostics recorded", "") }
                                            items(entries.length(), key = { "diagnostic:$it" }) { index -> entries.optJSONObject(entries.length() - index - 1)?.let { AdminDiagnosticEntry(it) } }
                                        }
                                        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { AdminHeading("Device Health") }; TextButton(onClick = { refresh++ }, enabled = !busy) { Text("Refresh") } } }
                                        item { Text(device.description, color = Color(0xFFB6BAC2), modifier = Modifier.padding(horizontal = 16.dp)) }
                                        item { AdminUsageBar("RAM in use", device.ramUsed, device.ramTotal) }
                                        item { AdminUsageBar("Storage in use", device.storageUsed, device.storageTotal) }
                                        item { AdminToggleRow("Block app notifications", preferences.optBoolean("manageNotifications", true), busy || managedKiosk.has("manageNotifications")) { run { repository.setNotifications(it) } } }
                                        if (!device.owner) item { Text("App management unavailable", color = Color(0xFFB6BAC2), modifier = Modifier.padding(16.dp)) }
                                        if (device.owner) {
                                            item { Row {
                                                TextButton(onClick = { run { repository.optimizeApps(preferences.optBoolean("manageNotifications", true)) } }, enabled = !busy) { Text("Optimize now") }
                                                TextButton(onClick = { run { repository.restoreApps() } }, enabled = !busy && device.optionalApps.any { it.optBoolean("hidden") }) { Text("Restore apps") }
                                            } }
                                        }
                                        item { AdminHeading("Detected optional apps · ${device.optionalApps.count { it.optBoolean("hidden") }} hidden") }
                                        val optionalApps = device.optionalApps.filter { !it.optBoolean("isSystem") || it.optBoolean("hidden") || it.optBoolean("canUninstall") || device.owner }
                                        if (optionalApps.isEmpty()) item { AdminEmptyState("No optional apps") }
                                        items(optionalApps, key = { it.optString("packageName") }) { app ->
                                            if (!device.owner) AdminValueRow(app.optString("label"), if (device.managed) "Managed by ArborXR" else when (app.optString("status")) { "hidden" -> "Hidden by policy"; "disabled-externally" -> "Disabled outside OpenPanel"; else -> "Active" })
                                            else AdminConfirmAction(app.optString("label"), if (app.optBoolean("hidden")) "Restore" else "Hide", busy) { run { repository.setOptionalApp(app.getString("packageName"), !app.optBoolean("hidden")) } }
                                            if (app.optBoolean("canUninstall")) AdminConfirmAction("Uninstall ${app.optString("label")}", "Uninstall", busy) { run { repository.uninstallOptionalApp(app.getString("packageName")) } }
                                        }
                                        item { AdminHeading("DNS & Telemetry") }
                                        item { AdminValueRow(if (device.privacy.optBoolean("filterActive")) "DNS filtering is active" else "DNS filtering is not active", if (device.privacy.optBoolean("installed")) "personalDNSfilter ${device.privacy.optString("versionName")}" else "Not installed") }
                                        item { AdminValueRow("Filter VPN", if (device.privacy.optBoolean("filterActive")) "Connected" else if (device.privacy.optBoolean("vpnActive")) "Another VPN active" else "Disconnected") }
                                        item { AdminValueRow("Private DNS", when (device.privacy.optString("privateDnsMode")) { "hostname" -> "Provider: ${device.privacy.optString("privateDnsHost")}"; "opportunistic" -> "Automatic encrypted DNS"; "off" -> "Off"; else -> "Unavailable" }) }
                                        item { AdminValueRow("Always-on", if (device.privacy.optBoolean("alwaysOn")) if (device.privacy.optBoolean("lockdown")) "On + lockdown" else "On" else if (!device.privacy.optBoolean("alwaysOnKnown", true)) "Managed" else "Off") }
                                        if (device.owner && device.privacy.optBoolean("installed")) item { AdminToggleRow("Always-on", device.privacy.optBoolean("alwaysOn"), busy) { run { repository.setDnsFilterAlwaysOn(it) } } }
                                        item { AdminActionRow("Refresh network status", "Refresh", !busy) { refresh++ } }
                                        item { AdminActionRow("VPN settings", if (device.managed) "Managed by ArborXR" else "Open", !busy && !device.managed) { run { repository.openNetworkSettings(Settings.ACTION_VPN_SETTINGS) } } }
                                        item { AdminActionRow("Private DNS settings", if (device.managed) "Managed by ArborXR" else "Open", !busy && !device.managed) { run { repository.openNetworkSettings(Settings.ACTION_WIRELESS_SETTINGS) } } }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            kidEditor?.let { remove ->
                androidx.compose.ui.window.Dialog(onDismissRequest = { kidEditor = null }) {
                    NativeWindowBars()
                    Surface(shape = RoundedCornerShape(20.dp), color = AdminBackground) {
                        NativeKidPinEditor(remove = remove, onSave = { value -> repository.setKidPin(value); kidEditor = null; refresh++ }, onCancel = { kidEditor = null })
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminDiagnosticEntry(entry: JSONObject) {
    var expanded by rememberSaveable(entry.optString("id")) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(10.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(entry.optString("level"), color = Color(0xFFB6BAC2))
            Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.optLong("timestamp"))), color = Color(0xFFB6BAC2))
        }
        Text(entry.optString("message"))
        if (entry.optString("details").isNotEmpty()) {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide details" else "Details") }
            if (expanded) Text(entry.getString("details"), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
    }
}

@Composable
private fun AdminAvatarChoices(selected: String, color: String, disabled: Boolean, onSelect: (String) -> Unit) {
    BoxWithConstraints {
        val columns = (maxWidth / 52.dp).toInt().coerceIn(1, 8)
        Column(Modifier.semantics { contentDescription = "Tablet icon" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NativeAdminContentPolicy.tabletIcons.chunked(columns).forEach { icons ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    icons.forEach { icon ->
                        Box(Modifier.size(52.dp).border(if (selected == icon) 2.dp else 0.dp, if (selected == icon) Color.White else Color.Transparent, CircleShape)
                            .selectable(selected == icon, enabled = !disabled, onClick = { onSelect(icon) }).semantics { contentDescription = icon }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(44.dp).background(Color(android.graphics.Color.parseColor(color)), CircleShape), contentAlignment = Alignment.Center) { HomeSymbol(icon, Modifier.size(28.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminColorChoices(selected: String, disabled: Boolean, onSelect: (String) -> Unit) {
    val names = listOf("Blue", "Green", "Purple", "Rose", "Clay", "Olive", "Slate", "Gray")
    BoxWithConstraints {
        val columns = (maxWidth / 52.dp).toInt().coerceIn(1, 8)
        Column(Modifier.semantics { contentDescription = "Tablet color" }) {
            NativeAdminContentPolicy.tabletColors.withIndex().toList().chunked(columns).forEach { colors ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    colors.forEach { (index, color) ->
                        Box(Modifier.size(52.dp).border(if (selected == color) 2.dp else 0.dp, if (selected == color) Color.White else Color.Transparent, CircleShape)
                            .selectable(selected == color, enabled = !disabled, onClick = { onSelect(color) }).semantics { contentDescription = names[index] }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(44.dp).background(Color(android.graphics.Color.parseColor(color)), CircleShape))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminNumberField(label: String, value: Int, range: IntRange, disabled: Boolean, onSave: (Int) -> Unit) {
    var draft by rememberSaveable(value) { mutableStateOf(value.toString()) }
    fun commit() {
        val next = (draft.toIntOrNull() ?: value).coerceIn(range)
        draft = next.toString()
        if (next != value) onSave(next)
    }
    OutlinedTextField(draft, onValueChange = { draft = it.filter(Char::isDigit).take(range.last.toString().length) }, singleLine = true, enabled = !disabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { commit() }),
        modifier = Modifier.width(80.dp).onFocusChanged { if (!it.isFocused) commit() }.semantics { contentDescription = label })
}

@Composable
private fun AdminNumberRow(title: String, label: String, value: Int, range: IntRange, unit: String, disabled: Boolean, onSave: (Int) -> Unit) {
    AdminValueRow(title, "") {
        AdminNumberField(label, value, range, disabled, onSave)
        Text(unit, color = Color(0xFFB6BAC2))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminVolumeControls(percent: Int, disabled: Boolean, onSave: (Int) -> Unit, onTest: () -> Unit) {
    var value by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Slider(value, onValueChange = { value = it }, valueRange = 1f..100f, enabled = !disabled,
                onValueChangeFinished = { onSave(value.toInt()) }, modifier = Modifier.weight(1f).semantics { contentDescription = "Volume limit percentage" },
                thumb = { Box(Modifier.size(22.dp).background(if (disabled) Color(0xFF9D9DA0) else Color.White, CircleShape)) },
                track = { slider -> Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                    drawLine(Color(0xFF444449), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height)
                    drawLine(if (disabled) Color(0xFF77777A) else Color(0xFF0088FF), Offset(0f, size.height / 2), Offset(size.width * slider.value / 100f, size.height / 2), size.height)
                } })
            AdminNumberField("Volume limit in percent", value.toInt(), 1..100, disabled) { value = it.toFloat(); onSave(it) }
            Text("%", color = Color(0xFFB6BAC2))
        }
        TextButton(onClick = onTest, enabled = !disabled) { Text("Play test sound") }
    }
}

@Composable
private fun AdminUsageBar(title: String, used: Long, total: Long) {
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(10.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title)
        Text("${nativeBytes(used)} of ${nativeBytes(total)}", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        LinearProgressIndicator(progress = { if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).semantics { contentDescription = title }, trackColor = AdminBackground, gapSize = 0.dp, drawStopIndicator = {})
    }
}

private fun nativeBytes(bytes: Long) = String.format(java.util.Locale.getDefault(), "%.1f GB", bytes / 1_073_741_824.0)

@Composable
private fun AdminEmptyState(title: String) {
    val grouped = title in setOf("No allowed apps", "No additional apps")
    Box(Modifier.fillMaxWidth().heightIn(min = if (grouped) 72.dp else 88.dp).background(if (grouped) AdminRowBackground else Color.Transparent, RoundedCornerShape(10.dp)).border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(24.dp), contentAlignment = Alignment.Center) {
        Text(title, color = Color(0xFFB6BAC2))
    }
}

@Composable
private fun AdminHeading(title: String) {
    Text(title.uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = .78.sp, color = Color(0xFF9D9DA0), modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 2.dp).clearAndSetSemantics { text = AnnotatedString(title); heading() })
}

@Composable
private fun AdminGroupDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = .1f))
}

@Composable
private fun AdminValueRow(title: String, value: String, icon: android.graphics.Bitmap? = null, content: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        icon?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(40.dp)) }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.widthIn(max = 280.dp))
        content()
    }
}

@Composable
private fun AdminToggleRow(title: String, checked: Boolean, disabled: Boolean, onChange: (Boolean) -> Unit) {
    AdminValueRow(title, "") { Switch(checked, thumbContent = {}, onCheckedChange = onChange, enabled = !disabled, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF2FD151), uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFF3A3C42), uncheckedBorderColor = Color.Transparent, disabledUncheckedBorderColor = Color.Transparent, disabledCheckedBorderColor = Color.Transparent, disabledUncheckedThumbColor = Color(0xFF909094), disabledUncheckedTrackColor = Color(0xFF343438)), modifier = Modifier.semantics { contentDescription = title }) }
}

@Composable
private fun AdminPickerRow(title: String, value: String, options: List<NativePickerOption>, disabled: Boolean, pickerLabel: String = title, onChange: (String) -> Unit) {
    AdminValueRow(title, "") { NativeValuePicker(pickerLabel, value, options, enabled = !disabled, onChange) }
}

@Composable
private fun AdminActionRow(title: String, action: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val accent = title in setOf("Set kid PIN", "Change kid PIN", "Add photo", "Export settings")
        Text(title, Modifier.weight(1f), color = if (accent && enabled) MaterialTheme.colorScheme.primary else Color.White, style = MaterialTheme.typography.bodyLarge)
        if (!(accent && action in setOf("Open", "Export"))) Text(action, color = if (enabled && !action.contains('/')) MaterialTheme.colorScheme.primary else Color(0xFFB6BAC2), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AdminConfirmAction(title: String, action: String, disabled: Boolean, onConfirm: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    AdminActionRow(title, if (confirm) action else "${action}…", !disabled) { if (confirm) { confirm = false; onConfirm() } else confirm = true }
    if (confirm) TextButton(onClick = { confirm = false }) { Text("Cancel") }
}

@Composable
private fun AdminAppRow(app: NativeAdminApp, busy: Boolean, onChange: () -> Unit) {
    var confirm by remember(app.id, app.allowed) { mutableStateOf(false) }
    Column {
        AdminValueRow(app.title, if (app.managed) "Managed" else "", icon = app.icon) {
            if (!app.managed) TextButton(enabled = !busy, onClick = {
                if (app.allowed && !confirm) confirm = true else { confirm = false; onChange() }
            }) { Text(if (app.allowed) "Hide" else "Show", maxLines = 1, softWrap = false) }
        }
        if (confirm) TextButton(onClick = { confirm = false }) { Text("Cancel") }
    }
}

@Composable
private fun AdminTextSetting(label: String, value: String, disabled: Boolean, onSave: (String) -> Unit) {
    var draft by rememberSaveable(value) { mutableStateOf(value) }
    fun commit() { if (draft != value) onSave(draft) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Name", Modifier.weight(1f))
        NativeSettingsTextField(draft, { draft = it.take(24) }, label, "", !disabled,
            Modifier.weight(1.5f).onFocusChanged { if (!it.isFocused) commit() }, onDone = ::commit)
    }
}

private fun nativeDuration(minutes: Int) = if (minutes < 60) "$minutes min" else "${minutes / 60} h" + if (minutes % 60 > 0) " ${minutes % 60} min" else ""
private fun nativeBudgetOptions(current: Int) = (listOf(0) + (1..24).map { it * 15 } + listOfNotNull(current.takeIf { it > 0 })).distinct().sorted().map { NativePickerOption(it.toString(), if (it == 0) "Off" else nativeDuration(it)) }
private fun nativeTimeOptions(current: String, format: java.text.DateFormat) = ((0..95).map { "%02d:%02d".format(java.util.Locale.ROOT, it / 4, (it % 4) * 15) } + current).distinct().sorted().map { value ->
    val (hour, minute) = value.split(":").map(String::toInt)
    val time = java.util.Calendar.getInstance().apply { set(2000, 0, 1, hour, minute, 0) }
    NativePickerOption(value, format.format(time.time))
}


@Composable
private fun AdminAddSource(urlLabel: String, titleLabel: String, disabled: Boolean, action: String = "Add", voiceUrl: Boolean = false, onAdd: (String, String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun submit() {
        if (disabled) return
        message = when {
            url.isBlank() -> if (action == "Add OPDS") "Enter an OPDS catalog URL." else "Enter a URL."
            action == "Add OPDS" && !url.trim().startsWith("https://", ignoreCase = true) -> "HTTPS is required."
            voiceUrl && NativeAdminContentPolicy.youtube(url, title) == null -> "Use a YouTube video, playlist, or channel URL."
            else -> null
        }
        keyboard?.hide()
        if (message == null) onAdd(url, title)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if (response.resultCode == android.app.Activity.RESULT_OK) response.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { url = it; message = null }
    }
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(12.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (voiceUrl) {
            Text("Add a YouTube video", fontWeight = FontWeight.Medium)
            Text(urlLabel, color = Color(0xFFB6BAC2), fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NativeSettingsTextField(url, { url = it.take(2048); message = null }, urlLabel, "youtube.com video, playlist, or channel URL", !disabled, Modifier.weight(1f), uri = true, onDone = ::submit)
                TextButton(onClick = {
                    try { voice.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say the YouTube URL")) }
                    catch (failed: android.content.ActivityNotFoundException) { message = "Voice input unavailable" }
                }, enabled = !disabled, modifier = Modifier.size(48.dp).background(Color(0xFF343438), RoundedCornerShape(10.dp)).semantics { text = AnnotatedString("Enter URL by voice"); contentDescription = "Enter URL by voice" }) { AdminMicrophone() }
            }
            Text(titleLabel, color = Color(0xFFB6BAC2), fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NativeSettingsTextField(title, { title = it.take(120) }, titleLabel, "Shown on the tile", !disabled, Modifier.weight(1f), onDone = ::submit)
                TextButton(onClick = ::submit, enabled = !disabled) { AdminPlus(); Spacer(Modifier.width(8.dp)); Text(action) }
            }
        } else {
            BoxWithConstraints {
                val titleHint = if (action == "Add OPDS") "Name (optional)" else "Name shown on Home"
                val urlHint = if (action == "Add OPDS") "https://library.example.org/opds" else "https://example.org"
                if (maxWidth >= 600.dp) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NativeSettingsTextField(title, { title = it.take(120) }, titleLabel, titleHint, !disabled, Modifier.weight(.8f))
                    NativeSettingsTextField(url, { url = it.take(2048); message = null }, urlLabel, urlHint, !disabled, Modifier.weight(1.2f), uri = true, onDone = ::submit)
                    TextButton(onClick = ::submit, enabled = !disabled) { AdminPlus(); Spacer(Modifier.width(8.dp)); Text(action) }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NativeSettingsTextField(title, { title = it.take(120) }, titleLabel, titleHint, !disabled, Modifier.fillMaxWidth())
                    NativeSettingsTextField(url, { url = it.take(2048); message = null }, urlLabel, urlHint, !disabled, Modifier.fillMaxWidth(), uri = true, onDone = ::submit)
                    TextButton(onClick = ::submit, enabled = !disabled) { AdminPlus(); Spacer(Modifier.width(8.dp)); Text(action) }
                }
            }
        }
        val httpsWarning = action == "Add OPDS" && url.isNotBlank() && !url.trim().startsWith("https://", ignoreCase = true)
        if (httpsWarning || message != null) Text(if (httpsWarning) "HTTPS is required." else message.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
    }
}

@Composable
fun NativeSettingsTextField(value: String, onChange: (String) -> Unit, label: String, placeholder: String, enabled: Boolean, modifier: Modifier = Modifier, uri: Boolean = false, backgroundColor: Color = AdminBackground, onDone: () -> Unit = {}) {
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val foreground = if (enabled) Color.White else Color(0xFF9D9DA0)
    BasicTextField(value, onValueChange = onChange, enabled = enabled, singleLine = true, interactionSource = interactions,
        textStyle = androidx.compose.ui.text.TextStyle(color = foreground, fontSize = 17.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF0088FF)),
        keyboardOptions = KeyboardOptions(keyboardType = if (uri) KeyboardType.Uri else KeyboardType.Text, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }), modifier = modifier.height(48.dp).semantics { contentDescription = label },
        decorationBox = { input ->
            Box(Modifier.fillMaxSize().background(backgroundColor, RoundedCornerShape(10.dp)).border(1.dp, if (focused) Color(0xFF0088FF) else Color(0xFF555558), RoundedCornerShape(10.dp)).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, color = Color(0xFF9D9DA0), fontSize = 17.sp, maxLines = 1)
                input()
            }
        })
}

private fun nativeSettingsId(label: String) = when (label) { "Wi-Fi" -> "wifi"; else -> label.lowercase() }


@Composable
private fun AdminNavigationGlyph(label: String, tint: Color) {
    Box(Modifier.size(30.dp).background(Color.White.copy(alpha = .08f), RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            val u = size.width / 20
            val stroke = Stroke(1.7f * u)
            when (label) {
                "Wi-Fi" -> {
                    listOf(18f, 12f, 6f).forEach { diameter ->
                        drawArc(tint, 225f, 90f, false, Offset((20-diameter)/2*u, (17-diameter/2)*u), androidx.compose.ui.geometry.Size(diameter*u,diameter*u), style = stroke)
                    }
                    drawCircle(tint, 1.2f*u, Offset(10*u,17*u))
                }
                "Exit Admin" -> drawPath(Path().apply { moveTo(8*u,3*u); lineTo(3*u,3*u); lineTo(3*u,17*u); lineTo(8*u,17*u); moveTo(8*u,10*u); lineTo(18*u,10*u); moveTo(14*u,6*u); lineTo(18*u,10*u); lineTo(14*u,14*u) }, tint, style = stroke)
                "Bluetooth" -> drawPath(Path().apply { moveTo(10*u,1*u); lineTo(16*u,6*u); lineTo(4*u,15*u); moveTo(10*u,19*u); lineTo(16*u,14*u); lineTo(4*u,5*u); moveTo(10*u,1*u); lineTo(10*u,19*u) }, tint, style = stroke)
                "Time Limits" -> { drawCircle(tint, 8*u, style = stroke); drawLine(tint, Offset(10*u,5*u),Offset(10*u,10*u),stroke.width); drawLine(tint,Offset(10*u,10*u),Offset(14*u,12*u),stroke.width) }
                "Apps" -> repeat(4) { i -> drawRoundRect(tint, Offset((3+i%2*8)*u,(3+i/2*8)*u), androidx.compose.ui.geometry.Size(6*u,6*u), androidx.compose.ui.geometry.CornerRadius(u), style = stroke) }
                "This Tablet" -> { drawRoundRect(tint,Offset(4*u,u),androidx.compose.ui.geometry.Size(12*u,18*u),androidx.compose.ui.geometry.CornerRadius(u),style=stroke); drawCircle(tint,u,Offset(10*u,16*u)) }
                "Content" -> repeat(3) { i -> drawLine(tint,Offset((4+i*5)*u,3*u),Offset((4+i*5)*u,17*u),stroke.width) }
                "Appearance" -> { drawCircle(tint,8*u,style=stroke); listOf(5f to 8f,8f to 4f,13f to 5f,16f to 9f).forEach { (x,y) -> drawCircle(tint,u,Offset(x*u,y*u)) }; drawCircle(tint,2*u,Offset(11*u,14*u),style=stroke) }
                "Weather" -> { drawCircle(tint,4*u,Offset(6*u,6*u),style=stroke); drawPath(Path().apply { moveTo(5*u,16*u); cubicTo(0f,16*u,1*u,10*u,6*u,11*u); cubicTo(8*u,5*u,17*u,8*u,16*u,12*u); cubicTo(21*u,13*u,18*u,18*u,15*u,17*u); lineTo(5*u,17*u) },tint,style=stroke) }
                "Health" -> drawPath(Path().apply { moveTo(10*u,17*u); cubicTo(-4*u,8*u,5*u,-2*u,10*u,5*u); cubicTo(15*u,-2*u,24*u,8*u,10*u,17*u) },tint,style=stroke)
                "General" -> { drawCircle(tint,5*u,style=stroke); drawCircle(tint,2*u,style=stroke); repeat(8) { i -> val a=i*Math.PI/4; drawLine(tint,Offset((10+5*kotlin.math.cos(a)).toFloat()*u,(10+5*kotlin.math.sin(a)).toFloat()*u),Offset((10+9*kotlin.math.cos(a)).toFloat()*u,(10+9*kotlin.math.sin(a)).toFloat()*u),stroke.width) } }
                else -> drawCircle(tint,7*u,style=stroke)
            }
        }
    }
}


@Composable
private fun AdminChannelVerification(repository: NativeAdminRepository, disabled: Boolean, sources: JSONArray, loader: coil3.ImageLoader, onAdd: (JSONObject) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var pending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if (response.resultCode == android.app.Activity.RESULT_OK) response.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { input = it; result = null }
    }
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(12.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Add a YouTube channel", fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NativeSettingsTextField(input, { input = it.take(160); result = null }, "Channel name or @handle", "Channel or @handle", !disabled && !pending, Modifier.weight(1f))
            TextButton(onClick = {
                try { voice.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say the exact YouTube channel name or handle")) }
                catch (failed: android.content.ActivityNotFoundException) { message = "Voice input unavailable" }
            }, enabled = !disabled && !pending, modifier = Modifier.size(48.dp).background(Color(0xFF343438), RoundedCornerShape(10.dp)).semantics { contentDescription = "Voice input" }) { AdminMicrophone() }
            TextButton(onClick = {
                if (input.trim().length < 2) { message = "Enter a channel name or @handle."; return@TextButton }
                pending = true; message = null; result = null
                scope.launch {
                    try { result = repository.verifyChannel(input) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failed: Exception) { message = "Could not verify that channel. Check the handle and connection." }
                    finally { pending = false }
                }
            }, enabled = !disabled && !pending) { Text(if (pending) "Verifying…" else "Verify channel") }
        }
        result?.let { channel ->
            val added = (0 until sources.length()).any { sources.getJSONObject(it).optString("sourceLabel") == channel.optString("sourceId") }
            Row(Modifier.fillMaxWidth().background(AdminBackground, RoundedCornerShape(10.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                channel.optString("thumbnailUrl").takeUnless { it.isBlank() || it == "null" }?.let { thumbnail ->
                    coil3.compose.AsyncImage(model = thumbnail, imageLoader = loader, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.size(80.dp).clip(RoundedCornerShape(8.dp)))
                }
                Column(Modifier.weight(1f)) {
                    Text("Verified exact channel", color = Color(0xFF91D9A9), fontSize = 12.sp)
                    Text(channel.optString("title"), fontWeight = FontWeight.Medium)
                    Text(channel.optString("sourceUrl"), color = Color(0xFF9D9DA0), fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                TextButton(onClick = { onAdd(channel) }, enabled = !disabled && !added) { Text(if (added) "Added" else "Add") }
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun AdminLocalFiles(enabled: Boolean, onImport: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            AdminHeading("Local files")
            Text("EPUB, PDF, audiobook, MP3, AAC", color = Color(0xFF9D9DA0), fontSize = 14.sp, modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 12.dp))
        }
        TextButton(onClick = onImport, enabled = enabled) { AdminContentGlyph("upload"); Spacer(Modifier.width(8.dp)); Text("Import file", fontSize = 16.sp) }
    }
}

@Composable
private fun AdminLibraryEmptyState() {
    Column(Modifier.fillMaxWidth().drawBehind {
        drawRoundRect(Color(0xFF555558), cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()),
            style = Stroke(1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    }.padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdminBookIcon(Modifier.size(36.dp), Color(0xFF77777A))
        Text("No offline books or audio", color = Color(0xFF9D9DA0))
    }
}

@Composable
private fun AdminPublicationRow(publication: JSONObject, busy: Boolean, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(12.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp).background(Color(0xFF303F5C), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { AdminBookIcon(Modifier.size(24.dp), Color.White) }
        Column(Modifier.weight(1f)) {
            Text(publication.optString("title"), fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val authors = publication.optJSONArray("authors")
            val byline = if (authors == null || authors.length() == 0) "Unknown author" else (0 until authors.length()).joinToString(", ") { authors.optString(it) }
            val bytes = publication.optLong("bytes")
            val size = when {
                bytes <= 0 -> "Stored offline"
                bytes < 1_048_576 -> "${kotlin.math.ceil(bytes / 1024.0).toInt()} KB"
                else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_048_576.0)
            }
            Text("$byline · ${publication.optString("format").uppercase(java.util.Locale.ROOT)} · $size", fontSize = 12.sp, color = Color(0xFF9D9DA0), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        IconButton(onClick = onOpen, enabled = !busy, colors = IconButtonDefaults.iconButtonColors(contentColor = Color(0xFFB6C8E7)), modifier = Modifier.semantics { contentDescription = "Open ${publication.optString("title")}" }) { AdminContentGlyph("open") }
        AdminRemoveButton(publication.optString("title"), busy, onRemove)
    }
}

@Composable
private fun AdminCatalogRow(catalog: JSONObject, managed: Boolean, busy: Boolean, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(12.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AdminBookIcon()
        Column(Modifier.weight(1f)) {
            Text(catalog.optString("title"), fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(catalog.optString("url"), fontSize = 12.sp, color = Color(0xFF9D9DA0), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        when {
            managed -> Text("Managed", fontSize = 14.sp)
            catalog.optBoolean("builtIn") -> Text("Open access", fontSize = 12.sp, color = Color(0xFF91D9A9))
            else -> AdminRemoveButton(catalog.optString("title"), busy, onRemove)
        }
    }
}

@Composable
private fun AdminRemoveButton(title: String, disabled: Boolean, onRemove: () -> Unit) {
    var armed by remember(title) { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { kotlinx.coroutines.delay(4_000); armed = false } }
    TextButton(onClick = { if (armed) { armed = false; onRemove() } else armed = true }, enabled = !disabled,
        modifier = Modifier.onFocusChanged { if (!it.isFocused) armed = false }.semantics { contentDescription = if (armed) "Confirm removing $title" else "Remove $title" }) {
        if (armed) Text("Remove", color = Color(0xFFFF453A)) else Canvas(Modifier.size(18.dp)) {
            val u = size.width / 24
            val color = Color(0xFFFF453A)
            val stroke = Stroke(1.8f*u)
            drawLine(color, Offset(3*u, 6*u), Offset(21*u, 6*u), stroke.width)
            drawRect(color, Offset(6*u, 6*u), androidx.compose.ui.geometry.Size(12*u, 15*u), style = stroke)
            drawRect(color, Offset(9*u, 3*u), androidx.compose.ui.geometry.Size(6*u, 3*u), style = stroke)
            drawLine(color, Offset(10*u, 10*u), Offset(10*u, 17*u), stroke.width)
            drawLine(color, Offset(14*u, 10*u), Offset(14*u, 17*u), stroke.width)
        }
    }
}

@Composable
private fun AdminBookIcon(modifier: Modifier = Modifier.size(28.dp), tint: Color = Color(0xFF9D9DA0)) {
    Canvas(modifier) {
        val u = size.width / 24
        val path = Path().apply {
            moveTo(12*u, 21*u); lineTo(12*u, 5*u); cubicTo(9*u, 2*u, 4*u, 3*u, 2*u, 3*u)
            lineTo(2*u, 19*u); cubicTo(6*u, 19*u, 10*u, 18*u, 12*u, 21*u)
            cubicTo(14*u, 18*u, 18*u, 19*u, 22*u, 19*u); lineTo(22*u, 3*u)
            cubicTo(18*u, 3*u, 15*u, 2*u, 12*u, 5*u)
        }
        drawPath(path, tint, style = Stroke(1.8f*u))
    }
}

@Composable
private fun AdminYouTubeSource(source: JSONObject, reward: Int, busy: Boolean, loader: coil3.ImageLoader, onRemove: () -> Unit, onReward: (Int) -> Unit) {
    val title = source.optString("title")
    val kind = source.optString("kind")
    val thumbnail = if (kind == "video") "https://i.ytimg.com/vi/${source.optString("sourceId")}/hqdefault.jpg" else source.optString("thumbnailUrl").takeUnless { it.isBlank() || it == "null" }
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val artModifier = if (kind == "channel") Modifier.size(64.dp).clip(CircleShape) else Modifier.size(112.dp, 64.dp).clip(RoundedCornerShape(8.dp))
            if (thumbnail != null) coil3.compose.AsyncImage(model = thumbnail, imageLoader = loader, contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = artModifier.background(AdminBackground))
            else Box(Modifier.size(64.dp).clip(CircleShape).background(Color(0xFF8B2020)), contentAlignment = Alignment.Center) { Text(kind.uppercase(java.util.Locale.ROOT), fontSize = 10.sp) }
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(source.optString("sourceLabel"), fontSize = 12.sp, color = Color(0xFF9D9DA0), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (source.optString("id").startsWith("managed:")) Text("Managed", fontSize = 12.sp) else AdminRemoveButton(title, busy, onRemove)
        }
        if (kind != "playlist") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Counts for time", Modifier.weight(1f), fontSize = 14.sp)
                Switch(thumbContent = {}, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF2FD151), uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFF3A3C42), uncheckedBorderColor = Color.Transparent, disabledUncheckedBorderColor = Color.Transparent, disabledCheckedBorderColor = Color.Transparent, disabledUncheckedThumbColor = Color(0xFF909094), disabledUncheckedTrackColor = Color(0xFF343438)), checked = reward > 0, onCheckedChange = { onReward(if (it) 15 else 0) }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "Counts for time: $title" })
            }
            if (reward > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Minutes", Modifier.weight(1f), fontSize = 14.sp)
                NativeValuePicker("Reward minutes: $title", reward.toString(), (1..60).map { NativePickerOption(it.toString(), "$it min") }, enabled = !busy) { onReward(it.toInt()) }
            }
        }
    }
}

@Composable
private fun AdminRecommendations(preferences: JSONObject, busy: Boolean, managed: JSONObject, onRecommend: (Int) -> Unit, onAutoplay: (Boolean) -> Unit, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(AdminRowBackground, RoundedCornerShape(12.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Recommendations" + if (managed.has("recommendAfter")) " · Managed" else "", fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth().background(Color(0xFF38393E), RoundedCornerShape(10.dp)).padding(2.dp)) {
            listOf(0, 3, 5, 10).forEach { count ->
                val selected = preferences.optInt("recommendAfter", 5) == count
                Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (selected) Color(0xFF0088FF) else Color.Transparent)
                    .selectable(selected = selected, enabled = !busy && !managed.has("recommendAfter"), role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { onRecommend(count) })
                    .heightIn(min = 48.dp).padding(8.dp), contentAlignment = Alignment.Center) {
                    Text(if (count == 0) "Off" else "After $count videos", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        AdminToggleRow("Autoplay next" + if (managed.has("autoplayNext")) " · Managed" else "", preferences.optBoolean("autoplayNext"), busy || managed.has("autoplayNext"), onAutoplay)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Clear watch history", modifier = Modifier.weight(1f))
            TextButton(onClick = onClear, enabled = !busy) { Text("Clear", color = Color(0xFFFF453A)) }
        }
    }
}

@Composable
fun AdminMicrophone() {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 24
        val stroke = Stroke(1.8f * u)
        drawRoundRect(Color.White, topLeft = Offset(9*u, 2*u), size = androidx.compose.ui.geometry.Size(6*u, 12*u), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3*u), style = stroke)
        drawArc(Color.White, 0f, 180f, false, topLeft = Offset(5*u, 7*u), size = androidx.compose.ui.geometry.Size(14*u, 12*u), style = stroke)
        drawLine(Color.White, Offset(12*u, 19*u), Offset(12*u, 22*u), stroke.width)
    }
}

@Composable
private fun AdminPlus() {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(16.dp)) {
        drawLine(tint, Offset(size.width / 2, 2.dp.toPx()), Offset(size.width / 2, size.height - 2.dp.toPx()), 1.5.dp.toPx())
        drawLine(tint, Offset(2.dp.toPx(), size.height / 2), Offset(size.width - 2.dp.toPx(), size.height / 2), 1.5.dp.toPx())
    }
}

@Composable
private fun AdminContentGlyph(kind: String) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(16.dp)) {
        val u = size.width / 24
        val stroke = Stroke(2*u, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val path = Path().apply {
            when (kind) {
                "upload" -> {
                    moveTo(12*u, 16*u); lineTo(12*u, 3*u)
                    moveTo(7*u, 8*u); lineTo(12*u, 3*u); lineTo(17*u, 8*u)
                    moveTo(3*u, 15*u); lineTo(3*u, 21*u); lineTo(21*u, 21*u); lineTo(21*u, 15*u)
                }
                "refresh" -> {
                    moveTo(23*u, 4*u); lineTo(23*u, 10*u); lineTo(17*u, 10*u)
                    moveTo(1*u, 20*u); lineTo(1*u, 14*u); lineTo(7*u, 14*u)
                }
                "open" -> {
                    moveTo(15*u, 3*u); lineTo(21*u, 3*u); lineTo(21*u, 9*u)
                    moveTo(21*u, 3*u); lineTo(10*u, 14*u)
                    moveTo(9*u, 3*u); lineTo(3*u, 3*u); lineTo(3*u, 21*u); lineTo(21*u, 21*u); lineTo(21*u, 15*u)
                }
            }
        }
        drawPath(path, tint, style = stroke)
        if (kind == "refresh") {
            drawArc(tint, 195f, 150f, false, Offset(3*u, 3*u), androidx.compose.ui.geometry.Size(18*u, 18*u), style = stroke)
            drawArc(tint, 15f, 150f, false, Offset(3*u, 3*u), androidx.compose.ui.geometry.Size(18*u, 18*u), style = stroke)
        }
    }
}
