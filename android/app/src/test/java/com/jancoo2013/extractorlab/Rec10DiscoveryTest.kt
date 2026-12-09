// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.Page

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Rec10DiscoveryTest {
    private val now = 600 * DAY_MS

    private fun library(name: String): Library {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(name)
        return Library(context, name, requireCurrentEngine = true)
    }

    private fun hit(n: Int, title: String = "The astronomy telescope guide $n") = LabProvider.Hit(
        n.toString().padStart(11, '0'), title, "Channel $n", null, 600, -1, null,
        "UC" + n.toString().padStart(22, '0'), now)

    private fun page(hits: List<LabProvider.Hit>, next: Page? = null) =
        LabProvider.SearchResult(hits, hits.size, hits.size, 0, null, next)

    @Test fun depletedRefreshRotatesIntoRelatedCandidatesAndReplacesTheFirstPage() = runBlocking {
        val lib = library("rec10-related.db")
        val seed = hit(99)
        val previous = (1..10).map { hit(it) }
        val visible = previous.map { it.id() }.toSet()
        lib.change {
            toggle(Shelf.FAVORITES, seed, now)
            recSetting("manualTopics", ManualInterests.encode(listOf(ManualTopic("science", "Science", 40))))
            recSetting("languages", "en")
            writeCache("public:overview", previous, now)
        }
        val initial = lib.read { homeRefreshRecommendations(visible, visible, now) }
        assertEquals(HomeRefreshNovelty(0, 10), homeRefreshNovelty(visible, initial.rows))
        val calls = mutableListOf<String>()
        val fresh = (100..112).map { hit(it) }
        val result = refreshRecommendations(lib, true, { now + 1 }, exposedIds = visible, fetchPage = { source, _ ->
            calls += source
            if (source == "related:${seed.id()}") page(fresh) else page(previous)
        })
        assertTrue("Sources: $calls", "related:${seed.id()}" in calls)
        assertTrue(result.requests <= REFRESH_BUDGET)
        val refreshed = lib.read { homeRefreshRecommendations(visible, visible, now + 1) }
        assertEquals(HomeRefreshNovelty(10, 10), homeRefreshNovelty(visible, refreshed.rows))
        val freshIds = fresh.mapTo(hashSetOf()) { it.id() }
        assertTrue(refreshed.rows.take(10).all { it.hit.id() in freshIds })
    }

    @Test fun weightedTopicsStayMixedWellPastTheInitialSixty() {
        val context = RuntimeEnvironment.getApplication()
        val name = "rec10-topic-pages.db"
        context.deleteDatabase(name)
        LibraryDb(context, name, requireCurrentEngine = true).use { db ->
            val topics = listOf(
                Triple("science", "The quantum physics lecture", 30),
                Triple("history", "The ancient history archaeology lesson", 40),
                Triple("cooking", "The baking recipe for cooking", 15)
            )
            db.recSetting("languages", "en")
            db.recSetting("manualTopics", ManualInterests.encode(topics.map { (id, _, weight) ->
                ManualTopic(id, id, weight)
            }))
            val byVideo = mutableMapOf<String, String>()
            topics.forEachIndexed { topic, (id, title, _) ->
                (1..70).map { hit(topic * 100 + it, "$title $it") }
                    .onEach { byVideo[it.id()] = id }.chunked(35).forEachIndexed { index, batch ->
                        db.writeCache("public:$id$index", batch, now)
                    }
            }
            var rows = db.recommendations(now = now, homeSeed = 42L).rows
            assertEquals(60, rows.size)
            repeat(6) {
                val old = rows
                val ids = old.map { it.hit.id() }
                rows = db.recommendations(now = now, retainedHomeRows = old, homeSeenIds = ids.toSet(),
                    homeAppendLimit = 10, homeSeed = 42L).rows
                assertEquals(ids, rows.take(old.size).map { it.hit.id() })
                assertEquals(old.size + 10, rows.size)
            }
            assertEquals(120, rows.map { it.hit.id() }.toSet().size)
            val halves = rows.chunked(60).map { half -> half.groupingBy { byVideo.getValue(it.hit.id()) }.eachCount() }
            assertTrue(halves.all { it.keys == topics.map { topic -> topic.first }.toSet() })
            val counts = rows.groupingBy { byVideo.getValue(it.hit.id()) }.eachCount()
            assertTrue("Topic counts: $counts", counts.getValue("cooking") in 9..35)
            assertTrue("Topic counts: $counts", counts.getValue("history") in 38..70)
        }
    }

    @Test fun continuationReusesDueCursorAndDropsResultAfterPolicyChanges() = runBlocking {
        val lib = library("rec10-policy-change.db")
        val first = (1..10).map { hit(it) }
        val token = Page("next")
        refreshRecommendations(lib, false, { now }, fetchPage = { _, _ -> page(first, token) })
        val stale = hit(40)
        val outcome = refreshRecommendations(lib, false, { now + 11_000 }, continuation = true,
            exposedIds = first.map { it.id() }.toSet(), fetchPage = { _, cursor ->
                assertSame(token, cursor)
                lib.change { recSetting("languages", "ru") }
                page(listOf(stale))
            })
        assertEquals(1, outcome.requests)
        assertEquals(first.map { it.id() }.toSet(), lib.read {
            rows("SELECT video_id FROM rec_cache") { it.getString(0) }.toSet()
        })
    }

    @Test fun cancelledContinuationDoesNotCommitOrConsumeTheCursor() = runBlocking {
        val lib = library("rec10-cancel.db")
        val first = hit(1)
        val next = hit(2)
        val token = Page("next")
        refreshRecommendations(lib, false, { now }, fetchPage = { _, _ -> page(listOf(first), token) })
        try {
            refreshRecommendations(lib, false, { now + 11_000 }, continuation = true, exposedIds = setOf(first.id()),
                fetchPage = { _, cursor ->
                    assertSame(token, cursor)
                    throw CancellationException("test")
                })
            fail("Cancellation should propagate")
        } catch (_: CancellationException) {
            assertEquals(listOf(first.id()), lib.read { rows("SELECT video_id FROM rec_cache") { it.getString(0) } })
        }
        val result = refreshRecommendations(lib, false, { now + 22_000 }, continuation = true, exposedIds = setOf(first.id()),
            fetchPage = { _, cursor ->
                assertSame(token, cursor)
                page(listOf(next))
            })
        assertEquals(RefreshOutcome(1, 0), result)
        assertEquals(setOf(first.id(), next.id()), lib.read { rows("SELECT video_id FROM rec_cache") { it.getString(0) }.toSet() })
    }
}
