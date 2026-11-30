package com.orgista.openpanel

import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val SessionTextStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal,
    letterSpacing = 0.sp, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None, LineHeightStyle.Mode.Fixed), platformStyle = PlatformTextStyle(includeFontPadding = false))
val PinMaterial = Color(0xFF1C1C1E).copy(alpha = .72f)
val PinHairline = Color.White.copy(alpha = .08f)

/** CSS Mist fields: expanded 12%, blurred 5.66cqw, then the lock's blur/brightness/scale. */
@Composable
fun SessionWallpaper(wallpaperId: String?, modifier: Modifier = Modifier, locked: Boolean = true) {
    if (wallpaperId != "mist") {
        Box(modifier.fillMaxSize().then(if (wallpaperId == null) Modifier.background(Color.Black)
            else Modifier.background(wallpaperBrush(wallpaperId)).then(if (locked) Modifier.background(Color.Black.copy(alpha = .5f)) else Modifier)))
        return
    }
    val width = homeWindowSize().width
    Box(modifier.fillMaxSize().graphicsLayer {
        scaleX = if (locked) 1.08f else 1f
        scaleY = scaleX
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val color = android.graphics.ColorMatrix().apply { setSaturation(if (locked) 1.1f else 1f) }
            if (locked) color.postConcat(android.graphics.ColorMatrix().apply { setScale(.5f, .5f, .5f, 1f) })
            renderEffect = android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(color)).asComposeRenderEffect()
        }
    }.blur((if (locked) 22 else 28).dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
        .clipToBounds().background(Color(0xFF0B0D12))) {
        Canvas(Modifier.fillMaxSize().blur((width * .0566f).dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
            .drawWithCache {
                val fieldWidth = size.width * 1.24f
                val fieldHeight = size.height * 1.24f
                val paint = android.graphics.Paint()
                val fields = listOf(Triple(.45f, .95f, 0xFF49443E.toInt()), Triple(.85f, .45f, 0xFF23413F.toInt()), Triple(.15f, .22f, 0xFF304052.toInt()))
                val shaders = fields.map { (x, y, color) ->
                    RadialGradient(0f, 0f, 1f, intArrayOf(color, color and 0x00FFFFFF), floatArrayOf(0f, .6f), Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(Matrix().apply {
                            setScale(maxOf(x, 1 - x) * fieldWidth * 1.41421356f, maxOf(y, 1 - y) * fieldHeight * 1.41421356f)
                            postTranslate(x * fieldWidth - size.width * .12f, y * fieldHeight - size.height * .12f)
                        })
                    }
                }
                onDrawBehind {
                    drawRect(Color(0xFF0B0D12))
                    drawIntoCanvas { canvas -> shaders.forEach { paint.shader = it; canvas.nativeCanvas.drawRect(-size.width, -size.height, size.width * 2, size.height * 2, paint) } }
                }
            }) { }
        if (locked && android.os.Build.VERSION.SDK_INT < 31) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)))
    }
}

@Composable
fun PinWallpaperBackdrop(wallpaperId: String?, scroll: ScrollState) {
    val window = homeWindowSize()
    var position by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds().onGloballyPositioned { position = it.positionInRoot() }) {
        Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
            .offset { IntOffset((-position.x).roundToInt(), (-position.y).roundToInt()) }
            .requiredSize(window.width.dp, window.height.dp).graphicsLayer {
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    val saturation = android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(
                        android.graphics.ColorMatrix().apply { setSaturation(1.8f) }))
                    renderEffect = android.graphics.RenderEffect.createChainEffect(saturation,
                        android.graphics.RenderEffect.createBlurEffect(40.dp.toPx(), 40.dp.toPx(), Shader.TileMode.CLAMP)).asComposeRenderEffect()
                }
            }.background(Color.Black)) {
            SessionWallpaper(wallpaperId, Modifier.offset { IntOffset(0, -scroll.value) })
        }
    }
}
