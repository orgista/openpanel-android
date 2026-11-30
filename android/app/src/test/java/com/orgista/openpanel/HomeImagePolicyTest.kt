package com.orgista.openpanel

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeImagePolicyTest {
    @Test fun wallpaperPreservesEnoughPixelsToCoverTheWindow() {
        assertEquals(1, HomeImagePolicy.sample(4000, 2400, 2560, 1600, true))
        assertEquals(2, HomeImagePolicy.sample(6000, 4000, 2560, 1600, true))
        assertEquals(4, HomeImagePolicy.sample(8000, 2000, 1920, 1080, false))
    }
    @Test fun artworkSamplesLongPanoramasBeforeRasterizing() {
        assertEquals(32, HomeImagePolicy.sample(20000, 1000, 512, 512, false))
        assertEquals(1, HomeImagePolicy.sample(320, 240, 512, 512, false))
    }
}
