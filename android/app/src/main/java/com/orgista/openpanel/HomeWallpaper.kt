package com.orgista.openpanel

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.sqrt

@Composable
fun HomeWallpaper(id: String) {
    if (id != "mist") {
        Box(Modifier.fillMaxSize().background(wallpaperBrush(id)))
        return
    }
    val blur = (homeWindowSize().width * .0566f / 1.24f).dp
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { scaleX = 1.24f; scaleY = 1.24f }.blur(blur, BlurredEdgeTreatment.Unbounded)) {
            listOf(Triple(.45f, .95f, Color(0xFF49443E)), Triple(.85f, .45f, Color(0xFF23413F)), Triple(.15f, .22f, Color(0xFF304052))).forEach { (x, y, color) ->
                val center = Offset(size.width * x, size.height * y)
                val radiusX = max(x, 1 - x) * size.width * sqrt(2f) * .6f
                val radiusY = max(y, 1 - y) * size.height * sqrt(2f) * .6f
                scale(1f, radiusY / radiusX, center) {
                    drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center, radiusX), radiusX, center)
                }
            }
        }
    }
}
