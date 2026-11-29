package com.orgista.openpanel

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeCatalogScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class Source : CatalogSource {
        var catalogs = listOf(LibraryCatalog("c1", "Sample Library", "https://example.org/opds"))
        var saved = setOf<String>()
        val pages = HashMap<String, CompletableDeferred<CatalogPage>>()
        val downloads = ArrayList<CompletableDeferred<Unit>>()
        override suspend fun catalogs() = catalogs
        override suspend fun savedUrls() = saved
        override suspend fun fetch(url: String) = pages.getOrPut(url) { CompletableDeferred() }.await()
        override suspend fun download(entry: CatalogEntry, progress: (Float?) -> Unit) { CompletableDeferred<Unit>().also { downloads += it }.await() }
        fun page(url: String, page: CatalogPage) { pages.getOrPut(url) { CompletableDeferred() }.complete(page) }
    }

    private val book = CatalogEntry("b1", "A World of Stories", listOf("Sample Author"), "A sample story for reading.", null, "https://example.org/b1.epub", "application/epub+zip", "epub", "open-access")
    private val loan = book.copy(id = "b2", title = "A Loan", acquisitionType = "borrow", acquisitionUrl = "https://example.org/loan")
    private val third = book.copy(id = "b3", title = "Third", acquisitionUrl = "https://example.org/b3.epub")

    private fun show(source: Source, managed: List<LibraryCatalog>? = null, touch: Boolean = false, size: DpSize = DpSize(920.dp, 640.dp), onClose: () -> Unit = {}): CatalogBrowserModel {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val model = CatalogBrowserModel(scope, scope, source, managed).also { it.start() }
        compose.setContent {
            CompositionLocalProvider(LocalHomeMotion provides false) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) { NativeCatalogScreen(model, touch, onClose) }
            }
        }
        return model
    }

    private fun CatalogBrowserModel.openFirst(source: Source, page: CatalogPage) {
        compose.onNodeWithTag("catalog:c1").performClick()
        compose.runOnIdle { source.page("https://example.org/opds", page) }
        compose.waitForIdle()
    }

    @Test fun listShowsCatalogCardAndTabletSubtitle() {
        show(Source())
        compose.onNodeWithText("Library catalogs").assertIsDisplayed()
        compose.onNodeWithText("Browse and save books or audiobooks for offline use").assertIsDisplayed()
        compose.onNodeWithText("Sample Library").assertIsDisplayed()
        compose.onNodeWithText("example.org").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close library").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to catalogs").assertDoesNotExist()
    }

    @Test fun touchHidesTheListSubtitle() {
        show(Source(), touch = true)
        compose.onNodeWithText("Browse and save books or audiobooks for offline use").assertDoesNotExist()
    }

    @Test fun emptyListAsksForAnAdministrator() {
        show(Source().apply { catalogs = emptyList() })
        compose.onNodeWithText(CatalogPolicy.EMPTY_CATALOGS).assertIsDisplayed()
    }

    @Test fun managedCatalogsReplaceTheLocalOnes() {
        show(Source(), managed = listOf(LibraryCatalog("managed:https://m.org/", "School Library", "https://m.org/")))
        compose.onNodeWithText("School Library").assertIsDisplayed()
        compose.onNodeWithText("Sample Library").assertDoesNotExist()
        compose.onNodeWithText("m.org").assertIsDisplayed()
    }

    @Test fun openingACatalogShowsLoadingThenEntriesAndBackReturns() {
        val source = Source()
        val model = show(source)
        compose.onNodeWithTag("catalog:c1").performClick()
        compose.onNodeWithText("Reading catalog…").assertIsDisplayed()
        compose.runOnIdle { source.page("https://example.org/opds", CatalogPage("Sample Library", "https://example.org/opds", listOf(book), listOf(CatalogLink("New releases", "https://example.org/new", "new")))) }
        compose.onNodeWithText("A World of Stories").assertIsDisplayed()
        compose.onNodeWithText("Sample Author").assertIsDisplayed()
        compose.onNodeWithText("EPUB").assertIsDisplayed()
        compose.onNodeWithText("A sample story for reading.").assertIsDisplayed()
        compose.onNodeWithText("Save offline").assertIsDisplayed()
        compose.onNodeWithText("New releases").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to catalogs").performClick()
        compose.onNodeWithText("Library catalogs").assertIsDisplayed()
        compose.runOnIdle { assertNull(model.page) }
    }

    @Test fun savingShowsProgressThenSavedAndLocksOtherButtons() {
        val source = Source()
        show(source).openFirst(source, CatalogPage("Sample Library", "https://example.org/opds", listOf(book, third)))
        compose.onNodeWithTag("save:b1").performClick()
        compose.onNodeWithTag("save:b3").assertIsNotEnabled()
        compose.runOnIdle { source.downloads.single().complete(Unit) }
        compose.onNodeWithText("A World of Stories is ready offline.", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Saved on this device").assertIsDisplayed()
        compose.onNodeWithTag("save:b3").assertIsEnabled()
    }

    @Test fun alreadySavedEntriesShowSavedImmediately() {
        val source = Source().apply { saved = setOf("https://example.org/b1.epub") }
        show(source).openFirst(source, CatalogPage("Sample Library", "https://example.org/opds", listOf(book)))
        compose.onNodeWithText("Saved on this device").assertIsDisplayed()
        compose.onNodeWithText("Save offline").assertDoesNotExist()
    }

    @Test fun licensedEntriesShowSignInAndExplainOnTap() {
        val source = Source()
        show(source).openFirst(source, CatalogPage("Sample Library", "https://example.org/opds", listOf(loan)))
        compose.onNodeWithText("Library sign-in required").performClick()
        compose.onNodeWithText(CatalogPolicy.SIGN_IN_MESSAGE).assertIsDisplayed()
        compose.runOnIdle { assertTrue(source.downloads.isEmpty()) }
    }

    @Test fun errorsAreShownAndEmptyPagesExplainThemselves() {
        val source = Source()
        val model = show(source)
        compose.onNodeWithTag("catalog:c1").performClick()
        compose.runOnIdle { source.pages.getValue("https://example.org/opds").completeExceptionally(IllegalArgumentException("Catalog server returned HTTP 503.")) }
        compose.onNodeWithText("Catalog server returned HTTP 503.").assertIsDisplayed()
        compose.onNodeWithText("Sample Library").assertIsDisplayed()
        source.pages.clear()
        compose.onNodeWithTag("catalog:c1").performClick()
        compose.runOnIdle { source.page("https://example.org/opds", CatalogPage("Sample Library", "https://example.org/opds")) }
        compose.onNodeWithText(CatalogPolicy.EMPTY_PAGE).assertIsDisplayed()
        compose.runOnIdle { assertNull(model.message) }
    }

    @Test fun loadMoreFetchesTheNextPage() {
        val source = Source()
        show(source).openFirst(source, CatalogPage("Sample Library", "https://example.org/opds", listOf(book), nextUrl = "https://example.org/opds?p=2"))
        compose.onNodeWithTag("catalog-load-more").performScrollTo().performClick()
        compose.runOnIdle { source.page("https://example.org/opds?p=2", CatalogPage("Page two", "https://example.org/opds?p=2", listOf(third))) }
        compose.onNodeWithText("Page two").assertIsDisplayed()
        compose.onNodeWithText("Third").assertIsDisplayed()
    }

    @Test fun backKeyLeavesTheCatalogThenClosesTheBrowser() {
        val source = Source()
        var closed = 0
        show(source, onClose = { closed++ }).openFirst(source, CatalogPage("Sample Library", "https://example.org/opds", listOf(book)))
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Library catalogs").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, closed); compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { assertEquals(1, closed) }
        compose.onNodeWithContentDescription("Close library").performClick()
        compose.runOnIdle { assertEquals(2, closed) }
    }

    private fun columns(size: DpSize): Int {
        val source = Source()
        show(source, size = size).openFirst(source, CatalogPage("Sample Library", "https://example.org/opds", listOf(book, loan, third)))
        val tops = listOf("b1", "b2", "b3").map { compose.onNodeWithTag("entry:$it").fetchSemanticsNode().boundsInRoot.top }
        return tops.count { it == tops[0] }
    }

    @Test fun phoneWidthUsesOneColumn() = assertEquals(1, columns(DpSize(540.dp, 360.dp)))
    @Test fun tabletWidthUsesTwoColumns() = assertEquals(2, columns(DpSize(920.dp, 640.dp)))
    @Test fun tvWidthUsesThreeColumns() = assertEquals(3, columns(DpSize(1920.dp, 1080.dp)))
}
