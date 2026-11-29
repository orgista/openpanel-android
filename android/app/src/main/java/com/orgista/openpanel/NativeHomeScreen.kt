package com.orgista.openpanel

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.focusRestorer
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private val HomeInk = Color(0xFF111923)
private val HomeShape = RoundedCornerShape(20.dp)
private val HomeColors = darkColorScheme(primary = Color(0xFFD2E7FA), onPrimary = HomeInk,
        secondaryContainer = Color(0xFF263746), surface = HomeInk, onSurface = Color.White)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NativeHomeScreen(
    state: HomeState,
    television: Boolean? = null,
    wallpaper: android.graphics.Bitmap? = null,
    artwork: Map<String, android.graphics.Bitmap> = emptyMap(),
    onLaunch: (HomeTile) -> Unit,
    onSettings: () -> Unit,
    onWifi: () -> Unit = onSettings,
    onBluetooth: () -> Unit = onSettings,
    onWeather: () -> Unit = onSettings,
    onReady: () -> Unit = {},
    active: Boolean = true,
    artworkLoader: coil3.ImageLoader? = null,
) {
    val motion = rememberHomeMotion()
    val context = LocalContext.current
    val imageLoader = remember(context, artworkLoader) { artworkLoader ?: HomeArtworkLoader.create(context) }
    DisposableEffect(imageLoader) { onDispose { if (artworkLoader == null) imageLoader.shutdown() } }
    val entered = remember { mutableSetOf<String>() }
    val window = homeWindowSize()
    val tvLayout = television ?: HomeLayoutPolicy.television(false, BuildConfig.DEBUG, window.width.toInt(), window.height.toInt())
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    val tiles = remember(state.sections) { state.sections.flatMap { it.tiles } }
    val preview = tiles.firstOrNull { it.id == previewId }
    BackHandler(preview != null) { previewId = null }
    var weatherOpen by remember { mutableStateOf(false) }
    val detail = state.weatherDetail
    val openWeather: () -> Unit = { if (detail != null) weatherOpen = true else onWeather() }
    val readyApps = tiles.filter { it.packageName != null }
    LaunchedEffect(state.loading, readyApps, motion, active) {
        if (active && !state.loading && readyApps.all { it.icon != null }) {
            if (motion) delay(370)
            withFrameNanos { }
            withFrameNanos { }
            onReady()
        }
    }
    CompositionLocalProvider(LocalHomeMotion provides motion, LocalHomeEntrance provides entered, LocalHomeVisible provides active, LocalHomeImageLoader provides imageLoader) {
    MaterialTheme(colorScheme = HomeColors) {
        androidx.tv.material3.MaterialTheme {
            Box(Modifier.fillMaxSize().background(wallpaperBrush(state.wallpaperId))) {
                Crossfade(wallpaper to state.wallpaperId, animationSpec = if (motion) tween(450) else snap(), label = "Wallpaper") { (image, id) ->
                    Box(Modifier.fillMaxSize()) {
                        HomeWallpaper(id)
                        if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
                if (wallpaper != null) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f)))
                if (tvLayout) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                    listOf(Color.Black.copy(alpha = .45f), Color.Transparent, Color.Black.copy(alpha = .35f)))))
                if (tvLayout && state.weather.isNotEmpty()) HomeWeatherSky(state,
                    Modifier.fillMaxWidth().height(300.dp).testTag("tv-weather-sky"))
                if (!tvLayout) TouchHomeContent(state, artwork, previewId,
                    onFocus = {}, onPreview = { previewId = it },
                    onActivate = { tile -> if (previewId == tile.id) { previewId = null; onLaunch(tile) } else previewId = tile.id },
                    onLaunch = { previewId = null; onLaunch(it) }, onSettings, onWifi, onBluetooth, openWeather)
                else TvHomeContent(state, artwork, previewId, active,
                    onPreview = { previewId = it }, onLaunch = { previewId = null; onLaunch(it) },
                    onSettings, onWifi, onBluetooth, openWeather)
                if (weatherOpen && detail != null) WeatherSheet(detail, animate = motion && active, onClose = { weatherOpen = false })
                val previewContent: @Composable BoxScope.() -> Unit = {
                    AnimatedContent(preview, modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding(),
                        transitionSpec = { fadeIn(if (motion) tween(150) else snap()) togetherWith fadeOut(if (motion) tween(120) else snap()) }, label = "Home preview") { tile ->
                        if (tile != null) Surface(
                            modifier = Modifier.padding(16.dp).widthIn(max = 600.dp).fillMaxWidth().semantics { paneTitle = "Preview"; liveRegion = LiveRegionMode.Polite },
                            shape = HomeShape, color = HomeInk, shadowElevation = 16.dp,
                        ) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    HomeArtwork(tile, artwork[tile.id], Modifier.size(56.dp))
                                    Text(tile.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    if (tvLayout) {
                                        androidx.tv.material3.Button(onClick = { previewId = null; onLaunch(tile) }) { androidx.tv.material3.Text("Open") }
                                        Spacer(Modifier.width(12.dp))
                                        androidx.tv.material3.Button(onClick = { previewId = null }) { androidx.tv.material3.Text("Close") }
                                    } else {
                                        TextButton(onClick = { previewId = null }) { Text("Close") }
                                        Spacer(Modifier.width(8.dp))
                                        Button(onClick = { previewId = null; onLaunch(tile) }) { Text("Open") }
                                    }
                                }
                            }
                        }
                    }
                }
                if (tvLayout) NativeTvCanvas { Box(Modifier.fillMaxSize(), content = previewContent) } else previewContent()
            }
        }
    }
}
}


private val LocalTvTitleSize = staticCompositionLocalOf { 48f }
internal val LocalTvCanvasApplied = staticCompositionLocalOf { false }

@Composable
fun NativeTvCanvas(content: @Composable () -> Unit) {
    if (LocalTvCanvasApplied.current) { content(); return }
    val width = homeWindowSize().width
    val density = LocalDensity.current
    val scale = HomeLayoutPolicy.televisionScale(width)
    CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(density.density * scale, density.fontScale),
        LocalTvTitleSize provides (width * .05f).coerceIn(40f, 60f), LocalTvCanvasApplied provides true, content = content)
}

@Composable
fun nativeHomeTelevisionLayout(): Boolean {
    val configuration = LocalConfiguration.current
    val window = homeWindowSize()
    val television = configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    return HomeLayoutPolicy.television(television, BuildConfig.DEBUG, window.width.toInt(), window.height.toInt())
}

@Composable
fun NativeHomeCanvas(content: @Composable () -> Unit) {
    if (nativeHomeTelevisionLayout()) NativeTvCanvas(content) else content()
}

@Composable
private fun TvHomeContent(state: HomeState, artwork: Map<String, android.graphics.Bitmap>, previewId: String?, active: Boolean,
    onPreview: (String) -> Unit, onLaunch: (HomeTile) -> Unit, onSettings: () -> Unit, onWifi: () -> Unit, onBluetooth: () -> Unit,
    onWeather: () -> Unit) {
    NativeTvCanvas { TvHomeCanvas(state, artwork, previewId, active, onPreview, onLaunch, onSettings, onWifi, onBluetooth, onWeather) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvHomeCanvas(state: HomeState, artwork: Map<String, android.graphics.Bitmap>, previewId: String?, active: Boolean,
    onPreview: (String) -> Unit, onLaunch: (HomeTile) -> Unit, onSettings: () -> Unit, onWifi: () -> Unit, onBluetooth: () -> Unit,
    onWeather: () -> Unit) {
    val shelfGutter = 56.dp
    val shelves = rememberLazyListState()
    val rows = remember(state.sections.map { it.id }) { state.sections.associate { it.id to LazyListState() } }
    var focusedId by rememberSaveable { mutableStateOf<String?>(null) }
    val tiles = remember(state.sections) { state.sections.flatMap { it.tiles } }
    val hero = tiles.firstOrNull { it.id == focusedId } ?: tiles.firstOrNull()
    val restoreId = focusedId?.takeIf { id -> tiles.any { it.id == id } } ?: tiles.firstOrNull()?.id
    val restoreFocus = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    val density = LocalDensity.current
    val tvPivot = remember(density) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val margin = with(density) { 16.dp.toPx() }
                if (offset >= margin && offset + size <= containerSize - margin) return 0f
                return offset - minOf(margin, (containerSize - size) / 2f)
            }
        }
    }
    LaunchedEffect(active, tiles.firstOrNull()?.id) {
        if (active && restoreId != null) {
            inputMode.requestInputMode(InputMode.Keyboard)
            val section = state.sections.indexOfFirst { row -> row.tiles.any { it.id == restoreId } }
            if (section >= 0) {
                val sectionIndex = section + (if (state.timeSummary.isNotEmpty()) 1 else 0) + (if (state.loading) 1 else 0)
                if (shelves.layoutInfo.visibleItemsInfo.none { it.index == sectionIndex }) shelves.scrollToItem(sectionIndex)
                val row = state.sections[section]
                val tileIndex = row.tiles.indexOfFirst { it.id == restoreId }.coerceAtLeast(0)
                val rowState = rows.getValue(row.id)
                if (rowState.layoutInfo.visibleItemsInfo.none { it.index == tileIndex }) rowState.scrollToItem(tileIndex)
            }
            withFrameNanos { }
            restoreFocus.requestFocus()
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides tvPivot) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().background(if (state.weather.isEmpty()) Color(0xFF09090B) else Color.Transparent)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(520.dp).testTag("tv-hero")) {
                if (hero != null) HomeHero(hero, artwork[hero.id], state.weather.isEmpty()) { onLaunch(hero) }
                if (state.weather.isNotEmpty() || state.weatherPending) Box(Modifier.align(Alignment.TopEnd).padding(top = 80.dp, end = 56.dp)) { TvHomeWeather(state, onWeather) }
                // The old TV page centred this message on the whole screen at about 1.6 times the tablet size.
                if (!state.loading && tiles.isEmpty()) Column(Modifier.align(Alignment.Center).offset(y = 130.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    HomeSymbol("gamepad", Modifier.size(80.dp), Color(0xFF444444))
                    Spacer(Modifier.height(24.dp))
                    Text("No apps assigned to this device yet", color = Color(0xFF888888), fontSize = 28.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(if (state.standalone) "Install an app on this device to see it here" else "Deploy apps from ArborXR to see them here", color = Color(0xFF606060), fontSize = 22.sp)
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF09090B)).testTag("tv-shelves"), state = shelves, contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.timeSummary.isNotEmpty()) item(key = "time") {
                    Text(state.timeSummary, style = WallpaperText, modifier = Modifier.padding(horizontal = 48.dp))
                }
                if (state.loading) item(key = "loading") {
                    Text("Loading apps", style = WallpaperText, modifier = Modifier.padding(48.dp).semantics { liveRegion = LiveRegionMode.Polite })
                }
                state.sections.forEach { section ->
                    item(key = section.id, contentType = "shelf") {
                        Column {
                            Text(section.title, style = WallpaperText, fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = shelfGutter).semantics { heading() })
                            LazyRow(Modifier.fillMaxWidth().focusRestorer(), state = rows.getValue(section.id),
                                contentPadding = PaddingValues(start = shelfGutter, end = shelfGutter, top = 20.dp, bottom = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                itemsIndexed(section.tiles, key = { _, tile -> tile.id }, contentType = { _, tile -> tile.kind }) { index, tile ->
                                    HomeTileCard(tile, true, artwork[tile.id], selected = previewId == tile.id,
                                        modifier = Modifier.width(when (tile.kind) { "library" -> 224.dp; else -> 288.dp })
                                            .then(if (tile.id == restoreId) Modifier.focusRequester(restoreFocus) else Modifier),
                                        onFocus = { focusedId = tile.id }, onPreview = { onPreview(tile.id) },
                                        onActivate = { if (previewId == tile.id) onLaunch(tile) else onPreview(tile.id) },
                                        onLaunch = { onLaunch(tile) }, entranceIndex = index)
                                }
                            }
                        }
                    }
                }
            }
        }
        HomeHeader(state, true, false, onSettings, onWifi, onBluetooth)
        }
    }
}

@Composable
private fun TvHomeWeather(state: HomeState, onWeather: () -> Unit) {
    val parts = state.weather.split(" · ")
    androidx.tv.material3.Surface(onClick = onWeather, modifier = Modifier.width(252.dp),
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = if (LocalHomeMotion.current) .96f else 1f),
        border = androidx.tv.material3.ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(6.dp)))) {
        Column(Modifier.padding(8.dp).semantics(mergeDescendants = true) { contentDescription = "Weather: ${state.weather}" },
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(parts.first(), style = WallpaperText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(parts.getOrElse(1) { "" }, style = WallpaperText, fontSize = 48.sp, fontWeight = FontWeight.Light)
                HomeWeatherGlyph(state.weatherHourSymbols.firstOrNull() ?: "cloud", Modifier.size(36.dp))
            }
            parts.drop(2).forEach { Text(it, style = WallpaperText, fontSize = 14.sp) }
            if (state.weatherPending) Text("Loading weather", style = WallpaperText)
        }
    }
}

@Composable
fun HomeHeader(state: HomeState, television: Boolean, compact: Boolean, onSettings: () -> Unit, onWifi: () -> Unit, onBluetooth: () -> Unit) {
    if (television) {
        NativeTvCanvas { NativeTvStatusBar(state, onSettings, onWifi, onBluetooth) }
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!compact) HomeSymbol("app", Modifier.size(24.dp))
        Text(state.tabletName.ifEmpty { "OpenPanel" }, color = Color.White, style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (!compact && state.battery.isNotEmpty()) Text(state.battery.removePrefix("Battery ").substringBefore(','), color = Color.White,
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { contentDescription = state.battery })
        HomeClock()
        if (state.wifi.isNotEmpty()) HeaderButton(state.wifi, "wifi", television, onWifi)
        if (state.bluetooth.isNotEmpty()) HeaderButton(state.bluetooth, "bluetooth", television, onBluetooth)
        HeaderButton("Open settings", "settings", television, onSettings)
    }
}

@Composable
private fun HeaderButton(description: String, kind: String, television: Boolean, onClick: () -> Unit) {
    val modifier = Modifier.size(48.dp).semantics { contentDescription = description }
    if (television) androidx.tv.material3.IconButton(onClick = onClick, modifier = modifier) { HomeSymbol(kind, Modifier.size(22.dp), androidx.tv.material3.LocalContentColor.current) }
    else IconButton(onClick = onClick, modifier = modifier) { HomeSymbol(kind, Modifier.size(22.dp)) }
}

@Composable
fun HomeClock() {
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000 - System.currentTimeMillis() % 60_000); now = System.currentTimeMillis() } }
    Text(formatter.format(Date(now)), color = Color.White, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun NativeTvStatusBar(state: HomeState, onSettings: () -> Unit, onWifi: () -> Unit, onBluetooth: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent)))
        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp).height(32.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
            val u = size.width / 36f
            listOf(Offset(1f, 1f), Offset(1f, 19f), Offset(19f, 19f)).forEach { drawRect(Color(0xFFE2E8F0).copy(alpha = .7f), it*u, androidx.compose.ui.geometry.Size(16*u, 16*u)) }
            drawArc(Brush.linearGradient(listOf(Color(0xFF7DD3FC), Color(0xFF3B82F6))), 270f, 90f, true, Offset(3*u, 1*u), androidx.compose.ui.geometry.Size(32*u, 32*u), alpha = .7f)
        }
        Text("OpenPanel", color = Color.White.copy(alpha = .7f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        HomeClock()
        listOf(Triple(state.wifi, "wifi", onWifi), Triple(state.bluetooth, "bluetooth", onBluetooth), Triple("Open settings", "settings", onSettings)).forEach { (label, symbol, action) ->
            if (label.isNotEmpty()) androidx.tv.material3.Surface(onClick = action,
                modifier = Modifier.size(32.dp).semantics { contentDescription = label },
                colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.White.copy(alpha = .1f)),
                shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(6.dp)),
                scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
                border = androidx.tv.material3.ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(6.dp)))) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { HomeSymbol(symbol, Modifier.size(16.dp), Color.White.copy(alpha = .75f)) }
            }
        }
    }
}

@Composable
private fun HomeHero(tile: HomeTile, art: android.graphics.Bitmap?, showBackdrop: Boolean, onLaunch: () -> Unit) {
    Box(Modifier.fillMaxSize().then(if (showBackdrop) Modifier.background(Brush.linearGradient(homeContentGradient(tile))) else Modifier)) {
        if (showBackdrop && tile.artworkUrl != null) HomeArtwork(tile, art, Modifier.fillMaxSize(), cornerRadius = 0.dp, contentScale = ContentScale.Crop)
        tile.icon?.let { Image(it.asImageBitmap(), null, Modifier.align(Alignment.CenterEnd).padding(end = 128.dp).size(192.dp).clip(RoundedCornerShape(32.dp)), contentScale = ContentScale.Fit) }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xFF0C0C0C), Color(0xBF0C0C0C), Color(0x1A0C0C0C)))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .4f), Color.Transparent, Color(0xFF09090B)))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 56.dp, end = 56.dp, bottom = 56.dp).widthIn(max = 576.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
            Text(tile.title, style = WallpaperText, fontSize = LocalTvTitleSize.current.sp, lineHeight = LocalTvTitleSize.current.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("tv-hero-title"))
            androidx.tv.material3.Surface(onClick = onLaunch,
                colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = Color(0xFFFAFAFA), focusedContainerColor = Color(0xFFE5E5E5)),
                shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(6.dp)),
                scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
                border = androidx.tv.material3.ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(6.dp)))) {
                Row(Modifier.padding(horizontal = 28.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
                        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(size.width*.2f, size.height*.1f); lineTo(size.width*.9f, size.height*.5f); lineTo(size.width*.2f, size.height*.9f); close() }, Color(0xFF0C0C0C))
                    }
                    Text("Open", color = Color(0xFF0C0C0C), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun HomeArtwork(tile: HomeTile, art: android.graphics.Bitmap?, modifier: Modifier, symbolSize: Dp = if (tile.kind == "library") 64.dp else 40.dp, symbolOffset: Dp = 0.dp, cornerRadius: Dp? = null, contentScale: ContentScale = ContentScale.Crop) {
    val reveal by animateFloatAsState(if (art != null) 1f else 0f, animationSpec = if (LocalHomeMotion.current) tween(180) else snap(), label = "Artwork reveal")
    Box(modifier.clip(cornerRadius?.let { RoundedCornerShape(it) } ?: when (tile.kind) { "channel" -> RoundedCornerShape(50); "library" -> RoundedCornerShape(8.dp); "video" -> RoundedCornerShape(16.dp); else -> RoundedCornerShape(22.5f) }), contentAlignment = Alignment.Center) {
        if (tile.icon != null) Image(tile.icon.asImageBitmap(), null, Modifier.fillMaxSize().background(Color.White.copy(alpha = .08f)), contentScale = ContentScale.Fit)
        else if (art == null && tile.kind == "channel") {
            Box(Modifier.fillMaxSize().background(Color(0xFF233251)), contentAlignment = Alignment.Center) {
                Text(tile.title.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontSize = (symbolSize.value * .75f).sp, fontWeight = FontWeight.Bold)
            }
        } else if (art == null) HomeSymbol(tile.symbol, Modifier.size(symbolSize).offset(y = symbolOffset), Color.White.copy(alpha = .7f))
        val context = LocalContext.current
        val loader = LocalHomeImageLoader.current
        val model by produceState<Any?>(null, tile.artworkUrl, context) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { HomeArtworkLoader.model(tile.artworkUrl) }
        }
        val motion = LocalHomeMotion.current
        if (art == null && model != null && loader != null && LocalHomeVisible.current) AsyncImage(
            model = remember(model, motion) { ImageRequest.Builder(context).data(model).size(512, 512).allowHardware(false).crossfade(if (motion) 180 else 0).build() },
            imageLoader = loader, contentDescription = null, contentScale = contentScale, modifier = Modifier.fillMaxSize())
        if (art != null) Image(art.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer { alpha = reveal }, contentScale = contentScale)
    }
}

@Composable
fun HomeTileCard(tile: HomeTile, television: Boolean, art: android.graphics.Bitmap?, selected: Boolean, modifier: Modifier,
    onFocus: () -> Unit, onPreview: () -> Unit, onActivate: () -> Unit, onLaunch: () -> Unit, iconSize: Dp = 88.dp, entranceIndex: Int = 0, labelLines: Int = 2) {
    val motion = LocalHomeMotion.current
    val entered = LocalHomeEntrance.current
    val firstAppearance = remember(tile.id) { entered.add(tile.id) }
    val appearance = remember(tile.id) { Animatable(if (motion && firstAppearance) 0f else 1f) }
    LaunchedEffect(tile.id, motion) {
        if (motion && firstAppearance) appearance.animateTo(1f, tween(160, delayMillis = entranceIndex.coerceAtMost(6) * 35))
        else appearance.snapTo(1f)
    }
    val shape = RoundedCornerShape(if (television) 8.dp else if (tile.kind == "app") 20.dp else 16.dp)
    var focused by remember { mutableStateOf(false) }
    var keyPressed by remember { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(if (!motion) 1f else if (pressed || keyPressed) .94f else if (focused && !television) 1.04f else 1f, animationSpec = if (!motion) snap() else if (pressed || keyPressed) tween(65) else spring(dampingRatio = .7f, stiffness = 650f), label = "tile interaction")
    val frame = modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = appearance.value }
        .onFocusChanged { focused = it.hasFocus; if (it.hasFocus) onFocus() else keyPressed = false }
        .then(if (!television && (focused || selected)) Modifier.border(3.dp, Color.White, shape) else Modifier)
        .semantics { role = Role.Button; this.selected = selected; contentDescription = "Open ${tile.title}" }
    val content: @Composable () -> Unit = {
        if (television || tile.kind != "app") HomeShelfTileContent(tile, art, television)
        else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeArtwork(tile, art, Modifier.size(if (television) 96.dp else iconSize)
                .shadow(if (focused) 16.dp else 8.dp, RoundedCornerShape(22.5f), clip = false))
            Box {
                val density = androidx.compose.ui.platform.LocalDensity.current.density
                val shadows = listOf(
                    Shadow(Color.Black.copy(alpha = .5f), Offset.Zero, 22f * density),
                    Shadow(Color.Black.copy(alpha = .7f), Offset.Zero, 10f * density),
                    Shadow(Color.Black.copy(alpha = .9f), Offset(0f, density), 2f * density),
                    Shadow(Color.Black.copy(alpha = .9f), Offset.Zero, density),
                )
                shadows.forEachIndexed { index, shadow ->
                    Text(tile.title, color = Color.White, fontSize = if (television) 16.sp else 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = labelLines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        style = TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false), shadow = shadow),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp).then(
                            if (index < shadows.lastIndex) Modifier.clearAndSetSemantics {} else Modifier))
                }
            }
        }
    }
    if (television) {
        androidx.tv.material3.Surface(onClick = onActivate, modifier = frame,
            shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(shape = shape),
            border = androidx.tv.material3.ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = shape)),
            scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = if (!motion) 1f else 1.07f, pressedScale = if (motion) .97f else 1f),
            colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
            content = { content() })
    } else {
        Box(frame.then(if (tile.kind == "app") Modifier.clip(shape) else Modifier)
            .onPreviewKeyEvent {
                when (it.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        keyPressed = it.type == KeyEventType.KeyDown
                        if (it.type == KeyEventType.KeyUp) onActivate()
                        true
                    }
                    else -> false
                }
            }
            .combinedClickable(interactionSource = interactions, indication = null, onClick = onLaunch, onLongClickLabel = "Preview ${tile.title}", onLongClick = onPreview),
        ) { content() }
    }
}

fun wallpaperBrush(id: String): Brush {
    val base = when (id) {
        "slate" -> 0xFF26313E; "sage" -> 0xFF30403A; "clay" -> 0xFF49403B
        "dusk", "bloom" -> 0xFF393447; "rose" -> 0xFF48383E; "ocean", "tide", "arcs" -> 0xFF233A43
        "sand" -> 0xFF302B27; "folds" -> 0xFF2D303E; else -> 0xFF304052
    }
    return Brush.radialGradient(listOf(Color(base), Color(0xFF0B0D12)), radius = 1600f)
}

@Preview(name = "Phone", widthDp = 400, heightDp = 800)
@Preview(name = "Tablet", widthDp = 920, heightDp = 640)
@Composable
private fun HomePreview() {
    NativeHomeScreen(HomeState(loading = false, sections = listOf(HomeSection("apps", "Apps & Games", listOf(HomeTile("sample", "Library", kind = "library"))))), onLaunch = {}, onSettings = {})
}

@Preview(name = "TV", widthDp = 1280, heightDp = 720)
@Composable
private fun TvHomePreview() {
    NativeHomeScreen(HomeState(loading = false, sections = listOf(HomeSection("apps", "Apps & Games", listOf(HomeTile("sample", "Library", kind = "library"))))),
        television = true, onLaunch = {}, onSettings = {})
}
