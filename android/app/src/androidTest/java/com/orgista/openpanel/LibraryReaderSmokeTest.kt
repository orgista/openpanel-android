package com.orgista.openpanel

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exercises Readium's actual EPUB WebView and PDFium renderer, including native library loading. */
class LibraryReaderSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository = LibraryRepository(context)

    @Test fun epubRendersAndSavesPosition() {
        val file = File(repository.publicationsDirectory(), "r8-reader.epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
            entry("mimetype", "application/epub+zip")
            entry("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            entry("book.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">r8-fixture</dc:identifier><dc:title>Reader EPUB fixture</dc:title><dc:language>en</dc:language><meta property="dcterms:modified">2026-01-01T00:00:00Z</meta></metadata><manifest><item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest><spine><itemref idref="chapter"/></spine></package>""")
            entry("chapter.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter</title></head><body><h1>EPUB shrinking works</h1><p>This offline book exercises the Readium navigator.</p></body></html>""")
            entry("nav.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol><li><a href="chapter.xhtml">Chapter</a></li></ol></nav></body></html>""")
        }
        read(file, "epub", "application/epub+zip") { activity ->
            assertTrue("Readium EPUB content rendered", device.wait(Until.hasObject(By.textContains("EPUB shrinking works")), 30_000))
            activity.recreate()
            assertTrue("EPUB survives activity recreation", device.wait(Until.hasObject(By.textContains("EPUB shrinking works")), 30_000))
        }
    }

    @Test fun pdfRendersAndSavesPosition() {
        val file = File(repository.publicationsDirectory(), "r8-reader.pdf")
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(600, 800, 1).create())
            page.canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { color = Color.BLACK; textSize = 38f }
            for (line in 1..12) page.canvas.drawText("PDF shrinking works $line", 30f, line * 55f, paint)
            document.finishPage(page)
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        read(file, "pdf", "application/pdf") { activity ->
            waitFor("PDF page rendered") {
                val shot = instrumentation.uiAutomation.takeScreenshot()
                var ink = 0
                var paper = 0
                for (x in shot.width / 3 until shot.width * 2 / 3 step 4) {
                    for (y in shot.height / 3 until shot.height * 2 / 3 step 4) {
                        val pixel = shot.getPixel(x, y)
                        if (Color.red(pixel) > 230 && Color.green(pixel) > 230 && Color.blue(pixel) > 230) paper++
                        if (Color.red(pixel) < 100 && Color.green(pixel) < 100 && Color.blue(pixel) < 100) ink++
                    }
                }
                shot.recycle()
                var navigator = false
                activity.onActivity { navigator = it.supportFragmentManager.findFragmentByTag("openpanel-reader-navigator") != null }
                navigator && paper > 1_000 && ink > 150
            }
        }
    }

    private fun read(file: File, format: String, mediaType: String, verify: (ActivityScenario<LibraryReaderActivity>) -> Unit) {
        val publication = repository.addPublication(file, "Reader $format fixture", JSONArray(), mediaType, format, null, null)
        val id = publication.getString("id")
        try {
            ActivityScenario.launch<LibraryReaderActivity>(Intent(context, LibraryReaderActivity::class.java)
                .putExtra(LibraryReaderActivity.EXTRA_PUBLICATION_ID, id)).use { activity ->
                verify(activity)
                waitFor("Readium $format locator persisted") { repository.publication(id)?.optString("locator")?.isNotEmpty() == true }
                val output = File(context.getExternalFilesDir(null), "reader-smoke").apply { mkdirs() }
                assertTrue(device.takeScreenshot(File(output, "$format.png")))
            }
        } finally {
            repository.removePublication(id)
        }
    }

    private fun waitFor(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(200)
        }
        fail(message)
    }
}
