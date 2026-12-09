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

    private fun HomeFeedCapture.partsFor(hit: LabProvider.Hit, stage: String): Map<String, Double> {
        val ids = feed.rows.map { it.hit.id() }
        assertEquals("$stage (engine2=${policy.engine2}): expected exactly one candidate ${hit.id()} in $ids",
            1, ids.count { it == hit.id() })
        return feed.rows.single { it.hit.id() == hit.id() }.score.parts()
    }

    @Test fun clearingHistoryInvalidatesImpressionsAndLatePlaybackWithoutErasingPreferences() = runBlocking {
        for (engine in listOf(false, true)) {
            val name = "rec16-clear-$engine.db"
            context.deleteDatabase(name)
            val library = Library(context, name, requireCurrentEngine = engine)
            val observed = hit(1, 'a', quantum)
            val related = hit(2, 'a', "Optical telescope mirror alignment")
            val blocked = hit(3, 'c', "Sourdough starter fermentation")
            val rejected = hit(4, 'd', "How tomato seedlings develop strong roots")
            val otherLanguage = hit(5, 'e', "Как вырастить помидоры")
            val manual = listOf(ManualInterests.defaults.single { it.id == "science" }.copy(weight = 35))
            val imported = mapOf("cooking" to ImportedWeight(1.5, 2.5))
            library.change {
                recSetting("languages", "en")
                recSetting("manualTopics", ManualInterests.encode(manual))
                applyTakeout(TakeoutPreview(emptyMap(), 0, 0, imported), TakeoutMode.MERGE)
                execute("INSERT INTO settings(name,value) VALUES('quality','720')")
                watched(observed, now)
                savePosition(observed.id(), 5_000)
                setSaved(Shelf.FAVORITES, observed, true, now)
                setSaved(Shelf.LATER, observed, true, now)
                subscribe(LabProvider.Channel(observed.channelId(), "Studio", null, null, null, -1, null, false), now)
                exclude("channel", blocked.channelId(), "Blocked")
                rejectVideo(rejected, now)
                writeCache("public:overview", listOf(related, blocked, rejected, otherLanguage), now)
                // These technical titles alone do not identify a spoken language.
                execute("UPDATE videos SET rec_language='audio:en' WHERE id IN (?,?)", observed.id(), related.id())
            }
            val oldPolicy = library.read { policy() }
            val oldScope = oldPolicy to library.homeImpressionRevision.value
            val stale = summary(oldPolicy, "stale-checkpoint")
            val persisted = summary(oldPolicy, "completed-checkpoint")
            library.recordViewing(observed, persisted, now)
            library.read {
                assertEquals(manual, policy().manualTopics)
                assertTrue(sessionEvidence(policy(), now, emptySet(), emptySet()).topics.isNotEmpty())
                assertNotNull(negativeFeedback(policy(), now))
                assertEquals(1, confirmedWatchCounts().getValue(observed.id()))
            }
            val tracker = tracker(oldScope, observed.channelId())
            val input = checkNotNull(tracker.saturationInput(oldScope, 800))
            val before = readHomeCapture(library, 0, -1, emptySet(), emptySet(),
                saturationScope = oldScope, saturationInput = input)
            assertTrue(before.partsFor(related, "Before clearing history").containsKey("saturation"))
            assertFalse(before.feed.rows.any { it.hit.id() == otherLanguage.id() })
            assertTrue(before.current(library))
            library.change { clearHistory() }
            val newPolicy = library.read { policy() }
            val newScope = newPolicy to library.homeImpressionRevision.value
            assertTrue(newPolicy.epoch > oldPolicy.epoch)
            assertEquals(oldPolicy.copy(epoch = newPolicy.epoch), newPolicy)
            assertNotEquals(oldScope, newScope)
            assertNull(tracker.saturationInput(newScope, 800))
            assertTrue(tracker.recentIds(newScope, 800).isEmpty())
            assertFalse(before.current(library))
            library.recordViewing(observed, stale, now + 1)
            library.post { savePosition(observed.id(), 9_000) }
            val realigned = summary(newPolicy, "checkpoint-from-cleared-playback")
            library.recordViewing(observed, realigned, now + 2)
            library.read {
                assertTrue(shelf(Shelf.HISTORY).isEmpty())
                assertEquals(0L, position(observed.id()))
                assertEquals(setOf(Shelf.FAVORITES.key, Shelf.LATER.key), marked(observed.id()))
                assertTrue(subscribed(observed.channelId()))
                assertTrue(blocked.channelId() in recommendationExclusions().channels)
                assertFalse(recommendationExclusions().allows(rejected))
                assertEquals(imported, calculateImportedSignals().topics)
                assertEquals(720, preferences().quality)
                assertEquals(listOf(persisted.visitKey),
                    rows("SELECT key FROM rec_evidence WHERE kind='watch'") { it.getString(0) })
                assertNull(negativeFeedback(policy(), now + 2))
                assertTrue(sessionEvidence(policy(), now + 2, emptySet(), emptySet()).topics.isEmpty())
            }
            val after = readHomeCapture(library, 0, -1, emptySet(), emptySet(),
                saturationScope = oldScope, saturationInput = input)
            assertFalse(after.saturationApplied)
            assertFalse(after.partsFor(related, "After clearing history").containsKey("saturation"))
            assertFalse(after.feed.rows.any { it.hit.id() in setOf(blocked.id(), rejected.id(), otherLanguage.id()) })

            library.change { watched(observed, now + 3) }
            library.recordViewing(observed, stale, now + 4)
            library.read {
                assertEquals(listOf(persisted.visitKey),
                    rows("SELECT key FROM rec_evidence WHERE kind='watch'") { it.getString(0) })
                assertTrue(sessionEvidence(policy(), now + 4, emptySet(), emptySet()).topics.isEmpty())
            }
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
                assertNull(db.negativeFeedback(policy, now))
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
                for (setting in listOf("learning", "personal")) {
                    db.recSetting(setting, "false")
                    val paused = feed()
                    assertFalse("$setting: explicitly rejected video returned", rejected.id() in paused)
                    assertTrue("$setting: adaptive signals remained active",
                        paused.getValue(related.id()).score.parts().keys.none { it in setOf("session", "rejection", "saturation") })
                    db.recSetting(setting, "true")
                }
                db.undoVideoRejection(rejected.id())
                assertTrue(rejected.id() in feed())
                assertFalse(feed().getValue(related.id()).score.parts().containsKey("rejection"))
                db.exclude("channel", related.channelId(), "Excluded")
                assertFalse(related.id() in feed())
            }
        }
    }
}
