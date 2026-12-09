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
class NegativeFeedbackIntegrationTest {
    private val now = 100 * DAY_MS
    private val title = "Quantum resonance interference experiments"
    private val rejected = hit(1, 'a', title)
    private val second = hit(2, 'b', "$title optics")
    private val related = hit(3, 'c', "$title laboratory")
    private val sameBroadTopic = hit(4, 'a', "Quantum gravity black holes")
    private val unrelated = hit(5, 'd', "Bread baking sourdough recipes")
    private val sparse = hit(6, 'e', "Episode 17")
    private val watch = hit(7, 'f', title)
    private val context get() = RuntimeEnvironment.getApplication()

    private fun hit(n: Int, channel: Char, title: String) = LabProvider.Hit(
        n.toString().padStart(11, '0'), title, "Studio", null, 30, -1, null,
        "UC" + channel.toString().repeat(22), now
    )

    private fun LibraryDb.load() = writeCache("public:overview",
        listOf(rejected, second, related, sameBroadTopic, unrelated, sparse), now)

    private fun LibraryDb.feed(at: Long = now) = recommendations(now = at).rows.associateBy { it.hit.id() }
    private fun Map<String, RecRow>.penalty(hit: LabProvider.Hit) = -(getValue(hit.id()).score.parts()["rejection"] ?: 0.0)
    private fun LibraryDb.summary(key: String, covered: Long) = ViewingSummary(
        key, policy().epoch, covered, covered, covered, 0, 0, 0, 0, false, 30_000,
        foregroundActive = covered, foregroundCovered = covered
    )

    @Test fun exactRejectionUndoAndOtherChannelsWorkInBothEngines() {
        for (engine in listOf(false, true)) LibraryDb(context, "negative-ranking-$engine").use { db ->
            db.recSetting("engine2", engine.toString())
            db.load()
            val baseline = db.feed(now + 1)
            assertTrue(rejected.id() in baseline)
            db.rejectVideo(rejected, now)
            val single = db.feed(now + 1)
            assertFalse(rejected.id() in single)
            assertTrue(single.penalty(related) > 0)
            for (video in listOf(sameBroadTopic, unrelated)) {
                assertEquals(0.0, single.penalty(video), 0.0)
                assertEquals(baseline.getValue(video.id()).score.total(), single.getValue(video.id()).score.total(), 0.0)
            }

            db.rejectVideo(rejected, now + 1)
            assertEquals(single.penalty(related), db.feed(now + 1).penalty(related), 0.0)
            db.rejectVideo(second, now)
            assertTrue(db.feed(now + 1).penalty(related) > single.penalty(related))
            db.undoVideoRejection(second.id())
            db.undoVideoRejection(second.id())
            assertEquals(single.penalty(related), db.feed(now + 1).penalty(related), 0.0)
            assertTrue(second.id() in db.feed(now + 1))
            db.undoVideoRejection(rejected.id())
            assertEquals(0.0, db.feed().penalty(related), 0.0)
            assertTrue(rejected.id() in db.feed())

            db.rejectVideo(sparse, now)
            assertFalse(sparse.id() in db.feed())
            assertNull(db.negativeFeedback(db.policy(), now))
            db.exclude("channel", sameBroadTopic.channelId(), "Studio")
            assertFalse(sameBroadTopic.id() in db.feed())
            assertFalse(rejected.id() in db.feed())
            assertNull(db.negativeFeedback(db.policy(), now))
        }
    }

    @Test fun persistenceClearingAndDisabledSettingsKeepExplicitRestrictions() {
        val name = "negative-persistence"
        LibraryDb(context, name).use { db ->
            db.load()
            db.rejectVideo(rejected, now)
            db.exclude("channel", unrelated.channelId(), "Other channel")
        }
        LibraryDb(context, name).use { db ->
            assertTrue(db.feed().penalty(related) > 0)
            for (key in listOf("learning", "personal")) {
                db.recSetting(key, "false")
                db.rejectVideo(second, now)
                assertFalse(rejected.id() in db.feed())
                assertFalse(second.id() in db.feed())
                assertFalse(unrelated.id() in db.feed())
                assertEquals(0.0, db.feed().penalty(related), 0.0)
                db.recSetting(key, "true")
                db.undoVideoRejection(rejected.id())
                assertEquals(0.0, db.feed().penalty(related), 0.0)
                db.rejectVideo(rejected, now)
                db.undoVideoRejection(second.id())
            }
            db.clearHistory()
            assertFalse(rejected.id() in db.feed())
            assertNull(db.negativeFeedback(db.policy(), now))
            db.rejectVideo(second, now)
            db.resetProfile()
            assertFalse(second.id() in db.feed())
            assertNull(db.negativeFeedback(db.policy(), now))
        }
    }

    @Test fun earlyExitAndWeakViewingNeverAddRejectionAndMeaningfulViewingRecovers() {
        LibraryDb(context, "negative-positive", requireCurrentEngine = true).use { db ->
            db.load()
            db.watched(watch, now)
            assertFalse(db.saveViewing(watch, db.summary("early", 3_000), now))
            assertEquals(0.0, db.feed().penalty(related), 0.0)
            db.rejectVideo(rejected, now)
            val after = now + 10
            val baseline = db.feed(after).penalty(related)
            assertFalse(db.saveViewing(watch, db.summary("weak", 8_000), now + 1))
            assertEquals(baseline, db.feed(after).penalty(related), 0.0)
            val visit = db.summary("meaningful", 15_000)
            assertTrue(db.saveViewing(watch, visit, now + 2))
            val first = db.feed(after).penalty(related)
            assertTrue(first > 0.0 && first < baseline)
            db.saveViewing(watch, visit, now + 3)
            assertEquals(first, db.feed(after).penalty(related), 0.0)
            db.sessionPreferences.record(watch, visit, now + 3)
            val row = db.feed(after).getValue(related.id())
            assertTrue(row.score.parts().getValue("session") > 0.0)
            assertEquals(first, -row.score.parts().getValue("rejection"), 0.0)
            assertTrue(db.saveViewing(watch, visit.copy(visitKey = "independent"), now + 4))
            assertTrue(db.feed(after).penalty(related) < first)
        }
    }

    @Test fun libraryMutationInvalidatesTheHomeFeed() = runBlocking {
        val library = Library(context, "negative-live-feed", requireCurrentEngine = true)
        library.change { load() }
        val revision = library.homeInvalidation.value
        library.change { rejectVideo(rejected, now) }
        assertEquals(revision + 1, library.homeInvalidation.value)
        library.read {
            assertFalse(rejected.id() in feed())
            assertTrue(feed().penalty(related) > 0)
        }
    }

    @Test fun absoluteTopicsOverrideNegativeFeedbackInBothEngines() {
        for (engine in listOf(false, true)) LibraryDb(context, "negative-topics-$engine").use { db ->
            db.recSetting("engine2", engine.toString())
            db.load()
            db.rejectVideo(rejected, now)
            db.recSetting("manualTopics", ManualInterests.encode(listOf(ManualTopic("science", "Science", 0))))
            assertTrue(related.id() !in db.feed() && unrelated.id() in db.feed())
            db.recSetting("manualTopics", ManualInterests.encode(listOf(ManualTopic("science", "Science", 100))))
            val exclusive = db.feed()
            assertFalse(unrelated.id() in exclusive)
            assertFalse(rejected.id() in exclusive)
            assertTrue(exclusive.penalty(related) > 0.0)
            assertEquals(100, db.policy().manualTopics.single().weight)
        }
    }
}
