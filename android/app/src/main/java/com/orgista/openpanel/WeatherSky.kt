package com.orgista.openpanel

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.cos
import kotlin.math.sin

// Port of WeatherSky / WeatherGlyph in src/app/components/Weather.tsx with the rules in src/styles/touch.css.

private data class SkyColors(val top: Color, val bottom: Color)
private fun sky(top: Long, bottom: Long) = SkyColors(Color(top), Color(bottom))
private val skies = mapOf(
    "clear" to mapOf(SkyPhase.Day to sky(0xFF2C78CF, 0xFF7FB7EA), SkyPhase.Dawn to sky(0xFF3C5797, 0xFFE9A27C), SkyPhase.Dusk to sky(0xFF38397A, 0xFFDF7F69), SkyPhase.Night to sky(0xFF08122D, 0xFF1C2C55)),
    "grey" to mapOf(SkyPhase.Day to sky(0xFF5C7187, 0xFF9CABBC), SkyPhase.Dawn to sky(0xFF575E79, 0xFFB39A93), SkyPhase.Dusk to sky(0xFF4A4C67, 0xFF9F8389), SkyPhase.Night to sky(0xFF171E2D, 0xFF2B3445)),
    "rain" to mapOf(SkyPhase.Day to sky(0xFF36434F, 0xFF627385), SkyPhase.Dawn to sky(0xFF3B4256, 0xFF776C71), SkyPhase.Dusk to sky(0xFF33374A, 0xFF6B5F6E), SkyPhase.Night to sky(0xFF0C1119, 0xFF1D2532)),
)
private fun tone(c: WeatherCondition) = when (c) {
    WeatherCondition.Clear, WeatherCondition.Partly -> "clear"
    WeatherCondition.Cloudy, WeatherCondition.Fog, WeatherCondition.Snow -> "grey"
    else -> "rain"
}
private fun cloudCount(c: WeatherCondition) = when (c) {
    WeatherCondition.Clear, WeatherCondition.Fog -> 0
    WeatherCondition.Partly, WeatherCondition.Drizzle, WeatherCondition.Snow -> 2
    WeatherCondition.Cloudy -> 4
    else -> 3
}
private fun drops(c: WeatherCondition): Pair<Int, Float>? = when (c) {
    WeatherCondition.Drizzle -> 12 to 1.8f; WeatherCondition.Rain -> 22 to 1.1f
    WeatherCondition.Heavy -> 30 to .75f; WeatherCondition.Thunder -> 24 to .9f; else -> null
}
private data class Cloud(val top: Float, val left: Float, val width: Float, val opacity: Float, val seconds: Float)
private val closedClouds = listOf(Cloud(.06f, .52f, 220f, .9f, 38f), Cloud(.30f, .08f, 260f, .7f, 52f), Cloud(-.06f, .28f, 320f, .6f, 44f), Cloud(.50f, .66f, 240f, .75f, 60f))
private val openClouds = listOf(Cloud(-.03f, .34f, 300f, .8f, 44f), Cloud(.02f, .54f, 240f, .85f, 38f), Cloud(-.01f, .72f, 280f, .65f, 52f), Cloud(.01f, .16f, 220f, .6f, 60f))
private const val OPEN_DENSITY = 3
private fun scatter(index: Int, step: Int) = (index * step + 7) % 100

private val cloudPath = PathParser().parsePathString("M26 52h70a18 18 0 0 0 2-36 26 26 0 0 0-48-6A20 20 0 0 0 22 22a15 15 0 0 0 4 30z").toPath()
private val moonPath = PathParser().parsePathString("M26 6a16 16 0 1 0 14 22A13 13 0 1 1 26 6z").toPath()
private val boltPath = PathParser().parsePathString("M24 0 8 52h12L12 100 34 38H21L30 0z").toPath()

private val cloudEasing = CubicBezierEasing(.42f, 0f, .58f, 1f)
/** CSS `ease-in-out infinite alternate`: 0 → 1 → 0 over two periods. */
private fun alternate(t: Float, seconds: Float): Float {
    val p = (t / seconds) % 2f
    val wrapped = if (p < 0) p + 2f else p
    return cloudEasing.transform(if (wrapped <= 1f) wrapped else 2f - wrapped)
}
private fun cycle(t: Float, seconds: Float): Float { val p = (t / seconds) % 1f; return if (p < 0) p + 1f else p }
private fun flash(t: Float): Float {
    val p = cycle(t, 9f) * 100f
    return when {
        p < 86f -> 0f; p < 87f -> .9f * (p - 86f); p < 88f -> .9f + (.15f - .9f) * (p - 87f)
        p < 89.5f -> .15f + (.7f - .15f) * (p - 88f) / 1.5f; p < 92f -> .7f * (1f - (p - 89.5f) / 2.5f); else -> 0f
    }.coerceIn(0f, 1f)
}

/**
 * Animated sky. [open] is the Home card variant (taller box, masked fade, more rain, clouds along the top edge);
 * the forecast sheet header uses the plain one. When [animate] is false everything holds the reduced-motion layout.
 */
@Composable
fun WeatherSkyCanvas(condition: WeatherCondition, phase: SkyPhase, open: Boolean, animate: Boolean, modifier: Modifier) {
    val seconds = if (animate) rememberInfiniteTransition(label = "Weather sky")
        .animateFloat(0f, 3600f, infiniteRepeatable(tween(3_600_000, easing = LinearEasing)), label = "Sky clock") else remember { mutableFloatStateOf(0f) }
    val colors = skies.getValue(tone(condition)).getValue(phase)
    val celestial = condition == WeatherCondition.Clear || condition == WeatherCondition.Partly
    val night = phase == SkyPhase.Night
    val twilight = phase == SkyPhase.Dawn || phase == SkyPhase.Dusk
    val crowd = if (open) OPEN_DENSITY else 1
    val cloudColors = when {
        night -> Color(0xFF5A6378) to Color(0xFF343B4C)
        tone(condition) == "grey" -> Color(0xFFD6DDE6) to Color(0xFF9AA6B5)
        tone(condition) == "rain" -> Color(0xFF9BA5B2) to Color(0xFF646E7C)
        else -> Color.White to Color(0xFFC7D3E2)
    }
    Box(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val d = density
        val bounds = cloudPath.getBounds()
        val cloudBrush = Brush.verticalGradient(.3f to cloudColors.first, 1f to cloudColors.second, startY = bounds.top, endY = bounds.bottom)
        val background = if (open) Brush.verticalGradient(0f to colors.top.copy(alpha = .36f), .46f to colors.bottom.copy(alpha = .16f), .78f to Color.Transparent)
            else Brush.verticalGradient(listOf(colors.top.copy(alpha = .42f), colors.bottom.copy(alpha = .30f)))
        val mask = Brush.verticalGradient(.4f to Color.Black, .66f to Color.Black.copy(alpha = .45f), 1f to Color.Transparent)
        val center = Offset(size.width * .3f + 130 * d, (if (twilight) 200f else if (open) 70f else 34f) * d)
        val disc = Color(if (twilight) 0xFFFFE2B4 else 0xFFFFF6D6)
        val glow = Color(if (twilight) 0xFFFFA06E else 0xFFFFE096)
        val sun = Brush.radialGradient(0f to disc.copy(alpha = .95f), .15f to disc.copy(alpha = .95f), .24f to glow.copy(alpha = .42f), .66f to glow.copy(alpha = 0f), center = center, radius = 184 * d)
        val clouds = (if (open) openClouds else closedClouds).take(cloudCount(condition))
        val (dropCount, dropSeconds) = drops(condition)?.let { (it.first * crowd) to it.second } ?: (0 to 0f)
        val dropLength = (if (open) 30f else 20f).let { base -> when (condition) { WeatherCondition.Drizzle -> if (open) 16f else 11f; WeatherCondition.Heavy -> if (open) 40f else 26f; else -> base } }
        val dropWidth = if (open) (if (condition == WeatherCondition.Drizzle) 2f else 2.5f) else (if (condition == WeatherCondition.Drizzle) 1.5f else 2f)
        val dropEnd = if (open) Color(225, 238, 255, 204) else Color(220, 235, 255, 153)
        onDrawWithContent {
            val t = seconds.value
            val w = size.width; val h = size.height
            drawRect(background)
            if (celestial && !night) {
                drawCircle(sun, 130 * d, center)
                val spin = if (animate) (t / 120f % 1f) * 360f else 0f
                repeat(12) { i ->
                    val angle = (i * 30 + spin) * Math.PI.toFloat() / 180
                    val unit = Offset(sin(angle), -cos(angle))
                    drawLine(Color(0xFFFFFAE1).copy(alpha = .22f), center + unit * (80.6f * d), center + unit * (119.6f * d), 9.1f * d, cap = StrokeCap.Round)
                }
            }
            if (celestial && night) {
                repeat(if (condition == WeatherCondition.Clear) 14 else 6) { i ->
                    val alpha = if (animate) .25f + .75f * alternate(t + i * .7f, 2.5f + i % 3) else .8f
                    drawCircle(Color.White.copy(alpha = alpha), 1.5f * d, Offset(scatter(i, 37) / 100f * w + 1.5f * d, scatter(i, 23) * .7f / 100f * h + 1.5f * d))
                }
                drawCircle(Brush.radialGradient(0f to Color(0xFFF2F0E6).copy(alpha = .35f), 1f to Color.Transparent, center = Offset(w * .42f + 26 * d, 18 * d + 26 * d), radius = 40 * d), 40 * d, Offset(w * .42f + 26 * d, 18 * d + 26 * d))
                withTransform({ translate(w * .42f, 18 * d); scale(52 * d / 48, 52 * d / 48, pivot = Offset.Zero) }) { drawPath(moonPath, Color(0xFFF2F0E6)) }
            }
            if (condition == WeatherCondition.Fog) listOf(10, 40, 68).forEachIndexed { i, top ->
                val shift = (alternate(t + i * 5f, 18f + i * 7f) * 2f - 1f) * .1f * (w * 1.6f)
                drawOval(Brush.horizontalGradient(0f to Color.Transparent, .25f to Color(226, 231, 238, 128), .55f to Color(226, 231, 238, 51), .8f to Color(226, 231, 238, 128), 1f to Color.Transparent,
                    startX = -w * .3f + shift, endX = w * 1.3f + shift), Offset(-w * .3f + shift, h * top / 100f), Size(w * 1.6f, h * .34f), alpha = .55f)
            }
            clouds.forEachIndexed { i, cloud ->
                val drift = if (animate) alternate(t + i * 9f, cloud.seconds) * 70f else 0f
                val scale = cloud.width * d / 120f
                withTransform({ translate(w * cloud.left + drift * d, h * cloud.top); scale(scale, scale, pivot = Offset.Zero) }) { clipRect(0f, 0f, 120f, 60f) { drawPath(cloudPath, cloudBrush, alpha = cloud.opacity) } }
            }
            repeat(dropCount) { i ->
                val duration = dropSeconds * (1 + i % 4 * .12f)
                val x = scatter(i, 41) / 100f * w
                val travelX = if (open) -96f else -48f; val travelY = if (open) 560f else 280f
                val p = if (animate) cycle(t + (i * .23f) % dropSeconds, duration) else 0f
                val y = if (animate) -30f * d + travelY * d * p else scatter(i, 29) * .9f / 100f * h
                val dx = if (animate) travelX * d * p else 0f
                withTransform({ translate(x + dx, y); rotate(10f, Offset.Zero) }) {
                    drawRoundRect(Brush.verticalGradient(listOf(Color(255, 255, 255, 0), dropEnd), startY = 0f, endY = dropLength * d), size = Size(dropWidth * d, dropLength * d),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(d), alpha = if (condition == WeatherCondition.Drizzle && !open) .7f else 1f)
                }
            }
            if (condition == WeatherCondition.Snow) repeat(18 * crowd) { i ->
                val duration = (7 + i % 5).toFloat()
                val x = scatter(i, 43) / 100f * w
                val diameter = ((if (open) 5 else 4) + i % 4) * d
                val p = if (animate) cycle(t + i * .6f, duration) else 0f
                val (mx, my, ex, ey) = if (open) listOf(16f, 250f, -8f, 520f) else listOf(14f, 120f, -6f, 250f)
                val dx: Float; val dy: Float
                if (p < .5f) { dx = mx * p * 2; dy = my * p * 2 } else { dx = mx + (ex - mx) * (p - .5f) * 2; dy = my + (ey - my) * (p - .5f) * 2 }
                val y = if (animate) -12f * d + dy * d else scatter(i, 31) * .9f / 100f * h
                drawCircle(Color.White.copy(alpha = .9f), diameter / 2, Offset(x + (if (animate) dx * d else 0f) + diameter / 2, y + diameter / 2))
            }
            if (condition == WeatherCondition.Thunder) {
                val level = if (animate) flash(t) else 0f
                drawRect(Color(235, 240, 255, 140), alpha = level)
                val boltHeight = h * .7f
                val s = minOf(34 * d / 40f, boltHeight / 100f)
                withTransform({ translate(w * .3f + (34 * d - 40 * s) / 2, (boltHeight - 100 * s) / 2); scale(s, s, pivot = Offset.Zero) }) { drawPath(boltPath, Color(0xFFFFF6CF), alpha = level) }
            }
            if (open) drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }) {}
}

/** Condition glyph, 24 unit view box scaled to [size] (WeatherGlyph). */
@Composable
fun WeatherGlyph(condition: WeatherCondition, night: Boolean, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val cloud = remember { PathParser().parsePathString("M7 19h10a4 4 0 0 0 .6-7.96A5.5 5.5 0 0 0 7.1 9.6 4.75 4.75 0 0 0 7 19z").toPath() }
    val moon = remember { PathParser().parsePathString("M13 3.5a8 8 0 1 0 7.5 10.5A6.5 6.5 0 1 1 13 3.5z").toPath() }
    val bolt = remember { PathParser().parsePathString("M13 15.5 10 20h2.5l-1.5 3.5 4-5h-2.5l1.5-3z").toPath() }
    Canvas(modifier.size(size)) {
        val u = this.size.width / 24f
        val yellow = Color(0xFFFFD60A); val blue = Color(0xFF64D2FF)
        fun DrawScope.celestial() {
            if (night) drawPath(moon, Color(0xFFEEF0F6))
            else {
                drawCircle(yellow, 4.5f, Offset(12f, 12f))
                drawCircle(yellow, 4.5f, Offset(12f, 12f), style = Stroke(1.8f))
                repeat(8) { i -> rotate(i * 45f, Offset(12f, 12f)) { drawLine(yellow, Offset(12f, 2f), Offset(12f, 4.5f), 1.8f, StrokeCap.Round) } }
            }
        }
        withTransform({ scale(u, u, pivot = Offset.Zero) }) {
            if (condition == WeatherCondition.Clear) celestial()
            if (condition == WeatherCondition.Partly) withTransform({ translate(-3f, -3f); scale(.75f, .75f, pivot = Offset.Zero) }) { celestial() }
            if (condition == WeatherCondition.Fog) listOf(8f, 12f, 16f).forEach { y ->
                drawLine(Color.White, Offset(if (y == 12f) 5f else 3f, y), Offset(if (y == 12f) 21f else 19f, y), 1.8f, StrokeCap.Round)
            } else if (condition != WeatherCondition.Clear) {
                val partlyOrCloudy = condition == WeatherCondition.Partly || condition == WeatherCondition.Cloudy
                withTransform({ translate(if (partlyOrCloudy) 1f else 0f, if (partlyOrCloudy) 1f else -3f) }) { drawPath(cloud, Color.White) }
            }
            val falling = when (condition) { WeatherCondition.Drizzle -> 2; WeatherCondition.Rain -> 3; WeatherCondition.Heavy -> 4; else -> 0 }
            repeat(falling) { i ->
                val x = 12f - (falling - 1) * 2 + i * 4
                drawLine(blue, Offset(x, 18.5f), Offset(x - 1.2f, if (falling > 3) 23f else 21.5f), 1.6f, StrokeCap.Round)
            }
            if (condition == WeatherCondition.Snow) listOf(8f, 12f, 16f).forEachIndexed { i, x -> drawCircle(Color.White, 1.2f, Offset(x, if (i == 1) 21.5f else 19.5f)) }
            if (condition == WeatherCondition.Thunder) drawPath(bolt, yellow)
        }
    }
}
