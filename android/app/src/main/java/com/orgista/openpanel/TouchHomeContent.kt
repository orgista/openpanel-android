package com.orgista.openpanel

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

val WallpaperText = TextStyle(color = Color.White, platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false), shadow = Shadow(Color.Black.copy(alpha = .8f), Offset(0f, 2f), 12f))

@Composable
fun TouchHomeContent(state: HomeState, artwork: Map<String, Bitmap>, previewId: String?,
    onFocus: (String) -> Unit, onPreview: (String) -> Unit, onActivate: (HomeTile) -> Unit, onLaunch: (HomeTile) -> Unit,
    onSettings: () -> Unit, onWifi: () -> Unit, onBluetooth: () -> Unit, onWeather: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val available = max(120f, maxWidth.value - 112f)
        val compact = maxWidth < 600.dp
        val columns = HomeLayoutPolicy.columns(maxWidth.value)
        val iconSize = if (compact) ((maxWidth.value - 48f) / 4f - 24f).coerceIn(44f, 148f)
            else max(120f, min(148f, available / columns - 24f))
        val rows = max(1, floor((maxHeight.value - 136f) / (iconSize + 96f)).toInt())
        val gutter = if (compact) 24.dp else 56.dp
        if (state.weather.isNotEmpty()) HomeWeatherSky(state, Modifier.fillMaxWidth().height(522.dp))
        LazyVerticalGrid(columns = GridCells.Fixed(columns), modifier = Modifier.fillMaxSize().testTag("native-home-grid"), contentPadding = PaddingValues(horizontal = gutter)) {
            item(key = "top", contentType = "space", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(64.dp)) }
            if (state.weather.isNotEmpty() || state.weatherPending) item(key = "weather", contentType = "weather", span = { GridItemSpan(maxLineSpan) }) {
                FloatingWeather(state, Modifier.padding(top = 8.dp, start = 0.dp, end = 0.dp).height(190.dp), onWeather)
            }
            if (state.timeSummary.isNotEmpty()) item(key = "time", contentType = "summary", span = { GridItemSpan(maxLineSpan) }) {
                Text(state.timeSummary, style = WallpaperText, modifier = Modifier)
            }
            state.sections.forEach { section ->
                if (section.id == "apps") {
                    item(key = "apps-top", contentType = "space", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(32.dp)) }
                    itemsIndexed(section.tiles, key = { _, tile -> tile.id }, contentType = { _, tile -> tile.kind }) { index, tile ->
                        val usedRows = (section.tiles.size + columns - 1) / columns
                        val lastRow = index / columns == usedRows - 1
                        val reserve = !compact && rows > usedRows
                        Box(Modifier.fillMaxWidth().padding(bottom = if (lastRow && !reserve) 32.dp else 44.dp), contentAlignment = Alignment.TopCenter) {
                            HomeTileCard(tile, false, artwork[tile.id], previewId == tile.id, Modifier.width((iconSize + 24).dp),
                                onFocus = { onFocus(tile.id) }, onPreview = { onPreview(tile.id) }, onActivate = { onActivate(tile) },
                                onLaunch = { onLaunch(tile) }, iconSize = iconSize.dp, entranceIndex = index)
                        }
                    }
                    item(key = "apps-bottom", contentType = "space", span = { GridItemSpan(maxLineSpan) }) {
                        val usedRows = (section.tiles.size + columns - 1) / columns
                        val reserved = if (compact) 0f else (rows - usedRows).coerceAtLeast(0) * (iconSize + 72f)
                        Spacer(Modifier.height((reserved - if (reserved > 0) 12f else 0f).dp))
                    }
                } else {
                    item(key = "heading:${section.id}", contentType = "heading", span = { GridItemSpan(maxLineSpan) }) {
                        Text(section.title, style = WallpaperText, fontSize = 22.sp, lineHeight = 34.22.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.offset(y = 4.dp).padding(top = if (section.id == "library") 0.dp else 16.dp, start = 0.dp, end = 0.dp).heightIn(min = 34.22.dp).semantics { heading() })
                    }
                    item(key = "shelf:${section.id}", contentType = "shelf", span = { GridItemSpan(maxLineSpan) }) {
                        androidx.compose.foundation.lazy.LazyRow(modifier = Modifier.requiredWidth(maxWidth).testTag("shelf:${section.id}"), contentPadding = PaddingValues(start = gutter, end = gutter, top = if (section.id == "library") 12.dp else 28.dp, bottom = if (section.id == "library") 26.dp else 34.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (section.id == "library") 16.dp else 24.dp)) {
                            items(section.tiles.size, key = { section.tiles[it].id }, contentType = { section.tiles[it].kind }) { index ->
                                val tile = section.tiles[index]
                                val width = when (tile.kind) {
                                    "channel", "link" -> 120.dp
                                    "video" -> (if (compact) (maxWidth.value - 64f) / 1.5f else (maxWidth.value - 184f) / 3.5f).dp
                                    else -> 224.dp
                                }
                                HomeTileCard(tile, false, artwork[tile.id], previewId == tile.id, Modifier.width(width),
                                    onFocus = { onFocus(tile.id) }, onPreview = { onPreview(tile.id) }, onActivate = { onActivate(tile) },
                                    onLaunch = { onLaunch(tile) }, iconSize = 224.dp, entranceIndex = index)
                            }
                        }
                    }
                }
            }
            if (state.loading) item(key = "loading", contentType = "status", span = { GridItemSpan(maxLineSpan) }) { Text("Loading apps", style = WallpaperText, modifier = Modifier.padding(56.dp)) }
            if (!state.loading && state.sections.isEmpty()) item(key = "empty", contentType = "status", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No apps assigned to this device yet", style = WallpaperText, fontSize = 22.sp)
                    Text(if (state.standalone) "Install an app on this device to see it here" else "Deploy apps from ArborXR to see them here", style = WallpaperText)
                }
            }
            item(key = "bottom", contentType = "space", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(if (previewId == null) 32.dp else 180.dp)) }
        }
        FloatingHeader(state, compact, onSettings, onWifi, onBluetooth)
    }
}

@Composable
fun FloatingHeader(state: HomeState, compact: Boolean, onSettings: () -> Unit, onWifi: () -> Unit, onBluetooth: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp).height(48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp)) {
        Canvas(Modifier.size(28.dp)) {
            val u = size.width / 36f
            listOf(Offset(1f, 1f), Offset(1f, 19f), Offset(19f, 19f)).forEach { drawRect(Color(0xFFE2E8F0).copy(alpha = .7f), it*u, Size(16*u, 16*u)) }
            drawArc(Brush.linearGradient(listOf(Color(0xFF7DD3FC), Color(0xFF3B82F6))), 270f, 90f, true, Offset(3*u, 1*u), Size(32*u, 32*u), alpha = .7f)
        }
        if (state.tabletName.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(28.dp).background(Color(0xFF597A96).copy(alpha = .7f), CircleShape), contentAlignment = Alignment.Center) { HomeSymbol(state.profileIcon, Modifier.size(16.dp)) }
                if (!compact) Text(state.tabletName, style = WallpaperText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.weight(1f))
        HomeClock()
        FloatingHeaderButton(state.wifi.ifEmpty { "Wi-Fi" }, "wifi", onWifi)
        FloatingHeaderButton(state.bluetooth.ifEmpty { "Bluetooth" }, "bluetooth", onBluetooth)
        if (state.battery.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics { contentDescription = state.battery }) {
            val level = state.battery.substringAfter("Battery ", "").substringBefore('%').toIntOrNull() ?: -1
            HomeBatteryIndicator(level, state.battery.contains("charging"), Modifier.width(21.dp).height(10.dp))
            Text(state.battery.removePrefix("Battery ").substringBefore(','), style = WallpaperText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        FloatingHeaderButton("Open settings", "settings", onSettings)
    }
}

@Composable
private fun FloatingHeaderButton(label: String, kind: String, onClick:() -> Unit) {
    IconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = label }) { HomeSymbol(kind, Modifier.size(16.dp)) }
}

@Composable
private fun FloatingWeather(state: HomeState, modifier: Modifier, onClick:() -> Unit) {
    val parts = state.weather.split(" · ")
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Weather: ${state.weather}" }.clickable(enabled = state.weather.isNotEmpty(), onClick = onClick).padding(horizontal = 28.dp, vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(parts.first(), style = WallpaperText, fontSize = 15.sp, lineHeight = 22.5.sp, fontWeight = FontWeight.SemiBold)
            Text(parts.getOrElse(1){""}, style = WallpaperText, fontSize = 72.sp, lineHeight = 80.sp, fontWeight = FontWeight.Light)
            parts.drop(2).forEach { Text(it, style = WallpaperText, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium) }
            if (state.weatherPending) Text("Loading weather", style = WallpaperText)
        }
        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // .weather-hour:nth-child(n+4) is hidden at 700 px and narrower.
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <= 700
            state.weatherHours.take(if (narrow) 3 else 6).forEachIndexed { index, hour ->
                val labels = hour.split(" · ")
                Column(Modifier.widthIn(min = 56.dp).semantics(mergeDescendants = true) { contentDescription = hour }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(labels.first(), style = WallpaperText, fontSize = 15.sp)
                    HomeWeatherGlyph(state.weatherHourSymbols.getOrElse(index) { "cloud" }, Modifier.size(28.dp))
                    Text(labels.last(), style = WallpaperText, fontSize = 15.sp)
                }
            }
        }
    }
}
