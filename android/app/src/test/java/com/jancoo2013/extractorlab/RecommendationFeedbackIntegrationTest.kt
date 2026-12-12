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
class RecommendationFeedbackIntegrationTest {
    private val now = System.currentTimeMillis()
    private val context get() = RuntimeEnvironment.getApplication()
    private val blocked = "UC" + "a".repeat(22)
    private val allowed = "UC" + "b".repeat(22)
    private fun hit(n: Int, channel: String? = allowed, title: String = "Quantum resonance interference experiments") =
        LabProvider.Hit(n.toString().padStart(11, '0'), title, "Studio", null, 30, -1, null, channel, now)

    @Test fun exclusionsApplyToCacheRelatedAndAutomaticPlaybackWithoutChangingExplicitLibrary() {
        for (engine in listOf(false, true)) LibraryDb(context, "feedback-boundary-$engine.db").use { db ->
            db.recSetting("engine2", engine.toString())
            val denied = hit(1, blocked)
            val rejected = hit(2)
            val good = hit(3)
            val unknown = hit(4, null)
            db.writeCache("public:overview", listOf(denied, rejected, good, unknown), now)
            db.watched(denied, now)
            db.setSaved(Shelf.FAVORITES, denied, true, now)
            db.subscribe(LabProvider.Channel(blocked, "Studio", null, null, null, -1, null, false), now)
            db.excludeRecommendation(denied, true)
            db.excludeRecommendation(rejected, false)
            db.recSetting("personal", "false")
            db.recSetting("learning", "false")
            assertEquals(listOf(good.id()), db.recommendations(now = now).rows.map { it.hit.id() })
            assertEquals(listOf(good.id()), db.recommendations(hit(99), listOf(denied, rejected, unknown, good), now)
                .rows.map { it.hit.id() })
            assertFalse(db.admitsAutomaticVideo(denied))
            assertFalse(db.admitsAutomaticVideo(rejected))
            assertFalse(db.admitsAutomaticVideo(unknown))
            assertTrue(db.admitsAutomaticVideo(unknown, requireKnownChannel = false))
            assertTrue(db.admitsAutomaticVideo(good))
            val incoming = hit(5, blocked)
            db.writeCache("public:new", listOf(incoming, good), now)
            db.writeCache("channel:$blocked", listOf(good), now)
            assertTrue(db.rows("SELECT 1 FROM rec_cache WHERE video_id=? OR source=?", incoming.id(), "channel:$blocked") { true }.isEmpty())
            assertEquals(listOf(denied.id()), db.shelf(Shelf.HISTORY).map { it.id() })
            assertEquals(listOf(denied.id()), db.shelf(Shelf.FAVORITES).map { it.id() })
            assertTrue(db.subscribed(blocked))
        }
    }

    @Test fun undoReceiptIsIdempotentAndCannotRemoveNewerExclusion() {
        LibraryDb(context, "feedback-undo.db").use { db ->
            val video = hit(10)
            val receipt = requireNotNull(db.excludeRecommendation(video, false))
            assertNull(db.excludeRecommendation(video, false))
            assertTrue(db.undoRecommendation(receipt))
            assertFalse(db.undoRecommendation(receipt))
            val newer = requireNotNull(db.excludeRecommendation(video, false))
            assertFalse(db.undoRecommendation(receipt))
            assertFalse(db.admitsAutomaticVideo(video))
            assertTrue(db.undoRecommendation(newer))
            assertTrue(db.admitsAutomaticVideo(video))
            val channel = requireNotNull(db.excludeRecommendation(hit(11, blocked), true))
            assertTrue(db.undoRecommendation(channel))
            assertFalse(db.undoRecommendation(channel))
            assertTrue(db.admitsAutomaticVideo(hit(12, blocked)))
        }
    }

    @Test fun feedbackReranksOnlyUnexposedTailAndKeepsPrefix() = runBlocking {
        // Exercise the shipping engine. The legacy comparator intentionally removes
        // identical title-token sets even across channels, collapsing this fixture.
        val library = Library(context, "feedback-tail.db", requireCurrentEngine = true)
        library.change {
            writeCache("public:overview", (1..40).map { n ->
                val channel = "UC" + n.toString().padStart(22, '0')
                hit(n, channel, if (n % 2 == 0) "Quantum resonance interference experiments"
                    else "Sourdough bread baking recipes")
            }, now)
        }
        val first = readHomeCapture(library, 0, 0, emptySet(), emptySet())
        assertTrue("Exercise the actual shipping engine", first.feed.engine2Used)
        assertTrue("Fixture must have an exposed prefix and a substantial unexposed tail", first.feed.rows.size >= 20)
        val prefix = first.feed.rows.take(5)
        val prefixIds = prefix.map { it.hit.id() }
        val exposed = prefixIds.toSet()
        // Compare equal-size newly ranked pages, rather than requiring a demoted
        // candidate to survive in the first page after its score was reduced.
        val baseline = readHomeCapture(library, 0, 0, emptySet(), emptySet(), first,
            exposed = exposed, rerank = true)
        assertEquals(HOME_REFRESH_PAGE + HOME_RESERVE, baseline.feed.rows.size - prefix.size)
        val beforeTail = baseline.feed.rows.drop(prefix.size).take(HOME_REFRESH_PAGE)
        assertEquals("Baseline page size", HOME_REFRESH_PAGE, beforeTail.size)
        val rejected = beforeTail.first { it.hit.title().contains("Quantum") }.hit
        val beforeRelated = beforeTail.count { it.hit.title().contains("Quantum") && it.hit.id() != rejected.id() }
        assertTrue("Baseline must contain independent related alternatives", beforeRelated > 0)
        library.change { excludeRecommendation(rejected, false) }
        val updated = readHomeCapture(library, 0, 0, emptySet(), emptySet(), first, exposed = exposed)
        assertEquals(HOME_REFRESH_PAGE + HOME_RESERVE, updated.feed.rows.size - prefix.size)
        val afterTail = updated.feed.rows.drop(prefix.size).take(HOME_REFRESH_PAGE)
        assertTrue("Feedback revision must advance", updated.feedbackRevision > first.feedbackRevision)
        assertEquals("Exposed prefix must retain its order", prefixIds, updated.feed.rows.take(prefix.size).map { it.hit.id() })
        assertFalse("Exact exclusion must hold", updated.feed.rows.any { it.hit.id() == rejected.id() })
        assertEquals("Feedback must not reduce a fillable page", HOME_REFRESH_PAGE, afterTail.size)
        val afterRelated = afterTail.count { it.hit.title().contains("Quantum") }
        assertTrue("Independent related exposure must decrease: $beforeRelated -> $afterRelated", afterRelated < beforeRelated)
        assertEquals("No duplicate IDs", updated.feed.rows.size, updated.feed.rows.map { it.hit.id() }.toSet().size)
        // Inspect the full eligible pool separately: it still contains related
        // alternatives, but their scores are penalized. No hard topic veto.
        val full = library.read { recommendations(now = System.currentTimeMillis()).rows }
        val similar = full.filter { it.hit.title().contains("Quantum") }
        assertTrue("Related candidates must remain eligible", similar.isNotEmpty())
        assertTrue("All related candidates carry a negative adjustment",
            similar.all { (it.score.parts()["rejection"] ?: 0.0) < 0.0 })
        assertTrue("Unrelated candidates must not carry a negative adjustment",
            full.filterNot { it.hit.title().contains("Quantum") }.all { (it.score.parts()["rejection"] ?: 0.0) == 0.0 })
    }

    @Test fun savedActionsAreIdempotentAndRetractPositiveEvidence() {
        LibraryDb(context, "feedback-save.db").use { db ->
            val video = hit(20)
            for (shelf in listOf(Shelf.FAVORITES, Shelf.LATER)) {
                db.setSaved(shelf, video, true, now)
                val generation = db.feedbackGeneration
                db.setSaved(shelf, video, true, now + 1)
                assertEquals(generation, db.feedbackGeneration)
                assertEquals(listOf(now), db.rows("SELECT stamp FROM rec_evidence WHERE key=?", shelf.key + ":" + video.id()) { it.getLong(0) })
                db.setSaved(shelf, video, false, now + 2)
                db.setSaved(shelf, video, false, now + 3)
                assertFalse(shelf.key in db.marked(video.id()))
                assertTrue(db.rows("SELECT 1 FROM rec_evidence WHERE key=?", shelf.key + ":" + video.id()) { true }.isEmpty())
            }
        }
    }

    @Test fun automaticQueueSkipsManyBlockedEntriesWithoutSpendingPreparationBudget() = runBlocking {
        val current = hit(30)
        val blockedItems = (31..42).map { hit(it, blocked) }
        val good = hit(43)
        val queue = PlaybackQueue(current.id(), listOf(current) + blockedItems + good)
        val hard = RecommendationExclusions(channels = setOf(blocked))
        val attempted = mutableListOf<String>()
        val next = nextPlayableVideo(queue, { null }, admit = { hard.allows(it, requireKnownChannel = false) }) {
            attempted += it.id()
            it
        }
        assertEquals(good, next)
        assertEquals(listOf(good.id()), attempted)
    }
}
