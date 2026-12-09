// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Rec16IntegrationTest {
    private val now = System.currentTimeMillis()
    private val context get() = RuntimeEnvironment.getApplication()
    private val quantum = "Quantum resonance interference experiments"
    private fun hit(n: Int, channel: Char, title: String) = LabProvider.Hit(
        n.toString().padStart(11, '0'), title, "Studio", null, 30, -1, null,
        "UC" + channel.toString().repeat(22), now
    )

    private fun summary(policy: LearningPolicy, key: String) = ViewingSummary(
        key, policy.epoch, 12_000, 12_000, 12_000, 0, 0, 0, 0, false, 30_000,
        foregroundActive = 12_000, foregroundCovered = 12_000
    )

    private fun tracker(scope: Any, channel: String): HomeImpressions {
        val tracker = HomeImpressions()
        tracker.setScope(scope)
        val cards = (100..111).map {
            VisibleHomeCard(hit(it, 'a', quantum).id(), channel,
                "Optical telescope mirror alignment")
        }
        repeat(9) { tracker.sample(0, it * 100L, cards) }
        return tracker
    }

    @Test fun clearingHistoryInvalidatesImpressionsAndLatePlaybackWithoutErasingPreferences() = runBlocking {
        for (engine in listOf(false, true)) {
            val name = "rec16-clear-$engine.db"
            context.deleteDatabase(name)
            val library = Library(context, name, requireCurrentEngine = engine)
            val observed = hit(1, 'a', quantum)
            val related = hit(2, 'a', "Optical telescope mirror alignment")
            val blocked = hit(3, 'c', "Sourdough starter fermentation")
            library.change {
                recSetting("languages", "en")
                watched(observed, now)
                setSaved(Shelf.FAVORITES, observed, true, now)
                exclude("channel", blocked.channelId(), "Blocked")
                writeCache("public:overview", listOf(related, blocked), now)
            }
            val oldPolicy = library.read { policy() }
            val oldScope = oldPolicy to library.homeImpressionRevision.value
            val stale = summary(oldPolicy, "stale-checkpoint")
            val tracker = tracker(oldScope, observed.channelId())
            val input = checkNotNull(tracker.saturationInput(oldScope, 800))
            val before = readHomeCapture(library, 0, -1, emptySet(), emptySet(),
                saturationScope = oldScope, saturationInput = input)
            assertTrue(before.feed.rows.single { it.hit.id() == related.id() }.score.parts().containsKey("saturation"))
            library.change { clearHistory() }
            val newPolicy = library.read { policy() }
            val newScope = newPolicy to library.homeImpressionRevision.value
            assertTrue(newPolicy.epoch > oldPolicy.epoch)
            assertEquals(oldPolicy.copy(epoch = newPolicy.epoch), newPolicy)
            assertNotEquals(oldScope, newScope)
            assertNull(tracker.saturationInput(newScope, 800))
            library.recordViewing(observed, stale, now + 1)
            library.read {
                assertTrue(shelf(Shelf.HISTORY).isEmpty())
                assertTrue(Shelf.FAVORITES.key in marked(observed.id()))
                assertTrue(blocked.channelId() in recommendationExclusions().channels)
                assertTrue(rows("SELECT key FROM rec_evidence WHERE key=?", stale.visitKey) { it.getString(0) }.isEmpty())
                assertTrue(sessionEvidence(policy(), now + 1, emptySet(), emptySet()).topics.isEmpty())
            }
            val after = readHomeCapture(library, 0, -1, emptySet(), emptySet(),
                saturationScope = oldScope, saturationInput = input)
            assertFalse(after.saturationApplied)
            assertFalse(after.feed.rows.single { it.hit.id() == related.id() }.score.parts().containsKey("saturation"))
            assertFalse(after.feed.rows.any { it.hit.id() == blocked.id() })
        }
    }

    @Test fun sessionReinforcementRejectionAndSaturationRemainIndependentInBothRankers() {
        for (engine in listOf(false, true)) {
            val name = "rec16-signals-$engine.db"
            context.deleteDatabase(name)
            LibraryDb(context, name, requireCurrentEngine = engine).use { db ->
                val rejected = hit(10, 'b', quantum)
                val related = hit(11, 'a', "$quantum laboratory")
                val unrelated = hit(12, 'c', "Bread baking sourdough recipes")
                val watched = hit(13, 'a', "Quantum physics resonance experiments")
                db.writeCache("public:overview", listOf(rejected, related, unrelated), now)
                val policy = db.policy()
                val input = checkNotNull(tracker(policy, related.channelId()).saturationInput(policy, 800))
                fun feed() = db.recommendations(now = now, saturationInput = input).rows.associateBy { it.hit.id() }
                val initial = feed().getValue(related.id()).score.parts().getValue("saturation")
                assertTrue(initial < 0.0)
                db.sessionPreferences.record(watched, summary(policy, "visit"), now)
                val engaged = feed().getValue(related.id()).score.parts()
                assertTrue(engaged.getValue("session") > 0.0)
                assertTrue((engaged["saturation"] ?: 0.0) > initial)
                db.rejectVideo(rejected, now)
                val rows = feed()
                assertFalse(rejected.id() in rows)
                val scored = rows.getValue(related.id()).score.parts()
                assertTrue(scored.getValue("session") > 0.0)
                assertTrue(scored.getValue("rejection") < 0.0)
                assertFalse(rows.getValue(unrelated.id()).score.parts().containsKey("saturation"))
                assertFalse(rows.getValue(unrelated.id()).score.parts().containsKey("rejection"))
                db.undoVideoRejection(rejected.id())
                assertTrue(rejected.id() in feed())
                assertFalse(feed().getValue(related.id()).score.parts().containsKey("rejection"))
                db.exclude("channel", related.channelId(), "Excluded")
                assertFalse(related.id() in feed())
            }
        }
    }
}
