// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TakeoutSubscriptionsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = 1796083200000L
    private val channel = "UC" + "a".repeat(22)
    private val second = "UC" + "b".repeat(22)

    @Test fun parserRetainsSubscriptionIdentitiesAndDeduplicates() {
        val csv = "Channel ID,Channel URL,Channel Title\n" +
            "$channel,https://www.youtube.com/channel/$channel,Example Channel\n" +
            "$channel,https://www.youtube.com/channel/$channel,Other Name\n" +
            "$second,https://www.youtube.com/channel/$second,Another Channel\n"
        val preview = TakeoutArchive.parse({ ByteArrayInputStream(csv.toByteArray()) },
            "subscriptions.csv", now)
        assertEquals(2, preview.counts[TakeoutKind.SUBSCRIPTION])
        assertEquals(listOf(TakeoutSubscription(channel, "Example Channel"),
            TakeoutSubscription(second, "Another Channel")), preview.subscriptions)
    }

    @Test fun explicitConsentAllowsSubscriptionsOnlyWithoutChangingProfile() {
        LibraryDb(context, "rec01-consent.db").use { db ->
            val preview = TakeoutPreview(emptyMap(), 0, 0, emptyMap(),
                listOf(TakeoutSubscription(channel, "Example")))
            assertThrows(TakeoutException::class.java) {
                db.transaction { db.applyTakeout(preview, TakeoutMode.MERGE) }
            }
            assertTrue(db.subscriptions().isEmpty())
            assertEquals(1, db.transaction { db.applyTakeout(preview, TakeoutMode.REPLACE_LEARNED, true) })
            assertEquals("Example", db.subscriptions().single().name)
            assertEquals(0L, db.policy().takeoutRevision)
            // Subscriptions are library state, not learned profile evidence.
            assertFalse(db.learned(now, true).hasInterests)
            assertEquals(setOf(channel), db.learned(now, true).subscribed)
            assertTrue(db.learned(now, false).subscribed.isEmpty())
            assertFalse(db.hasTakeout())
            db.transaction { db.resetProfile() }
            assertFalse(db.learned(now, true).hasInterests)
            assertEquals(setOf(channel), db.learned(now, true).subscribed)
        }
    }

    @Test fun mergePreservesExistingMetadataAndDoesNotPersistActivity() {
        LibraryDb(context, "rec01-merge.db").use { db ->
            db.transaction {
                db.execute("INSERT INTO subscriptions(id,name,avatar,refreshed_ms) VALUES(?,?,?,?)",
                    channel, "Existing", null, now)
                val preview = TakeoutPreview(emptyMap(), 0, 0, mapOf("science" to ImportedWeight(1.0, 2.0)),
                    listOf(TakeoutSubscription(channel, "Overwritten"),
                        TakeoutSubscription(second, "New"), TakeoutSubscription(second, "Duplicate"),
                        TakeoutSubscription("invalid", "Invalid")))
                assertEquals(1, db.applyTakeout(preview, TakeoutMode.MERGE, true))
                assertEquals(0, db.applyTakeout(preview, TakeoutMode.MERGE, true))
                assertEquals("Existing", db.subscriptions().first { it.id == channel }.name)
                assertEquals(now, db.subscriptions().first { it.id == channel }.refreshed)
                assertEquals(setOf(channel, second), db.learned(now, true).subscribed)
                assertTrue(db.rows("SELECT 1 FROM rec_evidence") { true }.isEmpty())
                assertTrue(db.rows("SELECT 1 FROM videos") { true }.isEmpty())
                db.removeTakeout()
                assertEquals(2, db.subscriptions().size)
                db.unsubscribe(second)
                assertEquals(setOf(channel), db.learned(now, true).subscribed)
            }
        }
    }

    @Test fun aggregateOnlyImportStillDiscardsChannelIdentities() {
        LibraryDb(context, "rec01-optout.db").use { db ->
            val preview = TakeoutPreview(emptyMap(), 0, 0, mapOf("science" to ImportedWeight(1.0, 2.0)),
                listOf(TakeoutSubscription(channel, "Example")))
            assertEquals(0, db.transaction { db.applyTakeout(preview, TakeoutMode.MERGE) })
            assertTrue(db.subscriptions().isEmpty())
            assertTrue(db.learned(now, true).subscribed.isEmpty())
            assertTrue(db.hasTakeout())
        }
    }
}
