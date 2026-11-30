/*
Icon paths are from Lucide (ISC License). Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part
of Feather (MIT). All other copyright (c) for Lucide are held by Lucide Contributors 2022. See HomeSymbol.kt.
*/
package com.orgista.openpanel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay

private val TouchPageBackground = Color(0xFF0B0D12)
private val RemotePageBackground = Color(0xFF040404)
private val RemoteCardBackground = Color(0xFF161616)
private val Accent = Color(0xFF0A84FF)
private val ErrorText = Color(0xFFFF6E70)

/** Browser state, owned by NativeYouTubeHost (the state of YouTubeChannelBrowser.tsx). */
class YouTubeBrowserUi(val channel: YouTubeShelfSource) {
    var videos by mutableStateOf<List<YouTubeChannelVideo>>(emptyList())
    var loading by mutableStateOf(true)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)
    var nextPageToken by mutableStateOf<String?>(null)
    var catalogSource by mutableStateOf("channel-page")
    var lastPlayedIndex by mutableIntStateOf(0)
    var progress by mutableStateOf<Map<String, YouTubeProgressEntry>>(emptyMap())
    var generation by mutableIntStateOf(0)
}

/** Player state, owned by NativeYouTubeHost (the state of YouTubePlayer.tsx). */
class YouTubePlayerUi(val playable: YouTubePlayable) {
    var title by mutableStateOf(playable.title)
    var controlsVisible by mutableStateOf(false)
    var related by mutableStateOf<List<YouTubeChannelVideo>>(emptyList())
    var relatedTitle by mutableStateOf("")
    var showRelated by mutableStateOf(false)
    var showUpNext by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var upNext by mutableStateOf<List<YouTubeShelfVideo>>(emptyList())
    var progress by mutableStateOf<Map<String, YouTubeProgressEntry>>(emptyMap())
    var upNextDismissed = false
    /** Saved position to resume from, read before the player page loads. */
    var resume: Double? = null
    /** Set when the iframe API is unavailable and a chosen video replaces the whole page. */
    var override by mutableStateOf<String?>(null)
}

private object YouTubeIcons {
    const val chevronLeft = "m15 18-6-6 6-6"
    const val x = "M18 6 6 18 M6 6l12 12"
    const val maximize = "M8 3H5a2 2 0 0 0-2 2v3 M21 8V5a2 2 0 0 0-2-2h-3 M3 16v3a2 2 0 0 0 2 2h3 M16 21h3a2 2 0 0 0 2-2v-3"
    const val listVideo = "M12 12H3 M16 6H3 M12 18H3 M16 12l5 3-5 3v-6Z"
    const val arrowLeft = "m12 19-7-7 7-7 M19 12H5"
    const val refresh = "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8 M21 3v5h-5 M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16 M8 16H3v5"
    const val play = "M6 3 20 12 6 21 6 3z"
    const val loader = "M21 12a9 9 0 1 1-6.219-8.56"
    const val youtube = "M2.5 17a24.12 24.12 0 0 1 0-10 2 2 0 0 1 1.4-1.4 49.56 49.56 0 0 1 16.2 0A2 2 0 0 1 21.5 7a24.12 24.12 0 0 1 0 10 2 2 0 0 1-1.4 1.4 49.55 49.55 0 0 1-16.2 0A2 2 0 0 1 2.5 17 M10 15l5-3-5-3z"
}

@Composable
private fun YouTubeIcon(path: String, size: Dp, tint: Color = Color.White, stroke: Float = 2f, filled: Boolean = false, modifier: Modifier = Modifier) {
    val vector = remember(path, stroke, filled) {
        ImageVector.Builder(path, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = if (filled) SolidColor(Color.White) else null,
            stroke = SolidColor(Color.White), strokeLineWidth = stroke, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
    }
    Icon(vector, contentDescription = null, tint = tint, modifier = modifier.size(size))
}

@Composable
private fun Modifier.focusRing(interaction: MutableInteractionSource, shape: androidx.compose.ui.graphics.Shape, width: Dp = 4.dp, color: Color = Color.White.copy(alpha = .9f)): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    return if (focused) border(BorderStroke(width, color), shape) else this
}

/** Rounded pill used by the remote player and the up-next header. */
@Composable
private fun YouTubePill(label: String, icon: String, description: String, onClick: () -> Unit, primary: Boolean = false, enabled: Boolean = true,
    modifier: Modifier = Modifier, minHeight: Dp = 48.dp, horizontal: Dp = 20.dp, background: Color = Color.White.copy(alpha = .1f)) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(50)
    val color = if (primary) Color.Black else Color.White
    Row(modifier.focusRing(interaction, shape).clip(shape).background(if (primary) Color.White else background)
        .clickable(interaction, null, enabled = enabled, onClick = onClick).semantics { contentDescription = description }
        .heightIn(min = minHeight).padding(horizontal = horizontal), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        YouTubeIcon(icon, 20.dp, color)
        Text(label, color = color, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun YouTubeArt(url: String?, title: String, modifier: Modifier, letterSize: Int = 30) {
    val context = LocalContext.current
    val loader = LocalHomeImageLoader.current
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        val model = remember(url) { HomeArtworkLoader.model(url) }
        if (model == null || failed || loader == null) {
            // LetterAvatar: a calm tile with the first letter when artwork is missing.
            Box(Modifier.fillMaxSize().background(Color(0xFF233251)), contentAlignment = Alignment.Center) {
                Text(title.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontSize = letterSize.sp, fontWeight = FontWeight.Bold)
            }
        } else AsyncImage(remember(model) { ImageRequest.Builder(context).data(model).size(640, 360).crossfade(150).build() }, null, loader,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}

/** YouTubeVideoCard: art with duration and watched bar, two-line title and channel. */
@Composable
fun YouTubeVideoCard(videoId: String, title: String, channelTitle: String, thumbnailUrl: String?, duration: Int?, progress: YouTubeProgressEntry?,
    onPlay: () -> Unit, modifier: Modifier = Modifier, ring: (@Composable BoxScope.() -> Unit)? = null) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .94f else 1f, tween(120), label = "Card press")
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.graphicsLayer { scaleX = press; scaleY = press; alpha = if (pressed) .85f else 1f }
        .focusRing(interaction, shape, 3.dp, Color.White).clickable(interaction, null, onClick = onPlay)
        .semantics(mergeDescendants = true) { contentDescription = "Play $title" }.testTag("yt-card:$videoId")) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Color.White.copy(alpha = .08f))) {
            YouTubeArt(thumbnailUrl ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg", title, Modifier.fillMaxSize())
            val seconds = duration ?: progress?.duration?.toInt()
            if (seconds != null && seconds > 0) Text(durationLabel(seconds), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(alpha = .72f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            if (progress != null && progress.duration > 0 && progress.position > 0) Box(Modifier.align(Alignment.BottomStart)
                .fillMaxWidth((progress.position / progress.duration).toFloat().coerceIn(0f, 1f)).height(3.dp).background(Accent))
            ring?.invoke(this)
        }
        Text(title, color = Color.White, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        Text(channelTitle, color = Color.White.copy(alpha = .6f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun YouTubeVideoPlaceholders(cardWidth: Dp) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), enabled = false).semantics { contentDescription = "Loading videos" }.testTag("yt-loading"),
        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        repeat(4) {
            Column(Modifier.requiredWidth(cardWidth)) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.White.copy(alpha = .08f), RoundedCornerShape(16.dp)))
                Box(Modifier.padding(top = 10.dp).fillMaxWidth(.85f).height(16.dp).background(Color.White.copy(alpha = .08f), RoundedCornerShape(4.dp)))
                Box(Modifier.padding(top = 10.dp).fillMaxWidth(.5f).height(13.dp).background(Color.White.copy(alpha = .08f), RoundedCornerShape(4.dp)))
            }
        }
    }
}

@Composable
private fun SoftButton(label: String, onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.padding(vertical = 24.dp).focusRing(interaction, shape, 3.dp, Color.White).clip(shape).background(Color.White.copy(alpha = .12f))
        .clickable(interaction, null, enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp)) {
        Text(label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CircleIconButton(icon: String, description: String, onClick: () -> Unit, enabled: Boolean = true, size: Dp = 48.dp, iconSize: Dp = 24.dp, spin: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    val rotation = if (spin) rememberInfiniteTransition(label = "Refresh").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart), label = "Spin").value else 0f
    Box(Modifier.focusRing(interaction, CircleShape, 3.dp, Color.White).size(size).clip(CircleShape).background(Color.White.copy(alpha = .1f))
        .clickable(interaction, null, enabled = enabled, onClick = onClick).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        YouTubeIcon(icon, iconSize, modifier = Modifier.rotate(rotation))
    }
}

/** Grid moves for remote focus (channelGridTargetIndex). */
fun channelGridTargetIndex(index: Int, key: String, itemCount: Int, columns: Int): Int? {
    val offset = when (key) { "ArrowLeft" -> -1; "ArrowRight" -> 1; "ArrowUp" -> -columns; "ArrowDown" -> columns; else -> 0 }
    if (offset == 0) return null
    val target = index + offset
    if (target < 0 || target >= itemCount) return null
    if (key == "ArrowLeft" && index % columns == 0) return null
    if (key == "ArrowRight" && index % columns == columns - 1) return null
    return target
}

@Composable
fun NativeYouTubeChannelBrowser(ui: YouTubeBrowserUi, touch: Boolean, active: Boolean, onBack: () -> Unit, onRefresh: () -> Unit,
    onLoadMore: () -> Unit, onPlay: (Int, YouTubeChannelVideo) -> Unit) {
    val title = ui.channel.displayTitle
    BoxWithConstraints(Modifier.fillMaxSize().background(if (touch) TouchPageBackground else RemotePageBackground)
        .semantics { contentDescription = "Explore $title" }.testTag("yt-browser")) {
        val width = maxWidth
        if (touch) TouchChannelPage(ui, width, onBack, onRefresh, onLoadMore, onPlay)
        else RemoteChannelPage(ui, width, active, onBack, onRefresh, onLoadMore, onPlay)
    }
}

@Composable
private fun TouchChannelPage(ui: YouTubeBrowserUi, width: Dp, onBack: () -> Unit, onRefresh: () -> Unit, onLoadMore: () -> Unit, onPlay: (Int, YouTubeChannelVideo) -> Unit) {
    val narrow = width <= 700.dp
    val gutter = if (narrow) 24.dp else 40.dp
    val columns = if (narrow) 2 else 4
    val cardWidth = if (narrow) (width - 64.dp) / 1.5f else (width - 152.dp) / 3.5f
    val visible = remember(ui.videos, ui.progress) {
        YouTubePlayback.touchChannelVideos(ui.videos, ui.channel.channelId, ui.channel.displayTitle,
            ui.progress.mapValues { (_, it) -> org.json.JSONObject().put("position", it.position).put("duration", it.duration) }, System.currentTimeMillis())
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            CircleIconButton(YouTubeIcons.arrowLeft, "Back to OpenPanel home", onBack)
            Text(ui.channel.displayTitle, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() })
            CircleIconButton(YouTubeIcons.refresh, "Refresh channel", onRefresh, enabled = !ui.loading)
        }
        val grid = rememberLazyGridState()
        // The web grid has four fixed columns of (width - 152) / 3.5, so the fourth one runs past the edge.
        val gridModifier = if (narrow) Modifier.fillMaxSize() else Modifier.fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true)
            .requiredWidth(cardWidth * 4 + 72.dp + gutter * 2)
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) { LazyVerticalGrid(GridCells.Fixed(columns), gridModifier.testTag("yt-channel-grid"), grid,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = 16.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
            when {
                ui.loading -> item(span = { GridItemSpan(maxLineSpan) }) {
                    // The web placeholder row scrolls inside the page's content width, so its fourth card is cut there.
                    Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).requiredWidth(width - gutter * 2).clipToBounds()) {
                        YouTubeVideoPlaceholders(if (narrow) cardWidth else (width - 184.dp) / 3.5f)
                    }
                }
                ui.error != null -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SoftButton("Try again", onRefresh) }
                }
                else -> itemsIndexed(visible, key = { _, video -> video.videoId }) { _, video ->
                    YouTubeVideoCard(video.videoId, video.title, ui.channel.displayTitle, video.thumbnailUrl, video.duration, ui.progress[video.videoId],
                        { onPlay(ui.videos.indexOf(video), video) }, Modifier.fillMaxWidth())
                }
            }
            if (ui.nextPageToken != null && !ui.loading && ui.error == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SoftButton("Load older videos", onLoadMore, enabled = !ui.loadingMore) }
                LaunchedEffect(ui.nextPageToken, ui.loadMoreError, ui.loadingMore) { if (ui.loadMoreError == null && !ui.loadingMore) onLoadMore() }
            }
            if (ui.loadingMore) item(span = { GridItemSpan(maxLineSpan) }) { YouTubeVideoPlaceholders(cardWidth) }
            if (ui.loadMoreError != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SoftButton("Try again", onLoadMore) }
            }
        } }
    }
}

@Composable
private fun RemoteChannelPage(ui: YouTubeBrowserUi, width: Dp, active: Boolean, onBack: () -> Unit, onRefresh: () -> Unit, onLoadMore: () -> Unit, onPlay: (Int, YouTubeChannelVideo) -> Unit) {
    val columns = if (width >= 1024.dp) 3 else if (width >= 640.dp) 2 else 1
    val gutter = if (width >= 640.dp) 40.dp else 24.dp
    var pendingFocus by remember(ui.generation) { mutableStateOf<Int?>(null) }
    val grid = rememberLazyGridState()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .3f)).padding(horizontal = gutter, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircleIconButton(YouTubeIcons.arrowLeft, "Back to OpenPanel home", onBack)
            val avatar = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
            if (ui.channel.thumbnailUrl != null) YouTubeArt(ui.channel.thumbnailUrl, ui.channel.displayTitle, avatar.background(Color.Black))
            else Box(avatar.background(Brush.linearGradient(listOf(Color(0xFFDC2626), Color(0xFF450A0A)))), contentAlignment = Alignment.Center) { YouTubeIcon(YouTubeIcons.youtube, 28.dp) }
            Column(Modifier.weight(1f)) {
                Text(ui.channel.displayTitle, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                Text(if (ui.videos.isNotEmpty()) "${ui.videos.size} videos" else "Browse channel videos", color = Color.White.copy(alpha = .55f), fontSize = 14.sp)
            }
            val interaction = remember { MutableInteractionSource() }
            val shape = RoundedCornerShape(8.dp)
            val spin = if (ui.loading) rememberInfiniteTransition(label = "Refresh").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "Spin").value else 0f
            Row(Modifier.focusRing(interaction, shape, 4.dp, Color.White.copy(alpha = .8f)).clip(shape).background(Color.White.copy(alpha = .1f))
                .clickable(interaction, null, enabled = !ui.loading, onClick = onRefresh).graphicsLayer { alpha = if (ui.loading) .5f else 1f }
                .semantics(mergeDescendants = true) { contentDescription = "Refresh channel" }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YouTubeIcon(YouTubeIcons.refresh, 16.dp, modifier = Modifier.rotate(spin))
                if (width >= 640.dp) Text("Refresh", color = Color.White, fontSize = 16.sp)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .1f)))
        when {
            ui.loading -> Column(Modifier.fillMaxSize().semantics { contentDescription = "Loading channel videos" }, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                val spin = rememberInfiniteTransition(label = "Loading").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "Spin").value
                YouTubeIcon(YouTubeIcons.loader, 36.dp, Color.White.copy(alpha = .65f), modifier = Modifier.rotate(spin))
                Text("Loading channel videos…", color = Color.White.copy(alpha = .65f), fontSize = 16.sp, modifier = Modifier.padding(top = 16.dp))
            }
            ui.error != null -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ui.error.orEmpty(), color = ErrorText, fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 512.dp).padding(bottom = 20.dp))
                val interaction = remember { MutableInteractionSource() }
                val requester = remember { FocusRequester() }
                Box(Modifier.focusRing(interaction, RoundedCornerShape(8.dp), 4.dp, Color.White.copy(alpha = .8f)).focusRequester(requester).clip(RoundedCornerShape(8.dp))
                    .background(Color.White).clickable(interaction, null, onClick = onRefresh).padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text("Try again", color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                LaunchedEffect(active) { if (active) try { requester.requestFocus() } catch (_: IllegalStateException) {} }
            }
            ui.videos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No videos are available for this channel.", color = Color.White.copy(alpha = .55f), fontSize = 16.sp)
            }
            else -> LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().testTag("yt-channel-grid"), grid,
                contentPadding = PaddingValues(horizontal = gutter, vertical = 28.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (ui.catalogSource == "recent-feed") item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("Showing recent uploads. YouTube's older channel catalog is temporarily unavailable.", color = Color(0xFFFEF3C7), fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFFFBBF24).copy(alpha = .25f), RoundedCornerShape(12.dp))
                            .background(Color(0xFFFBBF24).copy(alpha = .1f), RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 12.dp))
                }
                itemsIndexed(ui.videos, key = { _, video -> video.videoId }) { index, video ->
                    RemoteVideoCard(video, pendingFocus == index, { pendingFocus = null }) { onPlay(index, video) }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 128.dp).padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                        if (ui.nextPageToken != null) {
                            val interaction = remember { MutableInteractionSource() }
                            val shape = RoundedCornerShape(12.dp)
                            Row(Modifier.focusRing(interaction, shape, 4.dp, Color.White.copy(alpha = .8f)).clip(shape).background(Color.White)
                                .clickable(interaction, null, enabled = !ui.loadingMore, onClick = onLoadMore).graphicsLayer { alpha = if (ui.loadingMore) .6f else 1f }
                                .padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (ui.loadingMore) YouTubeIcon(YouTubeIcons.loader, 16.dp, Color.Black)
                                Text(if (ui.loadingMore) "Loading older videos…" else "Load older videos", color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            // The visible sentinel loads the next page, unless the last attempt failed.
                            LaunchedEffect(ui.nextPageToken, ui.loadMoreError, ui.loadingMore, active) {
                                if (active && ui.loadMoreError == null && !ui.loadingMore) onLoadMore()
                            }
                        } else if (ui.catalogSource == "channel-page") Text("All available channel videos loaded", color = Color.White.copy(alpha = .45f), fontSize = 14.sp)
                        ui.loadMoreError?.let { Text(it, color = ErrorText, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 576.dp)) }
                    }
                }
            }
        }
    }
    LaunchedEffect(active, ui.loading, ui.generation) {
        if (!active || ui.loading || ui.videos.isEmpty()) return@LaunchedEffect
        val index = minOf(ui.lastPlayedIndex, ui.videos.size - 1)
        grid.scrollToItem(index + if (ui.catalogSource == "recent-feed") 1 else 0)
        pendingFocus = index
    }
}

@Composable
private fun RemoteVideoCard(video: YouTubeChannelVideo, focusNow: Boolean, onFocused: () -> Unit, onClick: () -> Unit) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(focusNow) {
        if (!focusNow) return@LaunchedEffect
        withFrameNanos { }
        try { requester.requestFocus() } catch (_: IllegalStateException) {}
        onFocused()
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.focusRequester(requester).border(BorderStroke(if (focused) 4.dp else 1.dp, if (focused) Color.White.copy(alpha = .9f) else Color.White.copy(alpha = .1f)), shape)
        .clip(shape).background(RemoteCardBackground).clickable(interaction, null, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "Play ${video.title}" }.testTag("yt-card:${video.videoId}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            YouTubeArt(video.thumbnailUrl, video.title, Modifier.fillMaxSize().scale(if (focused) 1.03f else 1f), letterSize = 36)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (focused) .35f else .1f)))
            if (focused) Box(Modifier.align(Alignment.Center).size(56.dp).shadow(12.dp, CircleShape).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                YouTubeIcon(YouTubeIcons.play, 24.dp, Color.Black, filled = true, modifier = Modifier.offset(x = 2.dp))
            }
        }
        Column(Modifier.padding(16.dp)) {
            Text(video.title, color = Color.White, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 44.dp))
            Text(YouTubePlayback.publishedLabel(video.publishedAt), color = Color.White.copy(alpha = .5f), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * Locked full-screen playback over the isolated player surface. Touch keeps YouTube's own controls usable and adds
 * only a back button; remotes get the auto-hiding Exit / Full Screen bar.
 */
@Composable
fun NativeYouTubePlayerScreen(ui: YouTubePlayerUi, touch: Boolean, autoplay: Boolean, surface: @Composable (Modifier) -> Unit,
    onExit: () -> Unit, onFullScreen: () -> Unit, onRelated: (YouTubeChannelVideo) -> Unit, onUpNext: (YouTubeShelfVideo) -> Unit) {
    var reveal by remember { mutableIntStateOf(0) }
    var focusControls by remember { mutableIntStateOf(0) }
    val firstControl = remember { FocusRequester() }
    val surfaceFocus = remember { FocusRequester() }
    LaunchedEffect(reveal) {
        if (reveal == 0) return@LaunchedEffect
        delay(YouTubePlayback.CONTROLS_HIDE_MS)
        ui.controlsVisible = false
        try { surfaceFocus.requestFocus() } catch (_: IllegalStateException) {}
    }
    fun revealControls(focusFirst: Boolean) {
        ui.controlsVisible = true
        reveal++
        if (focusFirst) focusControls++
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(surfaceFocus).focusable()
        .onPreviewKeyEvent { event ->
            if (touch || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                event.key == Key.Back || event.key == Key.Escape || event.key == Key.Backspace -> { onExit(); true }
                ui.showRelated || ui.showUpNext -> false
                !ui.controlsVisible -> { revealControls(true); true }
                else -> { revealControls(false); false }
            }
        }
        .semantics { contentDescription = "Playing ${ui.title}" }.testTag("yt-player")) {
        surface(Modifier.fillMaxSize())
        if (touch) {
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(Modifier.padding(start = 16.dp, top = 12.dp).size(60.dp).shadow(14.dp, CircleShape)
                .background(if (pressed) Color.White.copy(alpha = .3f) else Color(0xE010131A), CircleShape)
                .border(1.5.dp, Color.White.copy(alpha = .35f), CircleShape).clip(CircleShape)
                .clickable(interaction, null, onClick = onExit).semantics { contentDescription = "Exit video" }.testTag("yt-exit"), contentAlignment = Alignment.Center) {
                YouTubeIcon(YouTubeIcons.chevronLeft, 34.dp, stroke = 2.4f)
            }
        } else {
            if (!ui.controlsVisible) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { revealControls(true) }
                .semantics { contentDescription = "Show playback controls" })
            val offset by animateFloatAsState(if (ui.controlsVisible) 0f else -1f, tween(200), label = "Controls")
            Row(Modifier.fillMaxWidth().height(80.dp).graphicsLayer { translationY = offset * size.height }
                .background(Color.Black.copy(alpha = .9f)).padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag("yt-controls"),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                var first = true
                fun Modifier.firstFocus(): Modifier = if (first) { first = false; focusRequester(firstControl) } else this
                if (ui.related.isNotEmpty()) YouTubePill("More videos", YouTubeIcons.listVideo, "More videos from this channel",
                    { ui.showRelated = true; ui.controlsVisible = false }, enabled = ui.controlsVisible, modifier = Modifier.firstFocus())
                YouTubePill("Exit", YouTubeIcons.x, "Exit video", onExit, enabled = ui.controlsVisible, modifier = Modifier.firstFocus())
                YouTubePill("Full Screen", YouTubeIcons.maximize, "Play in full screen", { ui.controlsVisible = false; onFullScreen() }, primary = true, enabled = ui.controlsVisible)
            }
            Box(Modifier.fillMaxWidth().padding(top = 80.dp).height(1.dp).graphicsLayer { translationY = offset * 81.dp.toPx() }.background(Color.White.copy(alpha = .1f)))
        }
        if (ui.showRelated && ui.related.isNotEmpty()) RelatedPicker(ui, onRelated)
        if (ui.showUpNext && ui.upNext.isNotEmpty()) YouTubeUpNext(ui, autoplay, onUpNext)
    }
    LaunchedEffect(Unit) { try { surfaceFocus.requestFocus() } catch (_: IllegalStateException) {} }
    LaunchedEffect(focusControls) {
        if (focusControls == 0) return@LaunchedEffect
        withFrameNanos { }
        try { firstControl.requestFocus() } catch (_: IllegalStateException) {}
    }
}


@Composable
private fun RelatedPicker(ui: YouTubePlayerUi, onRelated: (YouTubeChannelVideo) -> Unit) {
    val name = ui.relatedTitle.ifEmpty { ui.playable.title }
    val closeFocus = remember { FocusRequester() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .95f)).pointerInput(Unit) {}
        .semantics { contentDescription = "More videos from $name" }.testTag("yt-related")) {
        val columns = if (maxWidth >= 1024.dp) 4 else if (maxWidth >= 640.dp) 3 else 2
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("More from $name", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
                YouTubePill("Close", YouTubeIcons.x, "Close video picker", { ui.showRelated = false }, modifier = Modifier.focusRequester(closeFocus))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .1f)))
            LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                itemsIndexed(ui.related, key = { _, video -> video.videoId }) { _, video ->
                    val interaction = remember { MutableInteractionSource() }
                    val focused by interaction.collectIsFocusedAsState()
                    val shape = RoundedCornerShape(12.dp)
                    Column(Modifier.border(BorderStroke(if (focused) 4.dp else 1.dp, Color.White.copy(alpha = if (focused) .9f else .1f)), shape).clip(shape)
                        .background(RemoteCardBackground).clickable(interaction, null) { onRelated(video) }
                        .semantics(mergeDescendants = true) { contentDescription = "Play ${video.title}" }) {
                        YouTubeArt(video.thumbnailUrl.ifEmpty { "https://i.ytimg.com/vi/${video.videoId}/hqdefault.jpg" }, video.title, Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
                        Text(video.title, color = Color.White, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { withFrameNanos { }; try { closeFocus.requestFocus() } catch (_: IllegalStateException) {} }
}

/** YouTubeUpNext: a strip along the bottom while the video plays; it fills the screen once the video ends. */
@Composable
private fun YouTubeUpNext(ui: YouTubePlayerUi, autoplay: Boolean, onPlay: (YouTubeShelfVideo) -> Unit) {
    var cancelled by remember { mutableStateOf(false) }
    val cards = ui.upNext.take(YouTubePlayback.UP_NEXT_COUNT)
    val counting = autoplay && ui.ended && !cancelled && cards.isNotEmpty()
    val latestPlay by rememberUpdatedState { onPlay(cards.first()) }
    val ring = remember { Animatable(0f) }
    LaunchedEffect(counting) {
        if (!counting) { ring.snapTo(0f); return@LaunchedEffect }
        ring.snapTo(0f)
        ring.animateTo(1f, tween(YouTubePlayback.AUTOPLAY_SECONDS * 1000, easing = LinearEasing))
        latestPlay()
    }
    val ended = ui.ended
    val dismiss = Modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) { val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); if (event.changes.any { it.pressed }) cancelled = true } }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = if (ended) Alignment.Center else Alignment.BottomCenter) {
        val available = maxWidth
        val base = if (ended) Modifier.fillMaxSize().background(Color.Black.copy(alpha = .86f)).padding(horizontal = 40.dp, vertical = 24.dp)
            else Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .34f to Color.Black.copy(alpha = .9f), 1f to Color.Black.copy(alpha = .9f)))
                .padding(start = 40.dp, end = 40.dp, top = 44.dp, bottom = 18.dp)
        Column(base.then(dismiss).semantics { contentDescription = "Up next" }.testTag("yt-upnext"),
            verticalArrangement = Arrangement.spacedBy(if (ended) 24.dp else 10.dp, Alignment.CenterVertically)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Up next", color = Color.White, fontSize = if (ended) 24.sp else 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                YouTubePill("Close", YouTubeIcons.x, "Close up next", { ui.upNextDismissed = true; ui.showUpNext = false }, minHeight = 48.dp, background = Color.White.copy(alpha = .12f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (ended) Arrangement.spacedBy(20.dp) else Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) {
                val cardWidth = if (ended) (available - 80.dp - 40.dp) / 3 else 210.dp
                cards.forEachIndexed { index, video ->
                    YouTubeVideoCard(video.videoId, video.title, video.channelTitle, null, video.duration, ui.progress[video.videoId], { onPlay(video) },
                        Modifier.width(cardWidth), ring = if (index == 0 && counting) ({ UpNextRing(ring.value, Modifier.align(Alignment.Center)) }) else null)
                }
            }
        }
    }
}

@Composable
private fun UpNextRing(progress: Float, modifier: Modifier) {
    Canvas(modifier.size(56.dp).background(Color.Black.copy(alpha = .55f), CircleShape).testTag("yt-upnext-ring")) {
        val stroke = 3.dp.toPx()
        val inset = size.minDimension * (2f / 36f)
        drawArc(Color.White, -90f, 360f * progress, false, topLeft = Offset(inset, inset),
            size = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2), style = Stroke(stroke))
    }
}
