package com.orgista.openpanel

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HomeShelfTileContent(tile: HomeTile, art: Bitmap?, television: Boolean) {
    val portrait = tile.kind == "library"
    val channel = !television && tile.kind in setOf("channel", "link", "learning")
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (channel) Alignment.CenterHorizontally else Alignment.Start) {
        val bounds = when {
            portrait -> Modifier.fillMaxWidth().aspectRatio(.7f)
            channel -> Modifier.size(96.dp)
            television -> Modifier.fillMaxWidth().aspectRatio(288f / 176f)
            else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        }
        val colors = if (!television && portrait) listOf(Color(0xFF292929), Color(0xFF292929)) else homeContentGradient(tile, television)
        Box(bounds.background(Brush.linearGradient(colors), RoundedCornerShape(if (television) 8.dp else if (channel) 48.dp else 16.dp))) {
            if (television && tile.kind == "app") {
                if (tile.icon != null) Image(tile.icon.asImageBitmap(), null, Modifier.align(Alignment.Center).size(80.dp).offset(y = (-20).dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Fit)
                else Text(tile.title.trim().take(1).uppercase(), color = Color.White, fontSize = 32.sp, modifier = Modifier.align(Alignment.Center).offset(y = (-20).dp))
            } else if (television && tile.kind == "channel") HomeArtwork(tile, art, Modifier.size(80.dp).align(Alignment.Center).offset(y = (-20).dp), symbolSize = 40.dp, cornerRadius = 16.dp, contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
            else HomeArtwork(tile, art, Modifier.fillMaxSize(),
                symbolSize = if (portrait) 64.dp else 40.dp, symbolOffset = if (portrait) (-28).dp else 0.dp, cornerRadius = if (television) 8.dp else if (channel) null else 16.dp)
            if (tile.kind == "video") {
                tile.duration?.takeIf { it > 0 }?.let { seconds ->
                    Text(durationLabel(seconds), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(alpha = .72f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                }
                if (tile.progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(tile.progress).height(3.dp).background(Color(0xFF7DD3FC)))
            }
            if (television) {
                Box(Modifier.fillMaxWidth().height(80.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .9f)))))
                Text(tile.title, style = WallpaperText, fontSize = 14.sp, lineHeight = 17.5.sp, fontWeight = FontWeight.Medium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(12.dp))
            }
        }
        if (!television) Text(tile.title, style = WallpaperText, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
            maxLines = if (channel || portrait) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = if (channel) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth().padding(top = if (channel || portrait) 8.dp else 10.dp))
        if (!television && tile.subtitle.isNotEmpty()) Text(tile.subtitle, style = WallpaperText, color = Color.White.copy(alpha = .92f), fontSize = 13.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

fun durationLabel(seconds: Int): String = if (seconds >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)

private val youtubeShelfGradients = listOf(
    0xFFDC2626 to 0xFF450A0A, 0xFF1D4ED8 to 0xFF172554,
    0xFF7C3AED to 0xFF3B0764, 0xFF0891B2 to 0xFF164E63,
    0xFFD97706 to 0xFF78350F, 0xFF059669 to 0xFF064E3B,
    0xFFEA580C to 0xFF7C2D12, 0xFFDB2777 to 0xFF831843,
)

fun homeContentGradient(sourceId: String): List<Color> {
    val index = (kotlin.math.abs(sourceId.hashCode().toLong()) % youtubeShelfGradients.size).toInt()
    val (start, end) = youtubeShelfGradients[index]
    return listOf(Color(start), Color(end))
}

fun homeContentGradient(tile: HomeTile, television: Boolean = true): List<Color> = when {
    television && tile.kind == "app" -> homeContentGradient(tile.packageName ?: tile.id)
    television && tile.action is HomeAction.YouTube -> homeContentGradient(tile.action.source.sourceId)
    tile.symbol == "catalog" -> listOf(Color(0xFF0F766E), Color(0xFF042F2E))
    tile.symbol == "audio" -> listOf(Color(0xFF7C3AED), Color(0xFF2E1065))
    tile.symbol == "library" -> listOf(Color(0xFF2563EB), Color(0xFF172554))
    else -> listOf(Color.White.copy(alpha = .08f), Color.White.copy(alpha = .08f))
}
