package com.orgista.openpanel

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

data class LibraryCatalog(val id: String, val title: String, val url: String, val builtIn: Boolean = false)

data class CatalogEntry(
    val id: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val summary: String? = null,
    val coverUrl: String? = null,
    val acquisitionUrl: String? = null,
    val mediaType: String? = null,
    val format: String? = null,
    val acquisitionType: String? = null,
)

data class CatalogLink(val title: String, val url: String, val rel: String)

data class CatalogPage(
    val title: String,
    val url: String,
    val entries: List<CatalogEntry> = emptyList(),
    val navigation: List<CatalogLink> = emptyList(),
    val nextUrl: String? = null,
)

/** Pure helpers shared by the screen, the model and the tests. */
object CatalogPolicy {
    const val SIGN_IN_MESSAGE = "This item requires the library's authorized lending or sign-in connector."
    const val EMPTY_CATALOGS = "Ask an administrator to add an OPDS catalog in Admin Panel → Books & Audio."
    const val EMPTY_PAGE = "This catalog page has no compatible publications."

    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

    fun page(json: JSONObject): CatalogPage = CatalogPage(
        title = json.optString("title"),
        url = json.optString("url"),
        entries = json.optJSONArray("entries").objects().map(::entry),
        navigation = json.optJSONArray("navigation").objects().map { CatalogLink(it.optString("title"), it.optString("url"), it.optString("rel")) },
        nextUrl = json.text("nextUrl"),
    )

    private fun entry(json: JSONObject) = CatalogEntry(
        id = json.optString("id"),
        title = json.optString("title"),
        authors = json.optJSONArray("authors")?.let { array -> (0 until array.length()).mapNotNull { array.optString(it).ifEmpty { null } } }.orEmpty(),
        summary = json.text("summary"),
        coverUrl = json.text("coverUrl"),
        acquisitionUrl = json.text("acquisitionUrl"),
        mediaType = json.text("mediaType"),
        format = json.text("format"),
        acquisitionType = json.text("acquisitionType"),
    )

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    fun catalog(json: JSONObject) = LibraryCatalog(json.optString("id"), json.optString("title"), json.optString("url"), json.optBoolean("builtIn"))

    /** "www.gutenberg.org" for a feed URL; the full OPDS path means nothing to a reader. */
    fun siteName(url: String): String = try {
        java.net.URI(url).host?.removePrefix("www.") ?: url
    } catch (_: java.net.URISyntaxException) { url }

    fun authors(authors: List<String>) = if (authors.isNotEmpty()) authors.joinToString(", ") else "Unknown author"

    /** Borrow and buy entries cannot be saved offline, so they show the sign-in label instead of "Save offline". */
    fun licensed(entry: CatalogEntry) = entry.acquisitionType == "borrow" || entry.acquisitionType == "buy" || entry.acquisitionUrl == null

    fun audio(entry: CatalogEntry) = entry.format == "audiobook" || entry.format == "audio"

    /** Managed settings own the list when they carry a catalogs array; null leaves the device's own list in charge. */
    fun managedCatalogs(settings: JSONObject?): List<LibraryCatalog>? {
        if (settings == null || !settings.has("catalogs")) return null
        val raw = settings.optJSONArray("catalogs")
        val seen = LinkedHashMap<String, LibraryCatalog>()
        for (item in raw.objects()) {
            val parsed = item.optString("url").toHttpUrlOrNull() ?: continue
            if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) continue
            val url = parsed.toString()
            if (url in seen) continue
            val title = item.optString("name").trim().ifEmpty { parsed.host }.take(120)
            seen[url] = LibraryCatalog("managed:$url", title, url)
        }
        return seen.values.toList()
    }

    fun visibleCatalogs(local: List<LibraryCatalog>, managed: List<LibraryCatalog>?) = managed ?: local
}

interface CatalogSource {
    suspend fun catalogs(): List<LibraryCatalog>
    suspend fun savedUrls(): Set<String>
    suspend fun fetch(url: String): CatalogPage
    suspend fun download(entry: CatalogEntry, progress: (Float?) -> Unit)
}

class LibraryCatalogSource(context: Context) : CatalogSource {
    private val context = context.applicationContext
    private val repository = LibraryRepository(this.context)

    override suspend fun catalogs() = withContext(Dispatchers.IO) {
        val stored = repository.catalogs()
        (0 until stored.length()).mapNotNull { stored.optJSONObject(it)?.let(CatalogPolicy::catalog) }
    }

    override suspend fun savedUrls() = withContext(Dispatchers.IO) {
        val stored = repository.publications()
        (0 until stored.length()).mapNotNull { stored.optJSONObject(it)?.takeUnless { item -> item.isNull("sourceUrl") }?.optString("sourceUrl")?.ifEmpty { null } }.toSet()
    }

    override suspend fun fetch(url: String) = withContext(Dispatchers.IO) {
        require(url.startsWith("https://", ignoreCase = true)) { "OPDS catalogs must use HTTPS." }
        CatalogPolicy.page(LibraryIo.fetchAndParseCatalog(url))
    }

    override suspend fun download(entry: CatalogEntry, progress: (Float?) -> Unit) {
        withContext(Dispatchers.IO) {
            var last = -1
            LibraryIo.downloadAndStore(context, repository, entry.acquisitionUrl.orEmpty(), entry.title, JSONArray(entry.authors),
                entry.mediaType ?: "application/epub+zip", entry.coverUrl) { done, total ->
                if (total > 0) {
                    val percent = (done * 100 / total).toInt()
                    if (percent != last) { last = percent; progress(percent / 100f) }
                }
            }
        }
    }
}

/** Downloads outlive the screen, as the plugin's did: closing the browser must not discard a half-saved book. */
object CatalogDownloads {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

/** The catalog browser's state machine; a line-for-line port of LibraryCatalogBrowser.tsx. */
class CatalogBrowserModel(
    private val scope: CoroutineScope,
    private val downloadScope: CoroutineScope,
    private val source: CatalogSource,
    private val managed: List<LibraryCatalog>?,
) {
    private var requestId = 0
    private var local by mutableStateOf(emptyList<LibraryCatalog>())
    var page by mutableStateOf<CatalogPage?>(null); private set
    var loading by mutableStateOf(false); private set
    var downloading by mutableStateOf<String?>(null); private set
    var downloadProgress by mutableStateOf<Float?>(null); private set
    var message by mutableStateOf<String?>(null); private set
    var savedUrls by mutableStateOf(emptySet<String>()); private set
    private var history = emptyList<String>()

    val catalogs get() = CatalogPolicy.visibleCatalogs(local, managed)
    val canGoBack get() = page != null

    fun start() {
        refreshSaved()
        scope.launch {
            try { local = source.catalogs() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { message = error.message?.ifBlank { null } ?: "Could not load catalogs." }
        }
    }

    /** Re-reads what is saved, so a book removed in Admin offers "Save offline" again. */
    fun refreshSaved() {
        scope.launch {
            try { savedUrls = source.savedUrls() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {}
        }
    }

    fun open(url: String, remember: Boolean = true) {
        val id = ++requestId
        val from = page
        loading = true
        message = null
        scope.launch {
            try {
                val next = source.fetch(url)
                if (id != requestId) return@launch
                if (remember && from != null) history = history + from.url
                page = next
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (id == requestId) message = error.message?.ifBlank { null } ?: "That catalog could not be read."
            } finally {
                if (id == requestId) loading = false
            }
        }
    }

    /** The arrow in the header: one page back, or to the catalog list from a catalog's first page. */
    fun goBack() {
        val previous = history.lastOrNull()
        if (previous == null) {
            requestId++
            loading = false
            page = null
            history = emptyList()
            return
        }
        history = history.dropLast(1)
        open(previous, remember = false)
    }

    /** Hardware Back / Escape: leaves a catalog for the list (dropping its history), else tells the caller to close. */
    fun escape(): Boolean {
        requestId++
        loading = false
        if (page == null) return false
        page = null
        history = emptyList()
        return true
    }

    fun download(entry: CatalogEntry) {
        val url = entry.acquisitionUrl
        if (url == null || entry.acquisitionType == "borrow" || entry.acquisitionType == "buy") {
            message = CatalogPolicy.SIGN_IN_MESSAGE
            return
        }
        downloading = entry.id
        downloadProgress = null
        message = null
        downloadScope.launch {
            try {
                source.download(entry) { downloadProgress = it }
                savedUrls = savedUrls + url
                message = "${entry.title} is ready offline."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                message = error.message?.ifBlank { null } ?: "The publication could not be downloaded."
            } finally {
                downloading = null
                downloadProgress = null
            }
        }
    }
}
