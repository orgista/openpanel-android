package com.orgista.openpanel

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser

@Composable
fun HomeBatteryIndicator(level: Int, charging: Boolean, modifier: Modifier) {
    val terminal = remember { PathParser().parsePathString("M27.5 4.5C28.65 4.85 29.25 5.7 29.25 7s-.6 2.15-1.75 2.5V4.5Z").toPath() }
    val bolt = remember { PathParser().parsePathString("M15.3 2.8 10.8 7.5h3l-1.1 3.7 4.5-4.9h-3.05l1.15-3.5Z").toPath() }
    val color = when {
        level < 0 -> Color(0xFF6B7280)
        level >= 40 -> Color.White
        level >= 20 -> Color(0xFFFFD60A)
        else -> Color(0xFFFF453A)
    }
    Canvas(modifier) {
        withTransform({ scale(size.width / 30f, size.height / 14f, pivot = Offset.Zero) }) {
            drawRoundRect(color, Offset(.75f, .75f), Size(25.5f, 12.5f), CornerRadius(3.5f), style = Stroke(1.5f))
            drawPath(terminal, color)
            drawRoundRect(color, Offset(3f, 3f), Size(20.5f * level.coerceIn(0, 100) / 100f, 8f), CornerRadius(1.5f))
            if (charging) {
                drawPath(bolt, Color(0xFF09090B))
                drawPath(bolt, Color.White, style = Stroke(.45f))
            }
        }
    }
}
