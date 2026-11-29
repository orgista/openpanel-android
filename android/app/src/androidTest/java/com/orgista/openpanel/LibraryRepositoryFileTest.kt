package com.orgista.openpanel

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryRepositoryFileTest {
    @Test fun shelvesIncludeOnlyExistingPrivatePublicationFiles() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(target.cacheDir, "library-repository-test").apply { mkdirs() }
        val preferences = target.getSharedPreferences("library-repository-test", Context.MODE_PRIVATE)
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int) = preferences
        }
        try {
            val repository = LibraryRepository(context)
            val available = File(repository.publicationsDirectory(), "book.epub").apply { writeText("offline book") }
            val records = JSONArray().put(JSONObject().put("id", "book").put("fileName", available.name))
            for (name in listOf("missing.epub", "../outside.epub", "nested/book.epub", "nested\\book.epub", "", ".", "..")) {
                val record = JSONObject().put("id", name).put("fileName", name)
                records.put(record)
                assertNull("Rejected file: $name", repository.publicationFile(record))
            }
            File(directory, "outside.epub").writeText("outside library")
            assertNull(repository.publicationFile(JSONObject().put("fileName", "../outside.epub")))
            assertNull(repository.publicationFile(null))
            preferences.edit().putString("publications", records.toString()).commit()
            assertEquals(available, repository.publicationFile(repository.publication("book")))
            assertEquals(listOf("book"), repository.availablePublications().let { array ->
                (0 until array.length()).map { array.getJSONObject(it).getString("id") }
            })
            available.delete()
            assertEquals(0, repository.availablePublications().length())
        } finally {
            preferences.edit().clear().commit()
            directory.deleteRecursively()
        }
    }
}
