package com.orgista.openpanel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/** Format edge cases built by hand; ChromiumLocalStorageTest covers files written by a real WebView. */
class ChromiumLevelDbTest {
    private fun dir() = File("build/leveldb-tests/${UUID.randomUUID()}").apply { mkdirs() }
    private fun latin(value: String) = value.toByteArray(Charsets.ISO_8859_1)
    private fun ByteArrayOutputStream.varint(value: Long) {
        var v = value
        while (v >= 0x80) { write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        write(v.toInt())
    }
    private fun ByteArrayOutputStream.fixed(value: Long, bytes: Int) { for (i in 0 until bytes) write(((value ushr (8 * i)) and 0xff).toInt()) }
    private fun ByteArrayOutputStream.prefixed(value: ByteArray) { varint(value.size.toLong()); write(value) }

    private fun batch(sequence: Long, vararg ops: Pair<String, String?>) = ByteArrayOutputStream().apply {
        fixed(sequence, 8); fixed(ops.size.toLong(), 4)
        for ((key, value) in ops) {
            if (value == null) { write(0); prefixed(latin(key)) } else { write(1); prefixed(latin(key)); prefixed(latin(value)) }
        }
    }.toByteArray()

    /** LevelDB log framing, including splitting records across 32 KiB blocks. */
    private fun log(vararg records: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (record in records) {
            var at = 0
            var first = true
            do {
                val left = 32768 - out.size() % 32768
                if (left < 7) { repeat(left) { out.write(0) }; continue }
                val length = minOf(record.size - at, left - 7)
                val last = at + length == record.size
                val type = when { first && last -> 1; first -> 2; last -> 4; else -> 3 }
                val body = byteArrayOf(type.toByte()) + record.copyOfRange(at, at + length)
                out.fixed(Crc32c.mask(Crc32c.of(body, 0, body.size)), 4)
                out.fixed(length.toLong(), 2)
                out.write(body)
                at += length
                first = false
            } while (at < record.size)
        }
        return out.toByteArray()
    }

    private fun block(entries: List<Pair<ByteArray, ByteArray>>) = ByteArrayOutputStream().apply {
        for ((key, value) in entries) { varint(0); varint(key.size.toLong()); varint(value.size.toLong()); write(key); write(value) }
        fixed(0, 4); fixed(1, 4)
    }.toByteArray()

    private fun internal(key: String, sequence: Long, type: Int) = ByteArrayOutputStream().apply {
        write(latin(key)); fixed((sequence shl 8) or type.toLong(), 8)
    }.toByteArray()

    /** One data block (optionally Snappy literal-encoded), an index and the LevelDB footer. */
    private fun table(entries: List<Pair<ByteArray, ByteArray>>, snappy: Boolean = false, corruptData: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        fun write(raw: ByteArray, compress: Boolean): Pair<Long, Long> {
            val stored = if (compress) snappyLiteral(raw) else raw
            val offset = out.size().toLong()
            out.write(stored)
            val type = if (compress) 1 else 0
            out.write(type)
            out.fixed(Crc32c.mask(Crc32c.of(stored + byteArrayOf(type.toByte()), 0, stored.size + 1)), 4)
            return offset to stored.size.toLong()
        }
        val data = write(block(entries), snappy)
        if (corruptData) { val bytes = out.toByteArray(); bytes[0] = (bytes[0] + 1).toByte(); out.reset(); out.write(bytes) }
        val handle = ByteArrayOutputStream().apply { varint(data.first); varint(data.second) }.toByteArray()
        val meta = write(block(emptyList()), false)
        val index = write(block(listOf(entries.last().first to handle)), false)
        val footer = ByteArrayOutputStream().apply { varint(meta.first); varint(meta.second); varint(index.first); varint(index.second) }
        while (footer.size() < 40) footer.write(0)
        footer.fixed(0xdb4775248b80fb57uL.toLong(), 8)
        out.write(footer.toByteArray())
        return out.toByteArray()
    }

    private fun snappyLiteral(raw: ByteArray) = ByteArrayOutputStream().apply {
        varint(raw.size.toLong())
        var at = 0
        while (at < raw.size) {
            val n = minOf(60, raw.size - at)
            write((n - 1) shl 2); write(raw, at, n); at += n
        }
    }.toByteArray()

    private fun manifest(vararg edits: ByteArray) = log(*edits)
    private fun edit(build: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(build).toByteArray()

    private fun values(result: ChromiumLevelDb.Result) = result.entries.mapValues { String(it.value, Charsets.ISO_8859_1) }

    @Test fun crc32cMatchesTheCastagnoliCheckValue() {
        assertEquals(0xE3069283L, Crc32c.of(latin("123456789"), 0, 9))
        assertEquals(0x12345678L, Crc32c.unmask(Crc32c.mask(0x12345678L)))
    }

    @Test fun snappyDecodesLiteralsAndEveryCopyForm() {
        // "abcd" literal, 1-byte-offset copy (len 8, off 4), 2-byte copy (len 4, off 12), 4-byte copy (len 2, off 1).
        val stream = byteArrayOf(18, (3 shl 2).toByte(), 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 'd'.code.toByte(),
            (1 or (4 shl 2)).toByte(), 4, (2 or (3 shl 2)).toByte(), 12, 0, (3 or (1 shl 2)).toByte(), 1, 0, 0, 0)
        assertEquals("abcdabcdabcdabcddd", String(Snappy.decompress(stream), Charsets.ISO_8859_1))
        val long = ByteArray(300) { (it % 7).toByte() }
        val encoded = ByteArrayOutputStream().apply { varint(300); write(61 shl 2); fixed(299, 2); write(long) }.toByteArray()
        assertArrayEquals(long, Snappy.decompress(encoded))
        assertThrows(IOException::class.java) { Snappy.decompress(byteArrayOf(4, (1 or (0 shl 2)).toByte(), 1)) } // copy before data
        assertThrows(IOException::class.java) { Snappy.decompress(byteArrayOf(9, 0, 'a'.code.toByte())) } // short output
    }

    @Test fun logKeepsTheNewestValueAndHonoursDeletes() {
        val dir = dir()
        File(dir, "000003.log").writeBytes(log(
            batch(1, "a" to "one", "b" to "two"),
            batch(3, "a" to "three", "b" to null),
        ))
        val result = ChromiumLevelDb(dir).read()
        assertEquals(mapOf("a" to "three"), values(result))
        assertEquals(0, result.damaged)
    }

    @Test fun recordsSpanningBlocksAreReassembled() {
        val dir = dir()
        val big = "x".repeat(70_000)
        File(dir, "000003.log").writeBytes(log(batch(1, "big" to big), batch(2, "after" to "ok")))
        assertEquals(mapOf("big" to big, "after" to "ok"), values(ChromiumLevelDb(dir).read()))
    }

    @Test fun damagedAndTruncatedLogRecordsAreSkipped() {
        val dir = dir()
        val good = log(batch(1, "kept" to "yes"))
        val bad = log(batch(2, "kept" to "corrupted"))
        bad[bad.size - 1] = (bad[bad.size - 1] + 1).toByte()
        val torn = log(batch(3, "kept" to "torn")).let { it.copyOf(it.size - 3) }
        File(dir, "000003.log").writeBytes(good + bad + torn)
        val result = ChromiumLevelDb(dir).read()
        assertEquals(mapOf("kept" to "yes"), values(result))
        assertTrue(result.damaged >= 1)
    }

    @Test fun malformedBatchIsDroppedWhole() {
        val dir = dir()
        val broken = batch(5, "x" to "1", "y" to "2").let { it.copyOf(it.size - 1) } // last value cut short
        File(dir, "000003.log").writeBytes(log(batch(1, "x" to "0"), broken))
        val result = ChromiumLevelDb(dir).read()
        assertEquals(mapOf("x" to "0"), values(result))
        assertEquals(1, result.damaged)
    }

    @Test fun tablesAndLogsMergeBySequence() {
        val dir = dir()
        File(dir, "000005.ldb").writeBytes(table(listOf(
            internal("a", 1, 1) to latin("table-a"),
            internal("b", 2, 1) to latin("table-b"),
            internal("c", 3, 1) to latin("table-c"),
        ), snappy = true))
        File(dir, "000006.log").writeBytes(log(batch(4, "b" to "log-b", "c" to null)))
        assertEquals(mapOf("a" to "table-a", "b" to "log-b"), values(ChromiumLevelDb(dir).read()))
    }

    @Test fun manifestDecidesWhichFilesAreLive() {
        val dir = dir()
        File(dir, "000004.ldb").writeBytes(table(listOf(internal("k", 9, 1) to latin("obsolete"))))
        File(dir, "000005.ldb").writeBytes(table(listOf(internal("k", 1, 1) to latin("live"))))
        File(dir, "000002.log").writeBytes(log(batch(10, "k" to "old-log")))
        File(dir, "000007.log").writeBytes(log(batch(11, "n" to "new")))
        File(dir, "MANIFEST-000006").writeBytes(manifest(
            edit { varint(1); prefixed(latin("leveldb.BytewiseComparator")) },
            edit {
                varint(7); varint(0); varint(4); varint(100); prefixed(internal("k", 9, 1)); prefixed(internal("k", 9, 1))
                varint(7); varint(1); varint(5); varint(100); prefixed(internal("k", 1, 1)); prefixed(internal("k", 1, 1))
            },
            edit { varint(6); varint(0); varint(4); varint(2); varint(7); varint(3); varint(8); varint(4); varint(11) },
        ))
        File(dir, "CURRENT").writeText("MANIFEST-000006\n")
        val result = ChromiumLevelDb(dir).read()
        assertEquals(mapOf("k" to "live", "n" to "new"), values(result))
        assertEquals(listOf("000005.ldb", "000007.log"), result.files)
    }

    @Test fun unreadableManifestFallsBackToEveryFile() {
        val dir = dir()
        File(dir, "000005.ldb").writeBytes(table(listOf(internal("k", 1, 1) to latin("table"))))
        File(dir, "000006.log").writeBytes(log(batch(2, "n" to "log")))
        File(dir, "MANIFEST-000003").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "CURRENT").writeText("MANIFEST-000003\n")
        File(dir, "LOG").writeText("text log, not a database file")
        assertEquals(mapOf("k" to "table", "n" to "log"), values(ChromiumLevelDb(dir).read()))
    }

    @Test fun damagedTableBlockIsCountedNotFatal() {
        val dir = dir()
        File(dir, "000005.ldb").writeBytes(table(listOf(internal("k", 1, 1) to latin("table")), corruptData = true))
        File(dir, "000006.ldb").writeBytes(ByteArray(20))
        File(dir, "000007.log").writeBytes(log(batch(2, "n" to "log")))
        val result = ChromiumLevelDb(dir).read()
        assertEquals(mapOf("n" to "log"), values(result))
        assertEquals(2, result.damaged)
    }

    @Test fun missingDirectoryOrListedFileFails() {
        assertThrows(FileNotFoundException::class.java) { ChromiumLevelDb(File(dir(), "absent")).read() }
        val dir = dir()
        File(dir, "MANIFEST-000002").writeBytes(manifest(edit { varint(7); varint(0); varint(9); varint(1); prefixed(latin("a")); prefixed(latin("b")) }))
        File(dir, "CURRENT").writeText("MANIFEST-000002\n")
        // A table that Chromium compacted away mid-read: the caller retries.
        assertThrows(FileNotFoundException::class.java) { ChromiumLevelDb(dir).read() }
    }

    @Test fun emptyDatabaseReadsAsEmpty() {
        val dir = dir()
        File(dir, "000003.log").writeBytes(ByteArray(0))
        val result = ChromiumLevelDb(dir).read()
        assertTrue(result.entries.isEmpty())
        assertNull(result.entries["a"])
    }
}
