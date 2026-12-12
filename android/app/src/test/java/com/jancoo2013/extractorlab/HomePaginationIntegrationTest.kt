// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.Page

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomePaginationIntegrationTest {
    private val science = "The quantum physics astronomy lecture"
    private val history = "The ancient history archaeology lesson"
    private val cooking = "The baking recipe for cooking"
    private val origin = 600 * DAY_MS
    private fun id(n: Int) = n.toString().padStart(11, '0')
    private fun ids(range: IntRange, title: String = science) = range.map { hit(it, title) }
    private fun hit(n: Int, title: String = science) = LabProvider.Hit(
        id(n), "$title $n", "Channel ${n % 31}", null, 300, -1, null,
        "UC" + (n % 31).toString().padStart(22, '0'), origin)
    private fun response(hits: List<LabProvider.Hit>, next: Int? = null) = LabProvider.SearchResult(
        hits, hits.size, hits.size, 0, null, next?.let { Page("test-page-$it") })

    private inner class Home(name: String) {
        private val context = RuntimeEnvironment.getApplication()
        val library = Library(context, "rec17-$name.db".also { context.deleteDatabase(it) }, requireCurrentEngine = true)
        val session = HomeFeedSession()
        var clock = origin
        val paging = HomePagination(session, { clock - origin }, { clock })
        var refresh = 0
        var limit = HOME_REFRESH_PAGE

        fun rendered(): List<String> {
            val exclusions = library.feedback.value.exclusions
            return session.capture!!.feed.rows.filter { exclusions.allows(it.hit) }.take(limit).map { it.hit.id() }
        }

        suspend fun initialize() = republish(null)

        suspend fun republish(old: HomeFeedCapture? = session.capture) {
            val expected = session.capture
            val next = readHomeCapture(library, refresh, -1, emptySet(), emptySet(),
                retained = old, exposed = session.exposed, now = clock)
            assertTrue(session.publish(expected, next, refresh, next.current(library)))
        }

        suspend fun turn(
            online: Boolean = true,
            onRead: suspend (HomeFeedCapture, HomePageRead) -> Unit = { _, _ -> },
            fetch: suspend (String, Page?) -> LabProvider.SearchResult = { _, _ -> response(emptyList()) },
        ): Long {
            val visible = rendered()
            val lastCard = if (visible.isEmpty()) null else (visible.size - 8).coerceAtLeast(0)
            session.exposed.addAll(visible)
            assertTrue(shouldAdvanceHome(lastCard, visible.size))
            return paging.advance(library, { refresh }, limit, online, read = { old, mode ->
                val next = readHomeCapture(library, refresh, -1, emptySet(), emptySet(), old,
                    append = mode == HomePageRead.APPEND, exposed = session.exposed.toSet(), now = clock)
                onRead(next, mode)
                next
            }, reveal = { limit = it }, fetchPage = fetch)
        }

        suspend fun seed(size: Int) {
            val seeded = refreshRecommendations(library, false, { clock },
                fetchPage = { _, cursor -> assertNull(cursor); response(ids(1..size), 2) })
            assertEquals(RefreshOutcome(1, 0), seeded)
            initialize()
            clock += 750L
        }
    }

    @Test fun refreshedTailKeepsVisibleLocalReplacementsAndExcludesPreviousPage() = runBlocking {
        val home = Home("refresh-tail")
        home.seed(13)
        val previous = home.rendered().toSet()
        val rotation = home.session.capture!!.policy.takeoutRevision
        val local = readHomeCapture(home.library, 1, rotation, previous, previous, now = home.clock)
        assertEquals(3, homeRefreshNovelty(previous, local.feed.rows).replacements)
        val pinned = local.feed.rows.take(2).map { it.hit.id() }
        home.library.catalogChange { writeCache("public:other", ids(14..40), home.clock) }
        val next = readHomeCapture(home.library, 1, rotation, previous, previous, retained = local,
            exposed = pinned.toSet(), rerank = true, refreshTail = true, now = home.clock)
        assertEquals(pinned, next.feed.rows.take(2).map { it.hit.id() })
        assertEquals(HOME_REFRESH_PAGE, homeRefreshNovelty(previous, next.feed.rows).replacements)
        assertEquals(next.feed.rows.size, next.feed.rows.distinctBy { it.hit.id() }.size)
    }

    @Test fun offlineEmptyAndRetainedEntry() = runBlocking {
        val home = Home("retained")
        home.initialize()
        assertTrue(home.rendered().isEmpty())
        assertEquals(FeedStatus.OFFLINE_EMPTY, feedStatus(true, 0, false, true))
        home.seed(40)
        val capture = home.session.capture
        assertEquals(HOME_RESERVE, capture!!.feed.rows.size - home.limit)
        assertSame(capture, home.session.reusable(home.library, 0))
        assertNull(home.session.reusable(home.library, 1))
        home.library.change { excludeRecommendation(capture.feed.rows.first().hit, false) }
        assertNull(home.session.reusable(home.library, 0))
    }

    @Test fun prefetchesProviderBeforeTwentyRenderedRowsAreExhaustedAndContinuesToThreeHundred() = runBlocking {
        verifyContinuousFeed("three-hundred", 300)
    }

    @Test fun scrollsPastOneThousandWithoutDuplicatesWhileTheCatalogEvictsOlderPages() = runBlocking {
        verifyContinuousFeed("stress", 1_000)
    }

    private suspend fun verifyContinuousFeed(name: String, target: Int) {
        val home = Home(name)
        home.seed(20)
        assertEquals(20, home.session.capture!!.feed.rows.size)
        val begin = System.nanoTime()
        val prefetchMs = mutableListOf<Long>()
        val elapsedTurnsMs = mutableListOf<Long>()
        var requests = 0
        var returned = 0
        var duplicates = 0
        var admitted = 0
        val rankingSamples = mutableListOf<Long>()
        val runtime = Runtime.getRuntime()
        val initialHeap = runtime.totalMemory() - runtime.freeMemory()
        var peakHeap = initialHeap
        var page = 2
        var emptyTurns = 0
        while (home.rendered().size < target) {
            val before = home.rendered()
            val turnBegin = System.nanoTime()
            val retry = home.turn { _, cursor ->
                assertEquals("test-page-$page", cursor?.url)
                if (page == 2) assertEquals(10, before.size)
                val first = (page - 1) * 20 + 1
                page++
                response(ids(first until first + 20), page)
            }
            elapsedTurnsMs += (System.nanoTime() - turnBegin) / 1_000_000L
            val after = home.rendered()
            assertEquals(before, after.take(before.size))
            assertEquals(after.size, after.toSet().size)
            val report = home.paging.report
            report.latencyMs?.let(prefetchMs::add)
            requests += report.requests
            returned += report.returned
            duplicates += report.duplicates
            admitted += report.admitted
            rankingSamples += report.rankingMs
            peakHeap = maxOf(peakHeap, runtime.totalMemory() - runtime.freeMemory())
            emptyTurns = if (after.size == before.size) emptyTurns + 1 else 0
            assertTrue("Stalled at ${before.size}: $report", emptyTurns < 5)
            home.clock += maxOf(retry, 750L)
        }
        assertEquals((1..target).map(::id).toSet(), home.rendered().toSet())
        assertEquals(target - 10, admitted)
        assertEquals(0, duplicates)
        val catalog = home.library.read { rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single() }
        assertTrue(catalog <= REC_CATALOG_PAGED_SOURCE_LIMIT)
        assertTrue(requests > 4)
        println("REC17 $target: requests=$requests returned=$returned admitted=$admitted duplicates=$duplicates " +
            "catalog=$catalog retained=${home.session.capture!!.feed.rows.size} heapPeakDeltaMiB=${(peakHeap - initialHeap) / 1_048_576} " +
            "rankingP95Ms=${rankingSamples.sorted()[rankingSamples.size * 95 / 100]} prefetchP95Ms=${prefetchMs.sorted()[prefetchMs.size * 95 / 100]} " +
            "turnP95Ms=${elapsedTurnsMs.sorted()[elapsedTurnsMs.size * 95 / 100]} " +
            "hostMs=${(System.nanoTime() - begin) / 1_000_000L}")
    }

    @Test fun duplicateAndFilteredPagesAdvanceTheCursorUntilNewRowsAreAdmitted() = runBlocking {
        val home = Home("sparse")
        home.library.change { exclude("video", id(90), "Hidden") }
        home.seed(10)
        val initial = home.rendered()
        var step = 2
        var duplicateHits = 0
        var filteredHits = 0
        repeat(4) {
            val retry = home.turn { _, cursor ->
                assertEquals("test-page-$step", cursor?.url)
                val hits = if (step < 5) listOf(hit(1), hit(90)) else ids(11..20)
                response(hits, ++step)
            }
            duplicateHits += home.paging.report.duplicates
            filteredHits += home.paging.report.rejectedByDiscoveryPolicy
            if (step < 6) {
                assertEquals(initial, home.rendered())
                assertTrue(retry > 0)
            }
            home.clock += retry
        }
        assertEquals(3, duplicateHits)
        assertEquals(3, filteredHits)
        assertEquals(initial, home.rendered().take(10))
        assertEquals((11..20).map(::id).toSet(), home.rendered().drop(10).toSet())
    }

    @Test fun exhaustedSourceYieldsToAnotherEligibleSource() = runBlocking {
        val home = Home("sources")
        home.library.change { recSetting("languages", "en") }
        home.library.catalogChange { writeCache("public:overview", ids(1..10), home.clock) }
        home.initialize()
        val visited = hashSetOf<String>()
        var exhausted: String? = null
        home.turn { source, cursor ->
            visited += source
            assertNull(cursor)
            if (exhausted == null) {
                exhausted = source
                response(listOf(hit(1)))
            } else response(ids(11..20), 2)
        }
        assertEquals(2, visited.size)
        assertEquals(1, home.paging.report.exhausted)
        assertEquals((11..20).map(::id).toSet(), home.rendered().drop(10).toSet())
    }

    @Test fun transientFailureAndOfflinePauseRecoverOnTheSameCursor() = runBlocking {
        val home = Home("offline")
        home.seed(10)
        val initial = home.rendered()
        val retry = home.turn { _, cursor ->
            assertEquals("test-page-2", cursor?.url)
            throw ProviderFailure("TIMEOUT")
        }
        assertEquals(initial, home.rendered())
        assertEquals("provider failure", home.paging.report.state)
        assertTrue(retry in 1..3_000L)
        println("REC17 recovery: scheduledRetryMs=$retry, providerAvailableAtMs=2000")
        home.turn(online = false) { _, _ -> fail("offline must not make provider requests"); response(emptyList()) }
        home.clock += maxOf(retry, 2_000L)
        home.turn { _, cursor ->
            assertEquals("test-page-2", cursor?.url)
            response(ids(11..20), 3)
        }
        assertEquals((11..20).map(::id).toSet(), home.rendered().drop(10).toSet())
    }

    @Test fun revisionsDuringDiscoveryAndRankingRejectObsoleteRowsThenResume() = runBlocking {
        val home = Home("revisions")
        home.seed(10)
        val initial = home.rendered()
        home.turn { _, _ ->
            home.library.change { recSetting("languages", "en") }
            response(ids(91..99))
        }
        assertEquals(initial, home.rendered())
        home.republish()
        home.clock += 750
        val seed = hit(1)
        home.library.change { watched(seed, home.clock) }
        val policy = home.library.recPolicy.value!!
        var raced = false
        home.turn(onRead = { _, _ ->
            if (!raced) {
                raced = true
                home.library.recordViewing(seed, ViewingSummary("rec17-visit", policy.epoch,
                    30_000, 30_000, 30_000, 0, 0, 0, 0, false, 300_000,
                    foregroundActive = 30_000, foregroundCovered = 30_000), home.clock)
                home.library.read { assertTrue(home.library.sessionRevision.value > 0) }
            }
        }) { _, _ -> error("stale ranking must not start discovery") }
        assertTrue(home.session.rejectedPublications > 0)
        home.clock += 750
        home.turn { _, _ -> response(ids(11..20), 3) }
        assertTrue(home.rendered().containsAll((11..20).map(::id)))
        assertTrue(home.rendered().none { it in (91..99).map(::id) })
    }

    @Test fun navigationCancelsTheActiveRequestAndReentryKeepsTheOriginalPrefix() = runBlocking {
        val home = Home("navigation")
        home.seed(10)
        val initial = home.rendered()
        val started = CompletableDeferred<Unit>()
        val pending = async {
            home.turn { _, cursor ->
                assertEquals("test-page-2", cursor?.url)
                started.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(5_000) { started.await() }
        pending.cancelAndJoin()
        assertEquals(initial, home.rendered())
        home.clock += 750L
        home.turn { _, cursor ->
            assertEquals("test-page-2", cursor?.url)
            response(ids(11..20))
        }
        assertEquals(initial, home.rendered().take(10))
        assertEquals((11..20).map(::id).toSet(), home.rendered().drop(10).toSet())
    }

    @Test fun manualRefreshInvalidatesAnActiveRequestAndKeepsBaselineNoveltyAndDiversity() = runBlocking {
        val home = Home("refresh")
        val baseline = Home("refresh-control")
        home.seed(10)
        baseline.seed(10)
        val started = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        val pending = async {
            home.turn { _, _ -> started.complete(Unit); complete.await(); response(ids(900..909)) }
        }
        withTimeout(5_000) { started.await() }
        home.refresh++
        baseline.refresh++
        complete.complete(Unit)
        pending.await()
        assertEquals("stale", home.paging.report.state)
        assertTrue(home.library.read { rows("SELECT video_id FROM rec_cache") { it.getString(0) }.none { it in (900..909).map(::id) } })
        val before = home.rendered().toSet()
        val fresh = ids(200..212, history) + ids(230..242, cooking)

        suspend fun refresh(target: Home): Pair<List<String>, Int> {
            val outcome = refreshRecommendations(target.library, true, { target.clock + 11_000L }, exposedIds = before,
                fetchPage = { _, _ -> response(fresh) })
            assertEquals(RefreshOutcome(1, 0), outcome)
            val old = target.session.capture
            val page = readHomeCapture(target.library, target.refresh, 0, before, emptySet(), now = target.clock + 11_000L)
            assertTrue(target.session.publish(old, page, target.refresh, page.current(target.library)))
            assertEquals(HomeRefreshNovelty(10, 10), homeRefreshNovelty(before, page.feed.rows))
            val top = page.feed.rows.take(10)
            assertTrue(top.all { it.hit.id() in fresh.map { hit -> hit.id() } })
            return top.map { it.hit.id() } to top.map { it.hit.channelId() }.toSet().size
        }

        val expected = refresh(baseline)
        assertEquals(expected, refresh(home))
        println("REC17 refresh: baseline=10/10 recovery=10/10 distinctChannels=${expected.second}")
    }

    @Test fun strictAndWeightedTopicsKeepTheirRulesAcrossProductionContinuation() = runBlocking {
        val sets = listOf(listOf(100, 0), listOf(25, 75))
        for ((scienceWeight, historyWeight) in sets) {
            val home = Home("topics-$scienceWeight")
            home.library.change {
                recSetting("languages", "en")
                recSetting("manualTopics", ManualInterests.encode(listOf(
                    ManualTopic("science", "Science", scienceWeight), ManualTopic("history", "History", historyWeight),
                    ManualTopic("cooking", "Cooking", 0))))
            }
            home.initialize()
            var batch = 0
            repeat(7) {
                val delay = home.turn { source, _ ->
                    if (scienceWeight == 100) assertEquals("science", AdaptiveDiscovery.topic(source))
                    val base = (batch++ + 1) * 100
                    response(ids(base + 1..base + 6) + ids(base + 21..base + 30, history) + ids(base + 81..base + 83, cooking), batch)
                }
                home.clock += maxOf(delay, 750L)
            }
            val rendered = home.rendered().map { it.toInt() % 100 }
            assertTrue("Expected substantial eligible results, got $rendered", rendered.size >= 25)
            assertTrue(rendered.none { it in 81..83 })
            if (scienceWeight == 100) assertTrue(rendered.all { it in 1..6 })
            else {
                assertTrue(rendered.count { it in 1..6 } > 0)
                assertTrue(rendered.count { it in 21..30 } > rendered.count { it in 1..6 })
            }
        }
    }

    @Test fun filteredRenderedRowsAndAnEmptyFeedCanBothTriggerReplenishment() = runBlocking {
        val home = Home("rendered")
        home.seed(20)
        val hidden = home.session.capture!!.feed.rows.takeLast(5).map { it.hit }
        home.limit = 15
        home.library.change { hidden.forEach { exclude("video", it.id(), "Hidden") } }
        assertEquals(20, home.session.capture!!.feed.rows.size)
        assertEquals(15, home.rendered().size)
        assertFalse(shouldAdvanceHome(null, 15))
        assertTrue(shouldAdvanceHome(null, 15, viewportPastCards = true))
        val initial = home.rendered()
        home.turn { _, _ -> response(ids(21..30), 3) }
        assertEquals(initial, home.rendered().take(15))
        assertEquals((21..30).map(::id).toSet(), home.rendered().drop(15).toSet())

        val empty = Home("empty")
        empty.initialize()
        assertTrue(empty.rendered().isEmpty())
        val retry = empty.turn { _, _ -> response(emptyList(), 2) }
        assertTrue(empty.rendered().isEmpty())
        empty.clock += retry
        empty.turn { _, _ -> response(ids(1..10)) }
        assertEquals((1..10).map(::id).toSet(), empty.rendered().toSet())
    }

    @Test fun rejectedCursorRestartsWithoutExposingPreviouslyShownRows() = runBlocking {
        val home = Home("rejected")
        home.seed(10)
        val initial = home.rendered()
        repeat(2) {
            home.turn { _, cursor ->
                assertEquals("test-page-2", cursor?.url)
                throw ProviderFailure("INVALID_CURSOR")
            }
            assertEquals(initial, home.rendered())
            home.clock += 4_000L
        }
        assertEquals(1, home.paging.report.exhausted)
        home.turn { _, cursor ->
            assertNull(cursor)
            response(ids(5..20), 3)
        }
        assertEquals(initial, home.rendered().take(10))
        assertEquals((11..20).map(::id).toSet(), home.rendered().drop(10).toSet())
    }
}
