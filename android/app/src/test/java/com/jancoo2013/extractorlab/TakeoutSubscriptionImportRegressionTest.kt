// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TakeoutSubscriptionImportRegressionTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = 1796083200000L
    private val first = "UC" + "a".repeat(22)
    private val second = "UC" + "b".repeat(22)
    private val csv = "Channel ID,Channel URL,Channel Title\n$first,https://www.youtube.com/channel/$first,Example\n"
    private fun parse(name: String, text: String) = TakeoutArchive.parse({ text.byteInputStream() }, name, now)
    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { out ->
            for ((name, contents) in files) {
                out.putNextEntry(ZipEntry(name))
                out.write(contents.toByteArray())
                out.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test fun localizedArchiveAndHeaderWithNonbreakingSpacesRetainsEveryChannel() {
        val data = zip("Архиватор/YouTube и YouTube Music/Подписки/Список подписок.csv" to
            "\uFEFFИдентификатор\u00a0канала,URL-адрес канала,Название канала\r\n" +
            "$first,https://www.youtube.com/channel/$first,Канал 1\r\n" +
            "$second,https://www.youtube.com/channel/$second,Канал 2\r\n")
        val preview = TakeoutArchive.parse({ data.inputStream() }, "takeout.zip", now)
        assertEquals(listOf(first, second), preview.subscriptions.map { it.id })
        assertEquals(2, preview.counts[TakeoutKind.SUBSCRIPTION])
        assertTrue(preview.canConfirm(true))
    }

    @Test fun standaloneRenamedCsvIsRecognizedByChannelHeader() {
        assertEquals(first, parse("downloaded-export.csv", csv).subscriptions.single().id)
        assertEquals(TakeoutIssue.UNSUPPORTED, assertThrows(TakeoutException::class.java) {
            parse("unrelated.csv", "Video ID,Title\nabcdefghijk,Other\n")
        }.issue)
    }

    @Test fun canonicalChannelUrlRecoversMissingIdButRejectsForeignHosts() {
        val preview = parse("subscriptions.csv",
            "Channel ID,Channel URL,Channel Name\n,https://www.youtube.com/channel/$first,Example\n" +
            ",https://evil.example/channel/$second,Wrong\n")
        assertEquals(listOf(first), preview.subscriptions.map { it.id })
        assertEquals(1, preview.skipped)
        val urlOnly = parse("subscriptions.csv",
            "Channel URL,Channel Title\nhttps://www.youtube.com/channel/$second,Second\n")
        assertEquals(second, urlOnly.subscriptions.single().id)
    }

    @Test fun missingAndUnrecognizedSubscriptionsAreDistinguishable() {
        val without = parse("watch-history.json", "[]")
        assertFalse(TakeoutKind.SUBSCRIPTION in without.counts)
        val invalid = parse("subscriptions.csv", "Channel ID,Channel Title\ninvalid,Example\n")
        assertEquals(0, invalid.counts[TakeoutKind.SUBSCRIPTION])
        assertTrue(invalid.subscriptions.isEmpty())
        assertFalse(invalid.canConfirm(true))
    }

    @Test fun explicitSaveFromParsedArchiveWorksWithoutDetectedTopicsAndSurvivesReopen() {
        val preview = parse("subscriptions.csv", csv)
        assertTrue(preview.topics.isEmpty())
        assertTrue(preview.canConfirm(true))
        assertFalse(preview.canConfirm(false))
        val name = "takeout-subscriptions-end-to-end.db"
        context.deleteDatabase(name)
        LibraryDb(context, name, requireCurrentEngine = true).use { db ->
            assertEquals(1, db.transaction { db.applyTakeout(preview, TakeoutMode.MERGE, true) })
            assertEquals(0, db.transaction { db.applyTakeout(preview, TakeoutMode.MERGE, true) })
        }
        LibraryDb(context, name, requireCurrentEngine = true).use { db ->
            assertEquals(listOf(first), db.subscriptions().map { it.id })
            assertTrue(db.policy().engine2Active())
        }
    }

    @Test fun combinedImportWithExplicitConsentKeepsPreviouslySavedChannels() {
        val preview = parse("subscriptions.csv", csv)
        val combined = preview.copy(topics = mapOf("science" to ImportedWeight(1.0, 2.0)))
        assertTrue(combined.canConfirm(true))
        assertTrue(combined.canConfirm(false))
        val name = "takeout-subscriptions-combined.db"
        context.deleteDatabase(name)
        LibraryDb(context, name, requireCurrentEngine = true).use { db ->
            db.transaction { db.execute("INSERT INTO subscriptions(id,name,avatar) VALUES(?,?,NULL)", second, "Existing") }
            db.transaction { db.applyTakeout(combined, TakeoutMode.REPLACE_LEARNED, true) }
            assertEquals(setOf(first, second), db.subscriptions().map { it.id }.toSet())
            assertEquals(setOf("science"), db.learned(now, true).imported.topics.keys)
        }
    }
}
