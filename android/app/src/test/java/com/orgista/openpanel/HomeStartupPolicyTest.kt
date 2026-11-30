package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test

class HomeStartupPolicyTest {
    @Test fun televisionCanvasMatchesTheWebScaleAndHandlesUnmeasuredWindows() {
        assertEquals(.6f, HomeLayoutPolicy.televisionScale(960f), .0001f)
        for (width in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, 1920f))
            assertEquals(1f, HomeLayoutPolicy.televisionScale(width), 0f)
    }

    @Test fun phoneKeepsFourColumnsAndTvGeometryIsDebugOnly() {
        assertEquals(4, HomeLayoutPolicy.columns(540f))
        assertEquals(5, HomeLayoutPolicy.columns(1280f))
        assertTrue(HomeLayoutPolicy.television(false, true, 960, 540))
        assertFalse(HomeLayoutPolicy.television(false, false, 960, 540))
        assertFalse(HomeLayoutPolicy.television(false, true, 1280, 800))
        assertFalse(HomeLayoutPolicy.television(false, true, 540, 1200))
        assertTrue(HomeLayoutPolicy.television(true, false, 960, 540))
    }
}
