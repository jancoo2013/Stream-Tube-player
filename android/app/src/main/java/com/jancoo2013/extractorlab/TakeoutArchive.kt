// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipException

internal enum class TakeoutKind { SUBSCRIPTION, WATCH, SEARCH, LIKE, SAVED }
internal data class TakeoutEvent(
    val key: String,
    val kind: TakeoutKind,
    val video: String?,
    val channel: String?,
    val stamp: Long?,
    val topics: Long,
    val subscriptionName: String? = null,
)
internal data class TakeoutPreview(
    val counts: Map<TakeoutKind, Int>,
    val skipped: Int,
    val unsupportedFiles: Int,
    val topics: Map<String, ImportedWeight>,
    val subscriptions: List<TakeoutSubscription> = emptyList(),
    val watchIds: ImportedWatchIds = ImportedWatchIds(),
)
internal data class TakeoutSubscription(val id: String, val name: String?)

internal fun TakeoutPreview.canConfirm(importSubscriptions: Boolean, excludeImportedWatches: Boolean = false): Boolean =
    topics.isNotEmpty() || (importSubscriptions && subscriptions.isNotEmpty()) ||
        (excludeImportedWatches && watchIds.size > 0)
internal enum class TakeoutIssue { UNSUPPORTED, EMPTY, INVALID, LIMIT, READ }
internal class TakeoutException(val issue: TakeoutIssue) : IOException()
internal const val TAKEOUT_EVENT_LIMIT = 150_000
private const val MIB = 1024L * 1024
private const val FILE_LIMIT = 256 * MIB
private const val ZIP_TOTAL_LIMIT = 768 * MIB
private const val ZIP_ENTRY_LIMIT = 2048
private const val ZIP_DIRECTORY_LIMIT = 8 * 1024 * 1024
private const val ZIP_END_SIZE = 22
private const val ZIP_END_WINDOW = ZIP_END_SIZE + 65_535

internal object TakeoutArchive {
    fun parse(
        open: () -> InputStream,
        name: String,
        now: Long,
        checkpoint: () -> Unit = {},
        progress: (Int) -> Unit = {},
    ): TakeoutPreview {
        val events = linkedMapOf<String, TakeoutEvent>()
        val present = mutableSetOf<TakeoutKind>()
        var skipped = 0
        var total = 0
        var unsupported = 0
        fun register(event: TakeoutEvent?) {
            if (++total > TAKEOUT_EVENT_LIMIT * 2) throw TakeoutException(TakeoutIssue.LIMIT)
            if (total % 256 == 0) {
                checkpoint()
                progress(total)
            }
            if (event == null) {
                skipped++
                return
            }
            val prior = events[event.key]
            if (prior != null) {
                skipped++
                // Duplicate JSON/HTML representations can contain complementary metadata.
                events[event.key] = prior.copy(
                    channel = prior.channel ?: event.channel,
                    stamp = maxOf(prior.stamp ?: 0, event.stamp ?: 0).takeIf { it > 0 },
                    topics = prior.topics or event.topics,
                    subscriptionName = prior.subscriptionName ?: event.subscriptionName,
                )
            } else {
                if (events.size >= TAKEOUT_EVENT_LIMIT) throw TakeoutException(TakeoutIssue.LIMIT)
                events[event.key] = event
            }
        }
        fun readFile(input: InputStream, source: TakeoutSource) {
            present += source.kind
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            val reader = InputStreamReader(input, decoder).buffered()
            reader.mark(1)
            if (reader.read() != '\uFEFF'.code) reader.reset()
            TakeoutFormats.parse(reader, source, now, ::register)
            // Ensure validation covers every byte, including after the last record.
            reader.drain()
        }

        open().buffered().use { input ->
            input.mark(4)
            val signature = input.readNBytes(4)
            input.reset()
            val zip = signature.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04)) ||
                signature.contentEquals(byteArrayOf(0x50, 0x4b, 0x05, 0x06))
            if (zip) {
                unsupported = readZip(capped(input, FILE_LIMIT, checkpoint), checkpoint, ::readFile)
            } else {
                if (name.endsWith(".zip", ignoreCase = true)) throw TakeoutException(TakeoutIssue.INVALID)
                val source = TakeoutFormats.source(name, inArchive = false)
                    ?: throw TakeoutException(TakeoutIssue.UNSUPPORTED)
                readFile(capped(input, FILE_LIMIT, checkpoint), source)
            }
        }
        if (present.isEmpty()) throw TakeoutException(TakeoutIssue.UNSUPPORTED)
        val counts = present.associateWith { 0 }.toMutableMap()
        for (event in events.values) counts.merge(event.kind, 1, Int::plus)
        val accumulator = ImportSignalAccumulator(now)
        events.values.forEachIndexed { index, event ->
            if (index % 256 == 0) checkpoint()
            accumulator.add(event)
        }
        val subscriptions = events.values.asSequence().filter { it.kind == TakeoutKind.SUBSCRIPTION }
            .mapNotNull { event -> event.channel?.let { TakeoutSubscription(it, event.subscriptionName) } }.toList()
        val watchIds = events.values.asSequence().filter { it.kind == TakeoutKind.WATCH }
            .mapNotNull { it.video?.takeIf(NetworkPolicy::validId) }.toSet()
        checkpoint()
        return TakeoutPreview(counts, skipped, unsupported, accumulator.build().topics, subscriptions, ImportedWatchIds(watchIds))
    }

    private fun readZip(
        input: InputStream,
        checkpoint: () -> Unit,
        readFile: (InputStream, TakeoutSource) -> Unit,
    ): Int {
        val tail = ZipTail(input)
        return ZipInputStream(tail).use { zip ->
            val entries = linkedMapOf<String, ZipEntry>()
            val paths = hashSetOf<String>()
            var total = 0L
            var unsupported = 0
            while (true) {
                checkpoint()
                val entry = zip.nextEntry ?: break
                if (entries.size >= ZIP_ENTRY_LIMIT) throw TakeoutException(TakeoutIssue.LIMIT)
                val path = safePath(entry.name)
                if (!paths.add(path.lowercase(Locale.ROOT))) throw TakeoutException(TakeoutIssue.INVALID)
                val limit = minOf(FILE_LIMIT, ZIP_TOTAL_LIMIT - total)
                if (entry.size > limit) throw TakeoutException(TakeoutIssue.LIMIT)
                val limited = capped(zip, limit, checkpoint)
                val source = if (entry.isDirectory) null else TakeoutFormats.source(path, inArchive = true)
                if (source == null) {
                    if (!entry.isDirectory) unsupported++
                    limited.drain()
                } else {
                    // JSON and HTML can describe different records. Merge shared identities
                    // after both have passed the same limits and integrity checks.
                    readFile(limited, source)
                }
                zip.closeEntry()
                total += limited.count
                if (entry.size != limited.count || entry.compressedSize < 0) {
                    throw TakeoutException(TakeoutIssue.INVALID)
                }
                if (entry.size > 8 * MIB && entry.size / 300 > entry.compressedSize) {
                    throw TakeoutException(TakeoutIssue.LIMIT)
                }
                entries[entry.name] = entry
            }
            // ZipInputStream checks local data and CRCs. Check the directory separately
            // so an archive truncated after its last payload is still rejected.
            tail.drain()
            tail.checkDirectory(entries)
            unsupported
        }
    }

    private fun InputStream.drain() {
        val buffer = ByteArray(8192)
        while (read(buffer) >= 0) Unit
    }

    private fun safePath(name: String): String {
        val path = name.removeSuffix("/")
        if (path.length !in 1..1024 || path.any { it < ' ' || it == '\\' || it == ':' } ||
            path.split('/').any { it.isEmpty() || it == "." || it == ".." }
        ) throw TakeoutException(TakeoutIssue.INVALID)
        return path
    }

    private fun Reader.drain() {
        val buffer = CharArray(8192)
        while (read(buffer) >= 0) Unit
    }

    private fun capped(input: InputStream, limit: Long, checkpoint: () -> Unit) =
        object : CountedTakeoutStream(input, limit) {
            override fun beforeRead() = checkpoint()
        }
}

// Retain only the directory window in memory. The user's document is never
// copied to app storage, and a non-seekable document provider works the same way.
private class ZipTail(input: InputStream) : FilterInputStream(input) {
    private val bytes = ByteArray(ZIP_DIRECTORY_LIMIT + ZIP_END_WINDOW)
    private var length = 0L

    override fun read(): Int = super.read().also {
        if (it >= 0) {
            bytes[(length % bytes.size).toInt()] = it.toByte()
            length++
        }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { count ->
        var copied = 0
        while (copied < count) {
            val index = (length % bytes.size).toInt()
            val chunk = minOf(count - copied, bytes.size - index)
            b.copyInto(bytes, index, off + copied, off + copied + chunk)
            length += chunk
            copied += chunk
        }
    }

    private fun range(offset: Long, size: Int): ByteArray {
        if (offset < maxOf(0L, length - bytes.size) || size < 0 || offset + size > length)
            throw ZipException("ZIP directory range")
        val start = (offset % bytes.size).toInt()
        val first = minOf(size, bytes.size - start)
        return ByteArray(size).also {
            bytes.copyInto(it, 0, start, start + first)
            bytes.copyInto(it, first, 0, size - first)
        }
    }

    fun checkDirectory(entries: Map<String, ZipEntry>) {
        val window = minOf(length, ZIP_END_WINDOW.toLong()).toInt()
        val end = ByteBuffer.wrap(range(length - window, window)).order(ByteOrder.LITTLE_ENDIAN)
        for (start in window - ZIP_END_SIZE downTo 0) {
            if (end.getInt(start) != 0x06054b50 || end.u16(start + 20) != window - start - ZIP_END_SIZE) continue
            val count = end.u16(start + 10)
            val size = end.u32(start + 12)
            val offset = end.u32(start + 16)
            if (count > ZIP_ENTRY_LIMIT || size > ZIP_DIRECTORY_LIMIT) throw TakeoutException(TakeoutIssue.LIMIT)
            if (end.u16(start + 4) != 0 || end.u16(start + 6) != 0 || end.u16(start + 8) != count ||
                offset + size != length - window + start || count != entries.size) throw ZipException("ZIP directory")
            checkEntries(ByteBuffer.wrap(range(offset, size.toInt())).order(ByteOrder.LITTLE_ENDIAN), entries, offset)
            return
        }
        throw ZipException("ZIP directory")
    }

    private fun checkEntries(directory: ByteBuffer, entries: Map<String, ZipEntry>, directoryOffset: Long) {
        val names = hashSetOf<String>()
        val offsets = hashSetOf<Long>()
        var position = 0
        repeat(entries.size) {
            if (directory.limit() - position < 46 || directory.getInt(position) != 0x02014b50)
                throw ZipException("ZIP directory entry")
            val nameLength = directory.u16(position + 28)
            val next = position + 46 + nameLength + directory.u16(position + 30) + directory.u16(position + 32)
            if (next > directory.limit() || directory.u16(position + 34) != 0) throw ZipException("ZIP directory entry")
            val nameBytes = ByteArray(nameLength)
            directory.position(position + 46)
            directory.get(nameBytes)
            val name = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(nameBytes)).toString()
            val entry = entries[name] ?: throw ZipException("ZIP directory entry does not match payload")
            val localOffset = directory.u32(position + 42)
            if (!names.add(name) || localOffset >= directoryOffset || !offsets.add(localOffset) ||
                directory.u16(position + 10) != entry.method || directory.u32(position + 16) != entry.crc ||
                directory.u32(position + 20) != entry.compressedSize || directory.u32(position + 24) != entry.size)
                throw ZipException("ZIP directory entry does not match payload")
            position = next
        }
        if (position != directory.limit()) throw ZipException("ZIP directory size")
    }

    private fun ByteBuffer.u16(index: Int) = getShort(index).toInt() and 0xffff
    private fun ByteBuffer.u32(index: Int) = getInt(index).toLong() and 0xffff_ffffL
}

// Count actual bytes, even when ZIP metadata lies. No skip operation bypasses this counter.
private abstract class CountedTakeoutStream(private val input: InputStream, private val limit: Long) : InputStream() {
    var count = 0L
        private set

    protected abstract fun beforeRead()
    override fun read(): Int {
        beforeRead()
        return input.read().also { if (it >= 0) advance(1) }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        beforeRead()
        return input.read(b, off, minOf(len.toLong(), limit - count + 1).toInt()).also { if (it > 0) advance(it) }
    }

    private fun advance(bytes: Int) {
        count += bytes
        if (count > limit) throw TakeoutException(TakeoutIssue.LIMIT)
    }
}
