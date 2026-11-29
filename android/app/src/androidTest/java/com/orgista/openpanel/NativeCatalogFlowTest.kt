package com.orgista.openpanel

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import java.io.File
import javax.net.ssl.HttpsURLConnection
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The real activity, repository, OPDS parser and downloader against a local HTTPS catalog; no WebView anywhere. */
@RunWith(AndroidJUnit4::class)
class NativeCatalogFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<CatalogBrowserActivity>? = null
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val output = File(context.getExternalFilesDir(null), "native-catalog").apply { mkdirs() }
    private val layout = InstrumentationRegistry.getArguments().getString("layout") ?: "tablet"
    private lateinit var server: MockWebServer
    private lateinit var library: LibraryRepository
    private val bookBytes = ByteArray(300_000) { (it % 251).toByte() }
    private val savedFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
    private val savedVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
    private var failBook = false
    private val requested = ArrayList<String>()

    @Before fun startServer() {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        HttpsURLConnection.setDefaultSSLSocketFactory(clientCerts.sslSocketFactory())
        server = MockWebServer().apply {
            useHttps(serverCerts.sslSocketFactory(), false)
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requested += request.path.orEmpty()
                    val base = "https://localhost:${server.port}"
                    return when (request.path) {
                        "/opds" -> opds("""{"metadata":{"title":"Sample Library"},
                            "navigation":[{"title":"New releases","href":"/new","rel":"subsection"}],
                            "publications":[
                              {"metadata":{"identifier":"b1","title":"A World of Stories","author":"Sample Author","description":"A sample story for reading."},
                               "links":[{"rel":"http://opds-spec.org/acquisition/open-access","href":"$base/books/one.epub","type":"application/epub+zip"}]},
                              {"metadata":{"identifier":"b2","title":"A Loan","author":"Sample Author"},
                               "links":[{"rel":"http://opds-spec.org/acquisition/borrow","href":"$base/loan","type":"application/epub+zip"}]},
                              {"metadata":{"identifier":"b3","title":"Broken Download","author":"Sample Author"},
                               "links":[{"rel":"http://opds-spec.org/acquisition/open-access","href":"$base/books/broken.epub","type":"application/epub+zip"}]}],
                            "links":[{"rel":"next","href":"$base/opds?page=2"}]}""")
                        "/opds?page=2" -> opds("""{"metadata":{"title":"Sample Library"},"publications":[{"metadata":{"identifier":"b4","title":"Second Page Book"},"links":[]}]}""")
                        "/new" -> opds("""{"metadata":{"title":"New releases"},"publications":[]}""")
                        "/books/one.epub" -> MockResponse().setHeader("Content-Type", "application/epub+zip").setBody(Buffer().write(bookBytes)).throttleBody(100_000, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                        "/books/broken.epub" -> MockResponse().setResponseCode(500)
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
        library = LibraryRepository(context)
        clearLibrary()
        library.addCatalog("Sample Library", "https://localhost:${server.port}/opds")
    }

    /** Launched after the fixture is seeded, so the real model reads the real repository. */
    private fun launch() { scenario = ActivityScenario.launch(CatalogBrowserActivity::class.java) }

    private fun opds(json: String) = MockResponse().setHeader("Content-Type", "application/opds+json").setBody(json)

    private fun clearLibrary() {
        val catalogs = library.catalogs(); for (i in 0 until catalogs.length()) library.removeCatalog(catalogs.getJSONObject(i).getString("id"))
        val books = library.publications(); for (i in 0 until books.length()) library.removePublication(books.getJSONObject(i).getString("id"))
    }

    @After fun stopServer() {
        scenario?.close()
        ManagedSettingsFile.accept(null)
        HttpsURLConnection.setDefaultSSLSocketFactory(savedFactory)
        HttpsURLConnection.setDefaultHostnameVerifier(savedVerifier)
        clearLibrary()
        server.shutdown()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val frames = java.util.concurrent.CountDownLatch(1)
        scenario!!.onActivity { it.window.decorView.postOnAnimation { it.window.decorView.postOnAnimation { frames.countDown() } } }
        assertTrue(frames.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(device.takeScreenshot(File(output, "$layout-$name.png")))
    }

    private fun waitText(text: String, timeout: Long = 20_000) = compose.waitUntil(timeout) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun browsePageDownloadAndErrorsEndToEnd() {
        launch()
        waitText("Sample Library")
        capture("list")
        compose.onNodeWithText("Sample Library").performClick()
        waitText("A World of Stories")
        compose.onAllNodesWithText("Sample Author", substring = true).assertCountEquals(3)
        compose.onNodeWithText("New releases").assertExists()
        capture("page")

        // Download: spinner while saving, then the confirmation and the green saved row; the file is really stored.
        compose.onNodeWithTag("save:b1").performScrollTo().performClick()
        waitText("A World of Stories is ready offline.")
        waitText("Saved on this device")
        capture("saved")
        val stored = library.publications()
        assertEquals(1, stored.length())
        val book = stored.getJSONObject(0)
        assertEquals("https://localhost:${server.port}/books/one.epub", book.getString("sourceUrl"))
        assertEquals("epub", book.getString("format"))
        assertEquals(bookBytes.size.toLong(), library.publicationFile(book)!!.length())

        // Licensed loan: explained, never fetched.
        compose.onNodeWithTag("save:b2").performScrollTo().performClick()
        waitText(CatalogPolicy.SIGN_IN_MESSAGE)
        assertFalse(requested.contains("/loan"))
        capture("sign-in")

        // A failing download shows the server's message and leaves the button usable.
        compose.onNodeWithTag("save:b3").performScrollTo().performClick()
        waitText("Publication server returned HTTP 500.")
        compose.onNodeWithTag("save:b3").assertIsEnabled()
        assertEquals(1, library.publications().length())
        capture("download-error")

        // Load more appends the next page; the arrow walks back, then returns to the list.
        compose.onNodeWithTag("catalog-load-more").performScrollTo().performClick()
        waitText("Second Page Book")
        compose.onNodeWithContentDescription("Back to catalogs").performClick()
        waitText("A World of Stories")
        compose.onNodeWithContentDescription("Back to catalogs").performClick()
        compose.onNodeWithTag("catalog:${library.catalogs().getJSONObject(0).getString("id")}").assertExists()

        // Reopened, the saved book is recognised from the repository.
        compose.onNodeWithText("Sample Library").performClick()
        waitText("Saved on this device")
    }

    @Test fun managedCatalogsReplaceTheDevicesOwnList() {
        ManagedSettingsFile.accept("""{"version":2,"catalogs":[{"name":"School Library","url":"https://localhost:${server.port}/opds"}]}""")
        launch()
        waitText("School Library")
        compose.onNodeWithText("Sample Library").assertDoesNotExist()
        capture("managed")
        compose.onNodeWithText("School Library").performClick()
        waitText("A World of Stories")
    }

    @Test fun noCatalogsAsksForAnAdministrator() {
        clearLibrary()
        launch()
        waitText(CatalogPolicy.EMPTY_CATALOGS)
        capture("empty")
    }

    @Test fun hardwareBackLeavesTheCatalogThenFinishesTheActivity() {
        launch()
        waitText("Sample Library")
        compose.onNodeWithText("Sample Library").performClick()
        waitText("A World of Stories")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitText("Library catalogs")
        compose.onNodeWithText("Sample Library").assertExists()
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(10_000) { scenario!!.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
    }
}
