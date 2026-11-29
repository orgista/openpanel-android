package com.orgista.openpanel.e2e

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Perceptual comparison of a native capture with its WebView reference. Both images are reduced to the
 * reference's aspect at [WIDTH] px, converted to luminance and compared with SSIM over 8 px windows, so
 * anti-aliasing, font hinting and small offsets count for little while layout, size and colour blocks count
 * for a lot. The score is 1 - SSIM: 0 means identical, values near 1 mean unrelated images.
 */
object VisualDiff {
    const val WIDTH = 320
    private const val WINDOW = 8
    private const val C1 = 6.5025 // (0.01 * 255)^2
    private const val C2 = 58.5225 // (0.03 * 255)^2

    class Result(@JvmField val score: Double, @JvmField val sideBySide: Bitmap)

    @JvmStatic fun compare(native: Bitmap, reference: Bitmap): Result {
        val height = (WIDTH * reference.height.toDouble() / reference.width).roundToInt().coerceAtLeast(WINDOW)
        val a = luminance(Bitmap.createScaledBitmap(reference, WIDTH, height, true))
        val b = luminance(Bitmap.createScaledBitmap(native, WIDTH, height, true))
        val (score, heat) = ssim(a, b, WIDTH, height)
        return Result(1.0 - score, sideBySide(reference, native, heat, WIDTH, height))
    }

    private fun luminance(bitmap: Bitmap): DoubleArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return DoubleArray(pixels.size) { i ->
            val c = pixels[i]
            0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
        }
    }

    /** Mean SSIM over non-overlapping windows, plus one dissimilarity value per window for the heat map. */
    private fun ssim(a: DoubleArray, b: DoubleArray, width: Int, height: Int): Pair<Double, Array<DoubleArray>> {
        val rows = height / WINDOW
        val columns = width / WINDOW
        val heat = Array(rows) { DoubleArray(columns) }
        var total = 0.0
        for (row in 0 until rows) for (column in 0 until columns) {
            var sumA = 0.0; var sumB = 0.0
            for (y in 0 until WINDOW) for (x in 0 until WINDOW) {
                val i = (row * WINDOW + y) * width + column * WINDOW + x
                sumA += a[i]; sumB += b[i]
            }
            val n = (WINDOW * WINDOW).toDouble()
            val meanA = sumA / n; val meanB = sumB / n
            var varA = 0.0; var varB = 0.0; var cov = 0.0
            for (y in 0 until WINDOW) for (x in 0 until WINDOW) {
                val i = (row * WINDOW + y) * width + column * WINDOW + x
                val da = a[i] - meanA; val db = b[i] - meanB
                varA += da * da; varB += db * db; cov += da * db
            }
            varA /= n - 1; varB /= n - 1; cov /= n - 1
            val value = ((2 * meanA * meanB + C1) * (2 * cov + C2)) /
                ((meanA * meanA + meanB * meanB + C1) * (varA + varB + C2))
            heat[row][column] = 1.0 - value
            total += value
        }
        return total / (rows * columns) to heat
    }

    /** Reference, native and a red heat map of the dissimilar windows, side by side at the reference's height. */
    private fun sideBySide(reference: Bitmap, native: Bitmap, heat: Array<DoubleArray>, width: Int, height: Int): Bitmap {
        val panelHeight = minOf(reference.height, 900)
        val panelWidth = (panelHeight * reference.width.toDouble() / reference.height).roundToInt()
        val gap = 16
        val out = Bitmap.createBitmap(panelWidth * 3 + gap * 2, panelHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(32, 32, 36))
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(reference, null, Rect(0, 0, panelWidth, panelHeight), paint)
        canvas.drawBitmap(native, null, Rect(panelWidth + gap, 0, panelWidth * 2 + gap, panelHeight), paint)
        val map = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val reduced = Bitmap.createScaledBitmap(native, width, height, true)
        for (y in 0 until height) for (x in 0 until width) {
            val c = reduced.getPixel(x, y)
            val grey = (Color.red(c) * .3 + Color.green(c) * .59 + Color.blue(c) * .11).roundToInt() / 3
            val d = heat.getOrNull(y / WINDOW)?.getOrNull(x / WINDOW) ?: 0.0
            val red = (grey + abs(d).coerceAtMost(1.0) * 255).roundToInt().coerceAtMost(255)
            map.setPixel(x, y, Color.rgb(red, grey, grey))
        }
        canvas.drawBitmap(map, null, Rect((panelWidth + gap) * 2, 0, panelWidth * 3 + gap * 2, panelHeight), paint)
        return out
    }
}
