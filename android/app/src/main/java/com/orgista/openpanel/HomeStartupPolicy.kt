package com.orgista.openpanel

object HomeLayoutPolicy {
    fun televisionScale(width: Float) = if (!width.isFinite() || width <= 0f) 1f else minOf(1f, width / 1600f)

    fun columns(width: Float) = if (width < 600f) 4 else kotlin.math.max(1, kotlin.math.floor((width - 48f) / 212f).toInt())

    fun television(systemTv: Boolean, debug: Boolean, width: Int, height: Int) =
        systemTv || debug && width >= 840 && height <= 600 && width > height * 1.7f
}
