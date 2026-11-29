package com.orgista.openpanel

object HomeImagePolicy {
    fun sample(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int, cover: Boolean): Int {
        var sample = 1
        while (true) {
            val nextWidth = sourceWidth / (sample * 2)
            val nextHeight = sourceHeight / (sample * 2)
            val tooLarge = if (cover) nextWidth >= width && nextHeight >= height else nextWidth >= width || nextHeight >= height
            if (!tooLarge) return sample
            sample *= 2
        }
    }
}
