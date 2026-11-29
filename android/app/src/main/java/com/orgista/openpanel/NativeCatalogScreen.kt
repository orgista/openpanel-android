/*
ISC License (icon paths from Lucide)

Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part of Feather (MIT). All other copyright (c) for Lucide are held by Lucide Contributors 2022.

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
*/
package com.orgista.openpanel

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.activity.viewModels
import coil3.compose.AsyncImage

// The WebView palette (oklch tokens in LibraryCatalogBrowser.tsx) as sRGB.
private val CatalogBackground = Color(0xFF040404)
private val CatalogHeader = Color(0xF2090909)
private val CatalogCard = Color(0xFF171717)
private val CatalogCardHover = Color(0xFF222222)
private val CatalogMuted = Color(0xFF8F8F8F)
private val CatalogBody = Color(0xFF989898)
private val CatalogMessage = Color(0xFFD7D7D7)
private val CatalogLoading = Color(0xFF9E9E9E)
private val CatalogAccent = Color(0xFF7992C4)
private val CatalogHeaderIcon = Color(0xFF87ADFA)
private val CatalogCardIcon = Color(0xFF7AA2F2)
private val CatalogSaved = Color(0xFF86CC7E)
private val CatalogPlaceholder = Color(0xFF1B2E58)
private val CatalogBorder = Color.White.copy(alpha = .10f)
private val CatalogFill = Color.White.copy(alpha = .05f)
private val CatalogRing = Color.White.copy(alpha = .80f)

private fun lucide(kind: String): ImageVector {
    val path = when (kind) {
        "shelves" -> "m16 6 4 14 M12 6v14 M8 8v12 M4 4v16"
        "back" -> "m12 19-7-7 7-7 M19 12H5"
        "close" -> "M18 6 6 18 M6 6l12 12"
        "download" -> "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4 M7 10l5 5 5-5 M12 15V3"
        "check" -> "M20 6 9 17l-5-5"
        "loader" -> "M21 12a9 9 0 1 1-6.219-8.56"
        else -> ""
    }
    return ImageVector.Builder(kind, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = addPathNodes(path), fill = null, stroke = SolidColor(Color.White),
        strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}

@Composable
private fun CatalogIcon(kind: String, size: Dp, tint: Color, modifier: Modifier = Modifier) {
    val vector = remember(kind) { lucide(kind) }
    Icon(vector, contentDescription = null, tint = tint, modifier = modifier.size(size))
}

@Composable
private fun CatalogSpinner(size: Dp, tint: Color) {
    val motion = LocalHomeMotion.current
    val angle = if (motion) rememberInfiniteTransition(label = "Catalog spinner")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart), label = "Spin").value else 0f
    CatalogIcon("loader", size, tint, Modifier.rotate(angle))
}

/** The WebView's focus-visible ring: four dp, white at 80%, only while the control has keyboard or D-pad focus. */
private fun Modifier.catalogFocus(shape: androidx.compose.ui.graphics.Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this.onFocusChanged { focused = it.hasFocus }
        .then(if (focused) Modifier.border(BorderStroke(4.dp, CatalogRing), shape) else Modifier)
}

private fun Modifier.catalogClick(label: String?, enabled: Boolean = true, onClick: () -> Unit) = this
    .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)

@Composable
private fun HeaderButton(kind: String, label: String, onClick: () -> Unit, tag: String) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.testTag(tag).clip(shape).background(CatalogFill).catalogFocus(shape).catalogClick(label, onClick = onClick).padding(14.dp)) {
        CatalogIcon(kind, 20.dp, Color.White)
    }
}

/** What the screen draws; the model owns the logic, so a Compose test can drive any state. */
@Composable
fun NativeCatalogScreen(model: CatalogBrowserModel, touch: Boolean, onClose: () -> Unit) {
    val page = model.page
    BackHandler { if (!model.escape()) onClose() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth.value.toInt()
    val horizontal = if (wide >= 640) 32.dp else 20.dp
    Column(Modifier.fillMaxSize().background(CatalogBackground).semantics { paneTitle = "Library catalogs" }
        .onPreviewKeyEvent { event ->
            if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) { if (!model.escape()) onClose(); true } else false
        }) {
        Row(Modifier.fillMaxWidth().background(CatalogHeader).drawBehind {
            drawLine(CatalogBorder, Offset(0f, size.height - .5f), Offset(size.width, size.height - .5f), 1.dp.toPx())
        }.padding(horizontal = horizontal, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (page != null) HeaderButton("back", "Back to catalogs", model::goBack, "catalog-back")
            else CatalogIcon("shelves", 28.dp, CatalogHeaderIcon)
            Column(Modifier.weight(1f)) {
                Text(page?.title?.ifEmpty { null } ?: "Library catalogs", color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(fontSize = if (wide >= 640) 24.sp else 20.sp, lineHeight = if (wide >= 640) 32.sp else 28.sp), modifier = Modifier.semantics { heading() })
                if (page != null || !touch) Text(if (page != null) CatalogPolicy.siteName(page.url) else "Browse and save books or audiobooks for offline use",
                    color = CatalogMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = if (wide >= 640) 14.sp else 12.sp, lineHeight = if (wide >= 640) 20.sp else 16.sp))
            }
            HeaderButton("close", "Close library", onClose, "catalog-close")
        }
        run {
            val listColumns = if (wide >= 1024) 3 else if (wide >= 640) 2 else 1
            val entryColumns = if (wide >= 1280) 3 else if (wide >= 640) 2 else 1
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("catalog-scroll"), contentPadding = PaddingValues(horizontal = horizontal, vertical = 28.dp)) {
                item(key = "main") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) { Column(Modifier.fillMaxWidth().widthIn(max = 1280.dp)) {
                        model.message?.let { message ->
                            Text(message, color = CatalogMessage, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.testTag("catalog-message").padding(bottom = 20.dp)
                                .fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CatalogFill).border(BorderStroke(1.dp, CatalogBorder), RoundedCornerShape(12.dp))
                                .padding(horizontal = 16.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        when {
                            model.loading -> Row(Modifier.fillMaxWidth().padding(vertical = 96.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                                CatalogSpinner(24.dp, CatalogLoading)
                                Text("Reading catalog…", color = CatalogLoading, fontSize = 16.sp, lineHeight = 24.sp)
                            }
                            page == null -> CatalogList(model, listColumns)
                            else -> CatalogPageContent(model, page, listColumns, entryColumns)
                        }
                    } }
                }
            }
        }
    }
    }
}

@Composable
private fun CatalogList(model: CatalogBrowserModel, columns: Int) {
    val catalogs = model.catalogs
    if (catalogs.isEmpty()) { DashedMessage(CatalogPolicy.EMPTY_CATALOGS, "catalog-empty"); return }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        catalogs.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { catalog -> CatalogCardButton(catalog, Modifier.weight(1f)) { model.open(catalog.url) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun CatalogCardButton(catalog: LibraryCatalog, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.testTag("catalog:${catalog.id}").heightIn(min = 144.dp).clip(shape).background(CatalogCard).border(BorderStroke(1.dp, CatalogBorder), shape)
        .catalogFocus(shape).clickable(role = Role.Button, onClick = onClick).padding(24.dp)) {
        CatalogIcon("shelves", 32.dp, CatalogCardIcon)
        Spacer(Modifier.height(16.dp))
        Text(catalog.title, color = Color.White, fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(CatalogPolicy.siteName(catalog.url), color = CatalogMuted, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DashedMessage(text: String, tag: String) {
    val shape = RoundedCornerShape(16.dp)
    val dash = Color.White.copy(alpha = .20f)
    Box(Modifier.testTag(tag).fillMaxWidth().clip(shape).catalogFocus(shape).focusable().drawBehind {
        drawRoundRect(dash, cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
    }.padding(horizontal = 24.dp, vertical = 64.dp), contentAlignment = Alignment.Center) {
        Text(text, color = CatalogMuted, fontSize = 16.sp, lineHeight = 24.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CatalogPageContent(model: CatalogBrowserModel, page: CatalogPage, navColumns: Int, entryColumns: Int) {
    Column {
        if (page.navigation.isNotEmpty()) {
            Column(Modifier.padding(bottom = 32.dp).semantics { contentDescription = "Catalog sections" }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                page.navigation.chunked(navColumns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { link ->
                            val shape = RoundedCornerShape(12.dp)
                            Text(link.title, color = Color.White, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.weight(1f).testTag("nav:${link.url}").clip(shape).background(CatalogFill)
                                .border(BorderStroke(1.dp, CatalogBorder), shape).catalogFocus(shape).clickable(role = Role.Button) { model.open(link.url) }.padding(horizontal = 20.dp, vertical = 16.dp))
                        }
                        repeat(navColumns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Column(Modifier.semantics { contentDescription = "Catalog publications" }, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            page.entries.chunked(entryColumns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { entry -> EntryCard(model, entry, Modifier.weight(1f)) }
                    repeat(entryColumns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (page.entries.isEmpty() && page.navigation.isEmpty()) DashedMessage(CatalogPolicy.EMPTY_PAGE, "catalog-page-empty")
        page.nextUrl?.let { next ->
            val shape = RoundedCornerShape(12.dp)
            Text("Load more", color = Color.White, fontSize = 16.sp, lineHeight = 24.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 32.dp).fillMaxWidth().testTag("catalog-load-more").clip(shape).background(CatalogFill).catalogFocus(shape)
                    .clickable(role = Role.Button) { model.open(next) }.padding(horizontal = 20.dp, vertical = 16.dp))
        }
    }
}

@Composable
private fun EntryCard(model: CatalogBrowserModel, entry: CatalogEntry, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    val saved = entry.acquisitionUrl != null && entry.acquisitionUrl in model.savedUrls
    val busy = model.downloading == entry.id
    Column(modifier.testTag("entry:${entry.id}").clip(shape).background(CatalogCard).border(BorderStroke(1.dp, CatalogBorder), shape)) {
        Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val cover = Modifier.size(96.dp, 144.dp).clip(RoundedCornerShape(8.dp))
            val url = entry.coverUrl?.takeIf { it.startsWith("https://") }
            if (url != null) {
                val context = LocalContext.current
                val loader = LocalHomeImageLoader.current ?: remember(context) { HomeArtworkLoader.create(context) }
                AsyncImage(url, contentDescription = null, imageLoader = loader, contentScale = ContentScale.Crop, modifier = cover.background(CatalogFill))
            } else {
                Box(cover.background(CatalogPlaceholder), contentAlignment = Alignment.Center) {
                    HomeSymbol(if (CatalogPolicy.audio(entry)) "audio" else "library", Modifier.size(32.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(entry.title, color = Color.White, fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(CatalogPolicy.authors(entry.authors), color = CatalogBody, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                Text((entry.format ?: "Publication").uppercase(), color = CatalogAccent, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = .3.sp, modifier = Modifier.padding(top = 12.dp))
            }
        }
        entry.summary?.let {
            Text(it, color = CatalogMuted, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(CatalogBorder))
        if (saved) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                CatalogIcon("check", 16.dp, CatalogSaved)
                Text("Saved on this device", color = CatalogSaved, fontSize = 16.sp, lineHeight = 24.sp)
            }
        } else {
            val locked = model.downloading != null
            Row(Modifier.fillMaxWidth().testTag("save:${entry.id}").alpha(if (locked) .5f else 1f).background(CatalogFill).catalogFocus(RectangleShape)
                .clickable(enabled = !locked, role = Role.Button) { model.download(entry) }.padding(horizontal = 20.dp, vertical = 16.dp)
                .semantics { if (busy) contentDescription = "Saving" + (model.downloadProgress?.let { ", ${(it * 100).toInt()} percent" } ?: "") },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                if (busy) CatalogSpinner(16.dp, Color.White) else CatalogIcon("download", 16.dp, Color.White)
                Text(if (CatalogPolicy.licensed(entry)) "Library sign-in required" else "Save offline", color = Color.White, fontSize = 16.sp, lineHeight = 24.sp)
            }
        }
    }
}

class CatalogBrowserViewModel(application: android.app.Application) : AndroidViewModel(application) {
    val model = CatalogBrowserModel(viewModelScope, CatalogDownloads.scope, LibraryCatalogSource(application),
        CatalogPolicy.managedCatalogs(ManagedSettingsFile.acceptedSettings())).also { it.start() }
}

/** Browse Library from native Home: OPDS catalogs in, books saved to the offline library. No WebView involved. */
class CatalogBrowserActivity : AppCompatActivity() {
    private val holder: CatalogBrowserViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pm = packageManager
        val television = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION || pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val touch = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) && !television
        setContent {
            CompositionLocalProvider(LocalHomeMotion provides rememberHomeMotion()) {
                NativeCatalogScreen(holder.model, touch) { finish() }
            }
        }
        hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        holder.model.refreshSaved()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
}
