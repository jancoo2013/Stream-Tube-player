// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportedWatchIndexTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = 300 * DAY_MS
    private val watched = "watched0001"
    private val fresh = "fresh000001"
    private fun preview(vararg ids: String) = TakeoutPreview(
        mapOf(TakeoutKind.WATCH to ids.size), 0, 0, mapOf("science" to ImportedWeight(1.0, 2.0)),
        watchIds = ImportedWatchIds(ids.toSet()))
    private fun hit(id: String, title: String) = LabProvider.Hit(id, title, "Synthetic channel", null,
        300, -1, null, "UC" + "a".repeat(22), now)

    // Test the real authenticated envelope format with a JVM key. Hardware-backed
    // Android Keystore behavior is a separate device-level validation.
    private class TestCipher : ImportedWatchKeyCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun seal(keyBytes: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(keyBytes)
        }
        override fun open(envelope: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, envelope.copyOfRange(0, 12)))
            return cipher.doFinal(envelope.copyOfRange(12, envelope.size))
        }
    }

    @Test fun optInIsRequiredAndMergeIsIdempotentWithoutRawIds() {
        val name = "rec12-consent.db"
        context.deleteDatabase(name)
        val wrapper = TestCipher()
        LibraryDb(context, name, importedWatchKeyCipher = wrapper).use { db ->
            val sample = preview(watched)
            db.transaction { db.applyTakeout(sample, TakeoutMode.MERGE) }
            assertEquals(ImportedWatchState.None, db.importedWatchIndex(db.policy().takeoutRevision))
            db.transaction { db.applyTakeout(sample, TakeoutMode.MERGE, excludeImportedWatches = true) }
            val revision = db.policy().takeoutRevision
            db.transaction { db.applyTakeout(sample, TakeoutMode.MERGE, excludeImportedWatches = true) }
            assertEquals(revision, db.policy().takeoutRevision)
            val fingerprints = db.rows("SELECT fingerprint FROM rec_import_watch") { it.getString(0) }
            assertEquals(1, fingerprints.size)
            assertEquals(32, fingerprints.single().length)
            assertFalse(fingerprints.single().contains(watched))
            assertTrue(db.rows("SELECT id FROM videos WHERE id=?", watched) { true }.isEmpty())
            assertTrue(db.confirmedWatchCounts().isEmpty())
            assertTrue((db.importedWatchIndex(revision) as ImportedWatchState.Ready).index.contains(watched))
        }
        LibraryDb(context, name, importedWatchKeyCipher = wrapper).use { db ->
            assertTrue((db.importedWatchIndex(db.policy().takeoutRevision) as ImportedWatchState.Ready).index.contains(watched))
            db.transaction { db.applyTakeout(preview(fresh), TakeoutMode.MERGE, excludeImportedWatches = true) }
            assertEquals(2, (db.importedWatchIndex(db.policy().takeoutRevision) as ImportedWatchState.Ready).index.size)
            db.transaction { db.removeTakeout() }
            assertEquals(ImportedWatchState.None, db.importedWatchIndex(db.policy().takeoutRevision))
            assertFalse(db.hasTakeout())
            assertEquals(0, db.rows("SELECT count(*) FROM rec_import_watch_key") { it.getInt(0) }.single())
        }
    }

    @Test fun homeExcludesImportedWatchesUntilTwoConfirmedLocalVisits() {
        for (engine in listOf(false, true)) {
            val name = "rec12-feed-$engine.db"
            context.deleteDatabase(name)
            LibraryDb(context, name, importedWatchKeyCipher = TestCipher()).use { db ->
                db.recSetting("languages", "en")
                db.recSetting("engine2", engine.toString())
                val old = hit(watched, "The astronomy telescope guide")
                val new = (1..25).map { n ->
                    val code = "${'a' + n / 26}${'a' + n % 26}"
                    hit(n.toString().padStart(11, '0'), "The guide ${code}topic ${code}detail ${code}record")
                }
                db.writeCache("public:overview", listOf(old) + new, now)
                val before = db.recommendations(now = now)
                assertTrue(before.rows.any { it.hit.id() == watched })
                db.transaction { db.applyTakeout(preview(watched), TakeoutMode.MERGE, excludeImportedWatches = true) }
                assertFalse(db.recommendations(now = now).rows.any { it.hit.id() == watched })
                assertTrue(db.confirmedWatchCounts().isEmpty())
                val epoch = db.policy().epoch
                db.watched(old, now)
                fun view(key: String) = ViewingSummary(key, epoch, 100_000, 100_000, 100_000, 0, 0, 0, 0, false, 300_000,
                    foregroundActive = 100_000, foregroundCovered = 100_000)
                db.saveViewing(old, view("first"), now)
                assertFalse(db.recommendations(now = now).rows.any { it.hit.id() == watched })
                db.saveViewing(old, view("second"), now + 1)
                val rows = db.recommendations(now = now + 2).rows
                assertTrue(rows.any { it.hit.id() == watched && it.repeatWatch })
                assertTrue(rows.indices.all { end -> rows.take(end + 1).count { it.repeatWatch } * 20 <= end + 1 })
            }
        }
    }

    @Test fun lostKeyIsReportedAndRemovingImportRecovers() {
        val name = "rec12-key-lost.db"
        context.deleteDatabase(name)
        LibraryDb(context, name, importedWatchKeyCipher = TestCipher()).use { db ->
            db.transaction { db.applyTakeout(preview(watched), TakeoutMode.MERGE, excludeImportedWatches = true) }
        }
        LibraryDb(context, name, importedWatchKeyCipher = TestCipher()).use { db ->
            assertEquals(ImportedWatchState.Unavailable, db.importedWatchIndex(db.policy().takeoutRevision))
            assertTrue(db.recommendations(now = now).importedWatchIndexUnavailable)
            db.transaction { db.removeTakeout() }
            assertEquals(ImportedWatchState.None, db.importedWatchIndex(db.policy().takeoutRevision))
        }
    }
}
