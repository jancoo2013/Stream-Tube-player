// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TakeoutArchiveTest {
    private val now = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli()
    private val channel = "UC" + "s".repeat(22)
    private val video = "QaBcde12345"

    private fun watch(id: String = video, time: String = "2026-11-29T01:02:03.123Z", title: String = "Quantum physics") =
        """{"header":"YouTube","title":"Watched $title","titleUrl":"https://www.youtube.com/watch?v=$id","time":"$time","subtitles":[{"name":"Synthetic channel","url":"https://www.youtube.com/channel/$channel"}]}"""

    private fun parse(name: String, bytes: ByteArray, checkpoint: () -> Unit = {}) =
        TakeoutArchive.parse({ ByteArrayInputStream(bytes) }, name, now, checkpoint)

    private fun parse(name: String, content: String) = parse(name, content.toByteArray())

    private fun events(name: String, content: String): List<TakeoutEvent> = buildList {
        TakeoutFormats.parse(content.reader(), checkNotNull(TakeoutFormats.source(name, false)), now) {
            if (it != null) add(it)
        }
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val result = ByteArrayOutputStream()
        ZipOutputStream(result).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return result.toByteArray()
    }

    @Test fun streamedJsonValidatesIdsTimestampsAndSkipsAdvertisingAndDuplicates() {
        val ad = watch("Ads00012345").dropLast(1) + ""","details":[{"name":"From Google Ads"}]}"""
        val badHost = watch().replace("www.youtube.com", "www.youtube.com.example.test")
        val badId = watch("bad_ID")
        val badDate = watch(time = "2030-11-29T01:02:03Z")
        val result = parse("watch-history.json", "[\uFEFF]".replace("\uFEFF",
            listOf(watch(), watch(), ad, badHost, badId, badDate, "null").joinToString()))
        assertEquals(mapOf(TakeoutKind.WATCH to 1), result.counts)
        assertEquals(6, result.skipped)
        val event = events("watch-history.json", "[${watch()}]").single()
        assertEquals(video, event.video)
        assertEquals(channel, event.channel)
        assertEquals(Instant.parse("2026-11-29T01:02:03.123Z").toEpochMilli(), event.stamp)
        assertEquals(listOf("science"), ManualInterests.importTopicIds(event.topics).toList())
        assertEquals(0, result.topics.size) // one watch alone does not create an interest
        assertEquals(setOf(video), result.watchIds.values)
        assertFalse(result.canConfirm(false))
        assertTrue(result.canConfirm(false, excludeImportedWatches = true))
        assertFalse(result.toString().contains(video))
    }

    @Test fun searchAcceptsYoutubeResultsAndKeepsOnlyDerivedSignals() {
        val synthetic = "synthetic+chess+query"
        val rows = (25..27).joinToString { day ->
            """{"title":"Searched for synthetic chess query","titleUrl":"https://www.youtube.com/results?search_query=$synthetic","time":"2026-11-${day}T01:02:03Z"}"""
        }
        val result = parse("search-history.json", "\uFEFF[$rows]")
        assertEquals(mapOf(TakeoutKind.SEARCH to 3), result.counts)
        assertEquals(1, result.topics.size)
        assertTrue(events("search-history.json", "[$rows]").all { it.video == null && it.channel == null && "synthetic" !in it.key })
    }

    @Test fun htmlTreatsActiveMarkupAsInertAndProducesTheSameWatchIdentity() {
        val html = """
            <html><body><div class="outer-cell demo"><div class="content-cell mdl-typography--body-1">
            Watched <a href="https://www.youtube.com/watch?v=$video">Quantum physics &amp; astronomy</a><br>
            <a href="https://www.youtube.com/channel/$channel">Synthetic channel</a><br>
            Nov 29, 2026, 1:02:03 AM UTC
            <script>document.location='https://example.test/private'</script>
            <iframe src="https://example.test/private"></iframe>
            </div></div></body></html>
        """.trimIndent()
        val event = events("watch-history.html", html).single()
        assertEquals(video, event.video)
        assertEquals(channel, event.channel)
        assertEquals(events("watch-history.json", "[${watch()}]").single().key, event.key)
        val search = html.replace("Watched", "Searched for")
            .replace("/watch?v=$video", "/results?search_query=chess")
        assertEquals(1, parse("search-history.html", search).counts[TakeoutKind.SEARCH])
    }

    @Test fun subscriptionsAndPlaylistRowsSupportQuotedCsvAndMissingOptionalData() {
        val csv = "Channel ID,Channel URL,Channel title\r\n$channel,https://www.youtube.com/channel/$channel,\"Chess, \"\"Club\"\"\nChannel\"\r\n"
        val liked = "$video,2026-11-29T01:02:03+0000\r\n"
        val saved = "Playlist Id,Title\nXX,Example\n\nVideo ID,Time Added\n$video,\n"
        val result = parse("download", zip(
            "Takeout/YouTube and YouTube Music/subscriptions/subscriptions.csv" to csv.toByteArray(),
            "Takeout/YouTube and YouTube Music/playlists/Liked videos-videos.csv" to
                ("Video ID,Playlist Video Creation Timestamp\r\n" + liked).toByteArray(),
            "Takeout/YouTube and YouTube Music/playlists/Watch later-videos.csv" to saved.toByteArray(),
            "Takeout/My Activity/Other/watch-history.json" to "[]".toByteArray(),
            "Takeout/archive_browser.html" to "<html></html>".toByteArray(),
        ))
        assertEquals(mapOf(TakeoutKind.SUBSCRIPTION to 1, TakeoutKind.LIKE to 1, TakeoutKind.SAVED to 1), result.counts)
        assertEquals(channel, events("subscriptions.csv", csv).single().channel)
        assertEquals(Instant.parse("2026-11-29T01:02:03Z").toEpochMilli(),
            events("Liked videos-videos.csv", "Video ID,Playlist Video Creation Timestamp\r\n" + liked).single().stamp)
        assertNull(events("Watch later-videos.csv", saved).single().stamp)
        assertEquals(1, result.topics.size)
        assertEquals(2, result.unsupportedFiles)
        assertEquals(mapOf(TakeoutKind.SUBSCRIPTION to 1), parse("subscriptions.csv", csv).counts)
    }

    @Test fun commonLocalizedHtmlAndJsonFormatsShareAnIdentity() {
        val html = """
            <html><body><div class="outer-cell"><div class="content-cell mdl-typography--body-1">
            Просмотрено <a href="https://www.youtube.com/watch?v=$video">Эта шахматная партия</a><br>
            <a href="https://www.youtube.com/@fixture">Шахматная школа</a><br>
            29 нояб. 2026 г., 04:02:03 МСК
            </div></div></body></html>
        """.trimIndent()
        val json = "[${watch(title = "Шахматная партия")}]"
        val result = parse("takeout.zip", zip(
            "Takeout/YouTube и YouTube Музыка/История/История–просмотров (1).html" to html.toByteArray(),
            "Takeout/YouTube и YouTube Музыка/История/история_просмотров.json" to json.toByteArray()
        ))
        assertEquals(1, result.counts[TakeoutKind.WATCH])
        assertEquals(1, result.skipped)
        val undated = parse("watch-history.json", "[]")
        assertEquals(0, undated.counts[TakeoutKind.WATCH])
        assertTrue(undated.topics.isEmpty())
    }

    @Test fun zipTruncatedAfterPayloadCannotProducePreview() {
        val source = zip("watch-history.json" to "[${watch()}]".toByteArray())
        assertThrows(java.util.zip.ZipException::class.java) { parse("input.zip", source.copyOf(source.size - 22)) }
        assertEquals(TakeoutIssue.INVALID,
            assertThrows(TakeoutException::class.java) { parse("input.zip", "fake zip") }.issue)
    }

    @Test fun traversalDuplicatePathsAndOverExpansionAreRejectedBeforePreview() {
        val watch = "[${watch()}]".toByteArray()
        for (name in listOf("../watch-history.json", "/watch-history.json", "dir\\watch-history.json", "C:/watch-history.json")) {
            val data = zip(name to watch)
            assertEquals(TakeoutIssue.INVALID,
                assertThrows(TakeoutException::class.java) { parse("input.zip", data) }.issue)
            }
        val duplicate = zip("history/watch-history.json" to watch, "history/Watch-History.json" to watch)
        assertEquals(TakeoutIssue.INVALID, assertThrows(TakeoutException::class.java) {
            parse("input.zip", duplicate)
        }.issue)
        val expansion = zip("unused.txt" to ByteArray(9 * 1024 * 1024))
        assertEquals(TakeoutIssue.LIMIT,
            assertThrows(TakeoutException::class.java) { parse("input.zip", expansion) }.issue)
    }

    @Test fun unexpectedFormatMalformedJsonAndOversizedSkippedJsonFieldsFail() {
        assertEquals(TakeoutIssue.UNSUPPORTED, assertThrows(TakeoutException::class.java) {
            parse("other.json", "[]")
        }.issue)
        assertThrows(java.io.IOException::class.java) {
            parse("watch-history.json", "[${watch()},")
        }
        val giant = "a".repeat(17 * 1024)
        val content = """[{"ignored":"$giant"}]"""
        assertEquals(TakeoutIssue.LIMIT, assertThrows(TakeoutException::class.java) {
            parse("watch-history.json", content)
        }.issue)
    }

    @Test fun largeHistoryAndCancelledZipCanBeRetried() {
        val rows = (0 until 25_000).joinToString(",", "[", "]") { watch(it.toString().padStart(11, '0')) }
        var progress = 0
        val result = TakeoutArchive.parse({ rows.byteInputStream() }, "watch-history.json", now,
            progress = { progress = it })
        assertEquals(25_000, result.counts.getValue(TakeoutKind.WATCH))
        assertTrue(progress in 24_000..25_000)
        val zipped = zip("watch-history.json" to rows.toByteArray())
        var reads = 0
        assertThrows(CancellationException::class.java) {
            parse("takeout.zip", zipped) { if (++reads == 40) throw CancellationException() }
        }
        assertEquals(25_000, parse("takeout.zip", zipped).counts.getValue(TakeoutKind.WATCH))
    }

    @Test fun shareRequiresAGrantedSingleContentUriAndZipMime() {
        fun share(uri: String, mime: String, granted: Boolean) = Intent(Intent.ACTION_SEND)
            .setType(mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).apply {
                if (granted) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        val path = "content://takeout.test/archive"
        assertEquals(Uri.parse(path), takeoutShare(share(path, "application/zip", true)))
        assertNull(takeoutShare(share(path, "application/zip", false)))
        assertNull(takeoutShare(share(path, "text/html", true)))
        assertNull(takeoutShare(share("file:///data/local/example.zip", "application/zip", true)))
        assertNull(takeoutShare(share("https://example.test/data.zip", "application/zip", true)))
    }

    @Test fun documentSelectionNeverPersistsAccessGrantOrPrivateDocumentUri() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://takeout.test/private-archive")
        val archive = zip("subscriptions.csv" to
            "Channel ID,Channel title\n$channel,Chess Club\n".toByteArray())
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { archive.inputStream() }
        val factory = ViewModelProvider.AndroidViewModelFactory(app)
        val firstStore = ViewModelStore()
        val secondStore = ViewModelStore()
        try {
            val first = ViewModelProvider(firstStore, factory)[TakeoutViewModel::class.java]
            first.open()
            first.select(uri)
            waitFor { first.ui.value is TakeoutUi.Review }
            assertTrue(app.contentResolver.persistedUriPermissions.none { it.uri == uri })
            assertTrue(app.cacheDir.listFiles().orEmpty().none { it.name.startsWith("stream-takeout-preview-") })
            assertFalse(app.getSharedPreferences("takeout_pending", 0)
                .contains("selected_archive_uri"))
            firstStore.clear()

            val restored = ViewModelProvider(secondStore, factory)[TakeoutViewModel::class.java]
            restored.restore(null)
            waitFor { restored.ui.value == TakeoutUi.Closed }
            assertTrue(app.contentResolver.persistedUriPermissions.none { it.uri == uri })
            LibraryDb(app).use { assertFalse(it.hasTakeout()) }
        } finally {
            firstStore.clear()
            secondStore.clear()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("Import state did not settle", condition())
    }
}
