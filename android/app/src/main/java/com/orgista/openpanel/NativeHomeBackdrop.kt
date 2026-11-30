package com.orgista.openpanel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View

object NativeHomeBackdrop {
    fun capture(view: View): Bitmap? {
        val config = view.resources.configuration
        val television = config.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        if (!HomeLayoutPolicy.television(television, BuildConfig.DEBUG, config.screenWidthDp, config.screenHeightDp) || view.width <= 0 || view.height <= 0) return null
        val scale = minOf(1f, 1920f / view.width)
        return try {
            Bitmap.createBitmap((view.width * scale).toInt().coerceAtLeast(1), (view.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                val canvas = Canvas(it)
                canvas.scale(scale, scale)
                view.draw(canvas)
            }
        } catch (error: RuntimeException) {
            // GPU-backed layers may not support a software snapshot.
            android.util.Log.w("OpenPanel", "Parent prompt backdrop unavailable", error)
            null
        } catch (error: OutOfMemoryError) {
            android.util.Log.w("OpenPanel", "Parent prompt backdrop unavailable", error)
            null
        }
    }
}
