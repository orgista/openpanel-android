package com.orgista.openpanel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeCatalogTest {
    private val opds2 = """
        {"metadata":{"title":"Sample Library"},
         "navigation":[{"title":"New","href":"/new","rel":"http://opds-spec.org/sort/new"},{"href":"relative"}],
         "publications":[
           {"metadata":{"identifier":"urn:one","title":"A World of Stories","author":[{"name":"Sample Author"},"Second Author"],"description":"A sample story."},
            "links":[{"rel":"http://opds-spec.org/acquisition/open-access","href":"/books/one.epub","type":"application/epub+zip"},
                     {"rel":"http://opds-spec.org/image","href":"covers/one.jpg"}]},
           {"metadata":{"identifier":"urn:two","title":"Loan"},
            "links":[{"rel":"http://opds-spec.org/acquisition/borrow","href":"/loan/two","type":"application/epub+zip"}]},
           {"metadata":{"identifier":"urn:three","title":"Insecure"},"links":[{"rel":"http://opds-spec.org/acquisition","href":"http://example.org/three.epub","type":"application/epub+zip"}]}
         ],
         "links":[{"rel":"self","href":"/feed"},{"rel":["next"],"href":"/feed?page=2"}]}
    """.trimIndent()

    @Test fun parsesOpds2Fixture() {
        val page = CatalogPolicy.page(LibraryIo.parseCatalog(opds2.toByteArray(), "https://example.org/feed"))
        assertEquals("Sample Library", page.title)
        assertEquals("https://example.org/feed", page.url)
        assertEquals("https://example.org/feed?page=2", page.nextUrl)
        assertEquals(listOf("https://example.org/new", "https://example.org/relative"), page.navigation.map { it.url })
        assertEquals("Catalog section", page.navigation[1].title)
        val one = page.entries[0]
        assertEquals("urn:one", one.id)
        assertEquals(listOf("Sample Author", "Second Author"), one.authors)
        assertEquals("A sample story.", one.summary)
        assertEquals("https://example.org/books/one.epub", one.acquisitionUrl)
        assertEquals("https://example.org/covers/one.jpg", one.coverUrl)
        assertEquals("epub", one.format)
        assertEquals("open-access", one.acquisitionType)
        assertEquals("borrow", page.entries[1].acquisitionType)
        assertNull("only HTTPS acquisition links are kept", page.entries[2].acquisitionUrl)
    }

    @Test fun rejectsNonOpdsBodies() {
        assertThrows(IllegalArgumentException::class.java) { LibraryIo.parseCatalog("<html".replace("<", "x").toByteArray(), "https://example.org") }
    }

    @Test fun nullJsonFieldsStayNull() {
        val entry = CatalogPolicy.page(JSONObject("""{"title":"T","url":"https://a.org","entries":[{"id":"1","title":"X","authors":[],"summary":null,"coverUrl":null,"acquisitionUrl":null,"format":null}],"navigation":[],"nextUrl":null}""")).entries.single()
        assertNull(entry.summary); assertNull(entry.coverUrl); assertNull(entry.acquisitionUrl); assertNull(entry.format)
    }

    @Test fun displayHelpersMatchTheWebView() {
        assertEquals("gutenberg.org", CatalogPolicy.siteName("https://www.gutenberg.org/ebooks.opds/"))
        assertEquals("not a url", CatalogPolicy.siteName("not a url"))
        assertEquals("Unknown author", CatalogPolicy.authors(emptyList()))
        assertEquals("A, B", CatalogPolicy.authors(listOf("A", "B")))
        assertTrue(CatalogPolicy.licensed(CatalogEntry("1", "t", acquisitionType = "borrow", acquisitionUrl = "https://a.org/x")))
        assertTrue(CatalogPolicy.licensed(CatalogEntry("1", "t", acquisitionType = "buy", acquisitionUrl = "https://a.org/x")))
        assertTrue(CatalogPolicy.licensed(CatalogEntry("1", "t")))
        assertFalse(CatalogPolicy.licensed(CatalogEntry("1", "t", acquisitionType = "open-access", acquisitionUrl = "https://a.org/x")))
    }

    @Test fun managedCatalogsReplaceTheLocalListAndAreNormalised() {
        assertNull(CatalogPolicy.managedCatalogs(null))
        assertNull(CatalogPolicy.managedCatalogs(JSONObject("""{"version":2}""")))
        assertEquals(emptyList<LibraryCatalog>(), CatalogPolicy.managedCatalogs(JSONObject("""{"catalogs":[]}""")))
        val managed = CatalogPolicy.managedCatalogs(JSONObject("""{"catalogs":[
            {"name":"  School  ","url":"https://Library.Example.org/opds"},
            {"url":"https://plain.example.org"},
            {"name":"dupe","url":"https://library.example.org/opds"},
            {"name":"http","url":"http://insecure.example.org"},
            {"name":"creds","url":"https://u:p@example.org"}]}"""))!!
        assertEquals(listOf("School", "plain.example.org"), managed.map { it.title })
        assertEquals(listOf("https://library.example.org/opds", "https://plain.example.org/"), managed.map { it.url })
        assertEquals("managed:https://library.example.org/opds", managed[0].id)
        val local = listOf(LibraryCatalog("1", "Local", "https://local.org"))
        assertEquals(managed, CatalogPolicy.visibleCatalogs(local, managed))
        assertEquals(local, CatalogPolicy.visibleCatalogs(local, null))
    }

    private class FakeSource : CatalogSource {
        var catalogs = listOf(LibraryCatalog("c1", "Sample Library", "https://example.org/opds"))
        var saved = setOf<String>()
        val pages = HashMap<String, CompletableDeferred<CatalogPage>>()
        val downloads = ArrayList<Pair<CatalogEntry, CompletableDeferred<Unit>>>()
        var catalogError: Exception? = null
        override suspend fun catalogs() = catalogError?.let { throw it } ?: catalogs
        override suspend fun savedUrls() = saved
        override suspend fun fetch(url: String) = pages.getOrPut(url) { CompletableDeferred() }.await()
        override suspend fun download(entry: CatalogEntry, progress: (Float?) -> Unit) {
            val done = CompletableDeferred<Unit>()
            downloads += entry to done
            progress(.5f)
            done.await()
        }
        fun page(url: String, title: String = url, next: String? = null, entries: List<CatalogEntry> = emptyList()) {
            pages.getOrPut(url) { CompletableDeferred() }.complete(CatalogPage(title, url, entries, nextUrl = next))
        }
    }

    private fun model(source: FakeSource, managed: List<LibraryCatalog>? = null) =
        CatalogBrowserModel(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), source, managed).also { it.start() }

    private val book = CatalogEntry("b1", "A World of Stories", listOf("Sample Author"), acquisitionUrl = "https://example.org/b1.epub", acquisitionType = "open-access", format = "epub")

    @Test fun listsCatalogsAndSavedUrls() {
        val source = FakeSource().apply { saved = setOf("https://example.org/b1.epub") }
        val model = model(source)
        assertEquals(listOf("Sample Library"), model.catalogs.map { it.title })
        assertEquals(source.saved, model.savedUrls)
        assertNull(model.page)
    }

    @Test fun catalogListFailureShowsItsMessage() {
        assertEquals("boom", model(FakeSource().apply { catalogError = IllegalStateException("boom") }).message)
        assertEquals("Could not load catalogs.", model(FakeSource().apply { catalogError = IllegalStateException() }).message)
    }

    @Test fun managedListWinsOverLocal() {
        val managed = listOf(LibraryCatalog("managed:https://m.org/", "Managed", "https://m.org/"))
        assertEquals(managed, model(FakeSource(), managed).catalogs)
        assertEquals(emptyList<LibraryCatalog>(), model(FakeSource(), emptyList()).catalogs)
    }

    @Test fun openingShowsLoadingThenPageAndBackWalksHistory() {
        val source = FakeSource()
        val model = model(source)
        model.open("https://example.org/opds")
        assertTrue(model.loading)
        source.page("https://example.org/opds", "First", next = "https://example.org/opds?p=2")
        assertFalse(model.loading)
        assertEquals("First", model.page?.title)
        model.open("https://example.org/opds?p=2")
        source.page("https://example.org/opds?p=2", "Second")
        assertEquals("Second", model.page?.title)
        model.goBack()
        assertEquals("First", model.page?.title)
        model.goBack()
        assertNull("Back from a catalog's first page returns to the list", model.page)
        model.open("https://example.org/other")
        source.page("https://example.org/other", "Other")
        model.goBack()
        assertNull("history was cleared, so Back cannot enter the previous catalog", model.page)
    }

    @Test fun backCancelsAPendingPageSoItNeverReopens() {
        val source = FakeSource()
        val model = model(source)
        model.open("https://example.org/opds"); source.page("https://example.org/opds", "First")
        model.open("https://example.org/next")
        assertTrue(model.escape())
        source.page("https://example.org/next", "Stale")
        assertNull(model.page)
        assertFalse(model.loading)
        assertFalse("Back from the list closes the browser", model.escape())
    }

    @Test fun fetchErrorKeepsThePageAndShowsTheMessage() {
        val source = FakeSource()
        val model = model(source)
        source.pages["https://example.org/bad"] = CompletableDeferred<CatalogPage>().also { it.completeExceptionally(IllegalArgumentException("Catalog server returned HTTP 500.")) }
        model.open("https://example.org/bad")
        assertEquals("Catalog server returned HTTP 500.", model.message)
        assertFalse(model.loading)
        assertNull(model.page)
    }

    @Test fun downloadSavesAndAnnouncesAndRefusesLicensedItems() {
        val source = FakeSource()
        val model = model(source)
        model.download(book)
        assertEquals("b1", model.downloading)
        assertEquals(.5f, model.downloadProgress)
        assertNull(model.message)
        source.downloads.single().second.complete(Unit)
        assertNull(model.downloading)
        assertEquals("A World of Stories is ready offline.", model.message)
        assertTrue("https://example.org/b1.epub" in model.savedUrls)
        model.download(book.copy(acquisitionType = "borrow"))
        assertEquals(CatalogPolicy.SIGN_IN_MESSAGE, model.message)
        model.download(book.copy(acquisitionUrl = null))
        assertEquals(1, source.downloads.size)
    }

    @Test fun downloadFailureShowsTheErrorAndFreesTheButtons() {
        val source = FakeSource()
        val model = model(source)
        model.download(book)
        source.downloads.single().second.completeExceptionally(IllegalArgumentException("The publication is larger than the 1 GB device limit."))
        assertEquals("The publication is larger than the 1 GB device limit.", model.message)
        assertNull(model.downloading)
        assertFalse("https://example.org/b1.epub" in model.savedUrls)
    }
}
