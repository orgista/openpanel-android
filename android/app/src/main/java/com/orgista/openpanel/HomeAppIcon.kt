package com.orgista.openpanel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build

object HomeAppIcon {
    fun render(drawable: Drawable): Bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            // Match AppIcon's 150% layers without Android's launcher mask.
            listOfNotNull(drawable.background, drawable.foreground).forEach { layer ->
                layer.setBounds(-64, -64, 320, 320)
                layer.draw(canvas)
            }
        } else {
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.draw(canvas)
        }
    }
}
