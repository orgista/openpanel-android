package com.orgista.openpanel

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** OPDS 1 (Atom) parsing needs android.util.Xml, so its fixture runs on a device. */
@RunWith(AndroidJUnit4::class)
class OpdsParseInstrumentedTest {
    private val atom = """<?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>Sample Library</title>
          <link rel="self" href="/opds" type="application/atom+xml;profile=opds-catalog"/>
          <link rel="next" href="/opds?page=2" type="application/atom+xml;profile=opds-catalog"/>
          <entry><title>Popular</title><id>nav1</id>
            <link rel="subsection" href="/popular" type="application/atom+xml;profile=opds-catalog"/></entry>
          <entry><title>A World of Stories</title><id>urn:book:1</id>
            <author><name>Sample Author</name></author>
            <summary>A sample story.</summary>
            <link rel="http://opds-spec.org/image" href="/covers/1.jpg" type="image/jpeg"/>
            <link rel="http://opds-spec.org/acquisition/open-access" href="/books/1.epub" type="application/epub+zip"/></entry>
          <entry><title>A Loan</title><id>urn:book:2</id>
            <link rel="http://opds-spec.org/acquisition/borrow" href="/loan/2" type="application/epub+zip"/></entry>
        </feed>"""

    @Test fun parsesNavigationEntriesPaginationAndAcquisitionKinds() {
        val page = CatalogPolicy.page(LibraryIo.parseCatalog(atom.toByteArray(), "https://example.org/opds"))
        assertEquals("Sample Library", page.title)
        assertEquals("https://example.org/opds?page=2", page.nextUrl)
        assertEquals(listOf("Popular"), page.navigation.map { it.title })
        assertEquals("https://example.org/popular", page.navigation.single().url)
        assertEquals(listOf("A World of Stories", "A Loan"), page.entries.map { it.title })
        val book = page.entries[0]
        assertEquals(listOf("Sample Author"), book.authors)
        assertEquals("A sample story.", book.summary)
        assertEquals("https://example.org/covers/1.jpg", book.coverUrl)
        assertEquals("https://example.org/books/1.epub", book.acquisitionUrl)
        assertEquals("epub", book.format)
        assertEquals("open-access", book.acquisitionType)
        assertEquals("borrow", page.entries[1].acquisitionType)
    }
}
