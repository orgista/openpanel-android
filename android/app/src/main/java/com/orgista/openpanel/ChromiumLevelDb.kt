package com.orgista.openpanel

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Read-only LevelDB reader for the database Chromium keeps behind a WebView's localStorage
 * (`app_webview/Default/Local Storage/leveldb`). It never writes, locks or deletes anything in [directory].
 *
 * Supported: CURRENT → MANIFEST (live file set), write-ahead logs (`*.log`, 32 KiB blocks, fragmented records,
 * CRC32C), tables (`*.ldb`, legacy `*.sst`) with uncompressed or Snappy blocks. A damaged record or block is
 * skipped and counted in [Result.damaged]; the newest readable entry per key wins, as in LevelDB itself.
 */
class ChromiumLevelDb(private val directory: File) {
    /** Keys and values are raw bytes carried in ISO-8859-1 strings (one char per byte, lossless). */
    data class Result(val entries: Map<String, ByteArray>, val damaged: Int, val files: List<String>)

    private class Entry(val sequence: Long, val value: ByteArray?)

    private val newest = HashMap<String, Entry>()
    private var damaged = 0

    fun read(): Result {
        newest.clear()
        damaged = 0
        val names = directory.list()?.toSet() ?: throw FileNotFoundException(directory.path)
        val live = liveFiles(names)
        val files = live ?: names.filter { it.endsWith(".log") && it != "LOG" || it.endsWith(".ldb") || it.endsWith(".sst") }.sorted()
        for (name in files) {
            val bytes = File(directory, name).readBytes()
            if (name.endsWith(".log")) readLog(bytes) else readTable(bytes)
        }
        val entries = newest.entries.mapNotNull { (key, entry) -> entry.value?.let { key to it } }.toMap()
        return Result(entries, damaged, files)
    }

    /**
     * Files of the current version: tables from the manifest, plus logs not yet compacted into them.
     * Null when the manifest cannot be read; the caller then reads every table and log present.
     */
    private fun liveFiles(names: Set<String>): List<String>? {
        val manifest = try { File(directory, "CURRENT").readText(Charsets.ISO_8859_1).trim() } catch (error: IOException) { return null }
        if (!manifest.startsWith("MANIFEST-") || manifest !in names) return null
        val tables = sortedMapOf<Long, Int>()
        var logNumber = 0L
        var previousLog = 0L
        var editsRead = 0
        try {
            for (record in logRecords(File(directory, manifest).readBytes())) {
                val edit = Cursor(record)
                while (edit.hasMore()) {
                    when (val tag = edit.varint().toInt()) {
                        1 -> edit.lengthPrefixed() // comparator name
                        2 -> logNumber = edit.varint()
                        3, 4 -> edit.varint() // next file number, last sequence
                        5 -> { edit.varint(); edit.lengthPrefixed() } // compaction pointer
                        6 -> { edit.varint(); tables.remove(edit.varint()) }
                        7 -> { val level = edit.varint().toInt(); tables[edit.varint()] = level; edit.varint(); edit.lengthPrefixed(); edit.lengthPrefixed() }
                        9 -> previousLog = edit.varint()
                        else -> throw IOException("Unknown manifest tag $tag")
                    }
                }
                editsRead++
            }
        } catch (error: IOException) { return null }
        if (editsRead == 0) return null
        fun number(name: String) = name.substringBefore('.').toLongOrNull()
        val tableFiles = tables.keys.map { number ->
            val base = "%06d".format(number)
            if ("$base.sst" in names && "$base.ldb" !in names) "$base.sst" else "$base.ldb"
        }
        val logs = names.filter { it.endsWith(".log") && number(it)?.let { n -> n >= logNumber || n == previousLog && n != 0L } == true }
            .sortedBy { number(it) }
        return tableFiles + logs
    }

    private fun record(key: ByteArray, sequence: Long, value: ByteArray?) {
        val name = String(key, Charsets.ISO_8859_1)
        val current = newest[name]
        if (current == null || sequence >= current.sequence) newest[name] = Entry(sequence, value)
    }

    private fun readLog(bytes: ByteArray) {
        for (batch in logRecords(bytes)) {
            try {
                val cursor = Cursor(batch)
                var sequence = cursor.fixed64()
                val count = cursor.fixed32()
                val parsed = ArrayList<Triple<ByteArray, Long, ByteArray?>>()
                repeat(count.toInt()) {
                    when (cursor.byte()) {
                        1 -> { val key = cursor.lengthPrefixed(); parsed += Triple(key, sequence, cursor.lengthPrefixed()) }
                        0 -> parsed += Triple(cursor.lengthPrefixed(), sequence, null)
                        else -> throw IOException("Unknown batch tag")
                    }
                    sequence++
                }
                // A batch is atomic: apply it only when every record in it parsed.
                parsed.forEach { (key, seq, value) -> record(key, seq, value) }
            } catch (error: IOException) { damaged++ }
        }
    }

    /** Reassembled records of a LevelDB log file; damaged or truncated fragments are dropped. */
    private fun logRecords(bytes: ByteArray): List<ByteArray> {
        val records = ArrayList<ByteArray>()
        var pending: java.io.ByteArrayOutputStream? = null
        var block = 0
        while (block < bytes.size) {
            val end = minOf(block + LOG_BLOCK, bytes.size)
            var at = block
            while (end - at >= LOG_HEADER) {
                val length = u16(bytes, at + 4)
                val type = bytes[at + 6].toInt() and 0xff
                if (type == 0 && length == 0) break // preallocated zero tail
                if (at + LOG_HEADER + length > end) { damaged++; pending = null; break }
                val expected = Crc32c.unmask(u32(bytes, at))
                // The length itself may be damaged, so LevelDB drops the rest of the block.
                if (Crc32c.of(bytes, at + 6, length + 1) != expected) { damaged++; pending = null; break }
                val payload = bytes.copyOfRange(at + LOG_HEADER, at + LOG_HEADER + length)
                when (type) {
                    1 -> { if (pending != null) damaged++; pending = null; records += payload }
                    2 -> { if (pending != null) damaged++; pending = java.io.ByteArrayOutputStream().apply { write(payload) } }
                    3 -> if (pending != null) pending.write(payload) else damaged++
                    4 -> { if (pending != null) { pending.write(payload); records += pending.toByteArray() } else damaged++; pending = null }
                    else -> { damaged++; pending = null }
                }
                at += LOG_HEADER + length
            }
            block += LOG_BLOCK
        }
        // A record still pending here was cut off by a crash: LevelDB ignores it too.
        return records
    }

    private fun readTable(bytes: ByteArray) {
        try {
            if (bytes.size < FOOTER) throw IOException("Table too short")
            val footer = Cursor(bytes, bytes.size - FOOTER, bytes.size)
            footer.varint(); footer.varint() // metaindex handle (filters are not needed)
            val indexOffset = footer.varint()
            val indexSize = footer.varint()
            if (fixed64(bytes, bytes.size - 8) != TABLE_MAGIC) throw IOException("Bad table magic")
            val index = block(bytes, indexOffset, indexSize)
            for ((_, handle) in blockEntries(index)) {
                try {
                    val position = Cursor(handle)
                    val data = block(bytes, position.varint(), position.varint())
                    for ((internalKey, value) in blockEntries(data)) {
                        if (internalKey.size < 8) throw IOException("Short internal key")
                        val tag = fixed64(internalKey, internalKey.size - 8)
                        val userKey = internalKey.copyOfRange(0, internalKey.size - 8)
                        when ((tag and 0xff).toInt()) {
                            1 -> record(userKey, tag ushr 8, value)
                            0 -> record(userKey, tag ushr 8, null)
                            else -> throw IOException("Unknown value type")
                        }
                    }
                } catch (error: IOException) { damaged++ }
            }
        } catch (error: IOException) { damaged++ }
    }

    private fun block(file: ByteArray, offset: Long, size: Long): ByteArray {
        if (offset < 0 || size < 0 || offset + size + BLOCK_TRAILER > file.size) throw IOException("Block outside table")
        val start = offset.toInt()
        val length = size.toInt()
        val type = file[start + length].toInt() and 0xff
        if (Crc32c.of(file, start, length + 1) != Crc32c.unmask(u32(file, start + length + 1))) throw IOException("Block checksum")
        return when (type) {
            0 -> file.copyOfRange(start, start + length)
            1 -> Snappy.decompress(file, start, length)
            else -> throw IOException("Unsupported block compression $type")
        }
    }

    private fun blockEntries(block: ByteArray): List<Pair<ByteArray, ByteArray>> {
        if (block.size < 4) throw IOException("Block too short")
        val restarts = u32(block, block.size - 4)
        val limit = block.size - 4 - 4 * restarts
        if (restarts < 1 || limit < 0) throw IOException("Bad restart array")
        val cursor = Cursor(block, 0, limit.toInt())
        val entries = ArrayList<Pair<ByteArray, ByteArray>>()
        var key = ByteArray(0)
        while (cursor.hasMore()) {
            val shared = cursor.varint().toInt()
            val unshared = cursor.varint().toInt()
            val valueLength = cursor.varint().toInt()
            if (shared > key.size) throw IOException("Bad key prefix")
            key = key.copyOfRange(0, shared) + cursor.bytes(unshared)
            entries += key to cursor.bytes(valueLength)
        }
        return entries
    }

    private class Cursor(private val data: ByteArray, private var at: Int = 0, private val end: Int = data.size) {
        fun hasMore() = at < end
        fun byte(): Int { if (at >= end) throw IOException("Truncated"); return data[at++].toInt() and 0xff }
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                val b = byte()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            throw IOException("Bad varint")
        }
        fun bytes(count: Int): ByteArray {
            if (count < 0 || count > end - at) throw IOException("Truncated")
            return data.copyOfRange(at, at + count).also { at += count }
        }
        fun lengthPrefixed(): ByteArray = bytes(varint().let { if (it > Int.MAX_VALUE) throw IOException("Too long") else it.toInt() })
        fun fixed32(): Long = u32(bytes(4), 0)
        fun fixed64(): Long = fixed64(bytes(8), 0)
    }

    companion object {
        private const val LOG_BLOCK = 32768
        private const val LOG_HEADER = 7
        private const val FOOTER = 48
        private const val BLOCK_TRAILER = 5
        private const val TABLE_MAGIC = -0x24b88adb747f04a9L // 0xdb4775248b80fb57

        private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)
        fun u32(b: ByteArray, at: Int): Long =
            (b[at].toLong() and 0xff) or ((b[at + 1].toLong() and 0xff) shl 8) or
                ((b[at + 2].toLong() and 0xff) shl 16) or ((b[at + 3].toLong() and 0xff) shl 24)
        fun fixed64(b: ByteArray, at: Int): Long = u32(b, at) or (u32(b, at + 4) shl 32)
    }
}

/** CRC-32C (Castagnoli) with LevelDB's mask; java.util.zip.CRC32C needs API 26. */
object Crc32c {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0x82F63B78.toInt() else c ushr 1 }
        c
    }

    fun of(data: ByteArray, offset: Int, length: Int): Long {
        var crc = -1
        for (i in offset until offset + length) crc = table[(crc xor data[i].toInt()) and 0xff] xor (crc ushr 8)
        return (crc.inv().toLong() and 0xffffffffL)
    }

    fun mask(crc: Long): Long = ((((crc ushr 15) or (crc shl 17)) and 0xffffffffL) + 0xa282ead8L) and 0xffffffffL
    fun unmask(masked: Long): Long {
        val rot = (masked - 0xa282ead8L) and 0xffffffffL
        return ((rot ushr 17) or (rot shl 15)) and 0xffffffffL
    }
}

/** Snappy block decompression (raw format, as LevelDB stores it). */
object Snappy {
    fun decompress(input: ByteArray, offset: Int = 0, length: Int = input.size): ByteArray {
        var at = offset
        val end = offset + length
        fun next(): Int { if (at >= end) throw IOException("Truncated snappy"); return input[at++].toInt() and 0xff }
        var size = 0L
        var shift = 0
        while (true) {
            val b = next()
            size = size or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 28) throw IOException("Bad snappy length")
        }
        if (size > 64L * 1024 * 1024) throw IOException("Snappy block too large")
        val out = ByteArray(size.toInt())
        var written = 0
        while (at < end) {
            val tag = next()
            when (tag and 3) {
                0 -> {
                    var literal = tag ushr 2
                    if (literal >= 60) {
                        val bytes = literal - 59
                        literal = 0
                        for (i in 0 until bytes) literal = literal or (next() shl (8 * i))
                    }
                    literal += 1
                    if (literal < 0 || literal > end - at || literal > out.size - written) throw IOException("Bad snappy literal")
                    System.arraycopy(input, at, out, written, literal)
                    at += literal
                    written += literal
                }
                else -> {
                    val copy: Int
                    val distance: Int
                    when (tag and 3) {
                        1 -> { copy = ((tag ushr 2) and 7) + 4; distance = ((tag ushr 5) shl 8) or next() }
                        2 -> { copy = (tag ushr 2) + 1; distance = next() or (next() shl 8) }
                        else -> { copy = (tag ushr 2) + 1; distance = next() or (next() shl 8) or (next() shl 16) or (next() shl 24) }
                    }
                    if (distance <= 0 || distance > written || copy > out.size - written) throw IOException("Bad snappy copy")
                    for (i in 0 until copy) out[written + i] = out[written - distance + i]
                    written += copy
                }
            }
        }
        if (written != out.size) throw IOException("Snappy length mismatch")
        return out
    }
}
