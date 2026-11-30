package com.orgista.openpanel.e2e

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualDiffTest {
    private fun solid(color: Int) = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun identicalImagesHaveZeroDifference() {
        val bitmap = solid(Color.DKGRAY)
        assertEquals(0.0, VisualDiff.compare(bitmap, bitmap).score, 0.000001)
    }

    @Test fun changedScreenFailsAndProducesThreePanels() {
        val result = VisualDiff.compare(solid(Color.BLACK), solid(Color.WHITE))
        assertTrue(result.score > 0.9)
        assertEquals(320 * 3 + 32, result.sideBySide.width)
        assertEquals(200, result.sideBySide.height)
    }
}
