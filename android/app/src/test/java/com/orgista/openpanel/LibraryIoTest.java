package com.orgista.openpanel;

import org.junit.Test;
import static org.junit.Assert.*;

public class LibraryIoTest {
    @Test public void rejectsPortalPagesAndRedirectedLcpLicenses() {
        for (String type : new String[] { "text/html", "text/plain; charset=utf-8", "application/json", "application/vnd.readium.lcp.license.v1.0+json" }) {
            assertThrows(IllegalArgumentException.class, () -> LibraryIo.downloadMediaType("application/epub+zip", type, "https://example.org/book"));
        }
        assertThrows(IllegalArgumentException.class, () -> LibraryIo.downloadMediaType("application/epub+zip", "application/octet-stream", "https://example.org/loan.lcpl"));
    }

    @Test public void keepsRequestedFormatForGenericBinaryDownloads() {
        assertEquals("application/pdf", LibraryIo.downloadMediaType("application/pdf", "application/octet-stream", "https://example.org/book"));
        assertEquals("application/pdf", LibraryIo.downloadMediaType("application/pdf", null, "https://example.org/book"));
        assertEquals("audio/mpeg", LibraryIo.downloadMediaType("application/epub+zip", "audio/mpeg", "https://example.org/book"));
    }
}
