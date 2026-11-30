package com.orgista.openpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeArtworkLoaderTest {
    @Test fun artworkAcceptsEncryptedRemoteUrls() {
        assertEquals("https://example.org/cover.jpg", HomeArtworkLoader.model("https://example.org/cover.jpg"))
        assertNull(HomeArtworkLoader.model("http://example.org/cover.jpg"))
    }

    @Test fun artworkDoesNotResolveLegacyWebViewFiles() {
        assertNull(HomeArtworkLoader.model("/_capacitor_file_/data/user/0/com.example/files/photo.jpg"))
        assertNull(HomeArtworkLoader.model("file:///data/user/0/com.example/files/photo.jpg"))
    }
}
