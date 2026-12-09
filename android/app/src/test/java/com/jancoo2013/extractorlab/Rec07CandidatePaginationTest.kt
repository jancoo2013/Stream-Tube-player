package com.jancoo2013.extractorlab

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
class Rec07CandidatePaginationTest {
    private val now = 300 * DAY_MS
    private fun hit(n: Int) = LabProvider.Hit(n.toString().padStart(11, '0'),
        "Science astronomy orbit $n", "Science", null, 300, -1, null, null, now)
    private fun page(range: IntRange, next: Page? = null): LabProvider.SearchResult {
        val hits = range.map(::hit)
        return LabProvider.SearchResult(hits, hits.size, hits.size, 0, null, next)
    }

    @Test fun expandsBeyondSixtyAndDeduplicatesAcrossPages() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "rec07c-page-expansion.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val first = Page("first-continuation")
        val second = Page("second-continuation")
        val seen = mutableListOf<Page?>()
        repeat(3) { step ->
            val outcome = refreshRecommendations(library, true, { now + step * 11_000L },
                fetchPage = { _, cursor ->
                    seen += cursor
                    when (step) {
                        0 -> page(1..30, first)
                        1 -> page(25..54, second)
                        else -> page(50..79)
                    }
                })
            assertEquals(RefreshOutcome(1, 0), outcome)
        }
        assertEquals(listOf(null, first, second), seen)
        assertEquals(79, library.read {
            rows("SELECT count(DISTINCT video_id) FROM rec_cache") { it.getInt(0) }.single()
        })
    }

    @Test fun failedPageRetainsCacheAndCursorForRetry() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "rec07c-page-retry.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val next = Page("next")
        refreshRecommendations(library, true, { now }, fetchPage = { _, _ -> page(1..25, next) })
        val failure = refreshRecommendations(library, true, { now + 11_000 }, fetchPage = { _, cursor ->
            assertSame(next, cursor)
            throw ProviderFailure("TIMEOUT")
        })
        assertEquals(RefreshOutcome(1, 1), failure)
        assertEquals(25, library.read { rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single() })
        assertEquals(RefreshOutcome(0, 0), refreshRecommendations(library, true, { now + 22_000 },
            fetchPage = { _, _ -> error("backoff") }))
        refreshRecommendations(library, true, { now + 311_001 }, fetchPage = { _, cursor ->
            assertSame(next, cursor)
            page(20..45)
        })
        assertEquals(45, library.read { rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single() })
    }

    @Test fun exhaustedTraversalRestartsWithoutReplacingEarlierPages() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "rec07c-exhausted-recovery.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val token = Page("continuation")
        val cursors = mutableListOf<Page?>()
        repeat(5) { step ->
            val outcome = refreshRecommendations(library, true, { now + step * 11_000L },
                fetchPage = { _, cursor ->
                    cursors.add(cursor)
                    when (step) {
                        0 -> page(1..40, token)
                        1 -> page(35..74)
                        2 -> page(70..109, token)
                        3 -> page(110..149)
                        else -> page(150..189)
                    }
                })
            assertEquals(RefreshOutcome(1, 0), outcome)
        }
        assertEquals(listOf(null, token, null, token, null), cursors)
        val ids = library.read { rows("SELECT video_id FROM rec_cache") { it.getString(0) } }
        assertEquals(REC_CATALOG_PAGED_SOURCE_LIMIT, ids.size)
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(hit(189).id() in ids)
        assertTrue(hit(74).id() in ids)
    }

    @Test fun repeatedContinuationFailureEventuallyRestartsFromFirstPage() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "rec07c-invalid-cursor.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val token = Page("invalid")
        refreshRecommendations(library, true, { now }, fetchPage = { _, _ -> page(1..20, token) })
        for (time in listOf(now + 11_000L, now + 311_001L)) {
            val result = refreshRecommendations(library, true, { time }, fetchPage = { _, cursor ->
                assertSame(token, cursor)
                throw ProviderFailure("TIMEOUT")
            })
            assertEquals(RefreshOutcome(1,1), result)
        }
        val recovered = refreshRecommendations(library, true, { now + 911_002L }, fetchPage = { _, cursor ->
            assertNull(cursor)
            page(15..35)
        })
        assertEquals(RefreshOutcome(1,0), recovered)
        assertEquals(35, library.read { rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single() })
    }

    @Test fun automaticContinuationUsesCursorWithoutRestartingExhaustedSource() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "rec09-automatic-continuation.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val token = Page("continuation")
        refreshRecommendations(library, false, { now }, fetchPage = { _, cursor ->
            assertNull(cursor)
            page(1..40, token)
        })
        val before = library.homeInvalidation.value
        val outcome = refreshRecommendations(library, false, { now + 11_000 },
            continuation = true, fetchPage = { _, cursor ->
                assertSame(token, cursor)
                page(35..74)
            })
        assertEquals(RefreshOutcome(1, 0), outcome)
        assertEquals(before, library.homeInvalidation.value)
        assertEquals(74, library.read {
            rows("SELECT count(DISTINCT video_id) FROM rec_cache") { it.getInt(0) }.single()
        })
        assertEquals(RefreshOutcome(0, 0), refreshRecommendations(library, false, { now + 22_000 },
            continuation = true, fetchPage = { _, _ -> error("exhausted source must not restart early") }))
        library.change { exclude("video", hit(1).id(), "Hidden") }
        assertEquals(before + 1, library.homeInvalidation.value)
    }

    @Test fun cursorBoundsScopeAndRepeatedToken() {
        val store = DiscoveryCursors()
        val policy = LearningPolicy(true, true, .2, 0)
        store.setScope(policy)
        val next = Page("repeat")
        store.accept("a", null, next, now)
        assertSame(next, store.cursor("a", now))
        store.accept("a", next, Page("repeat"), now)
        assertNull(store.cursor("a", now))
        for (i in 1..65) store.accept("source$i", null, Page("token$i"), now)
        assertNull(store.cursor("source1", now))
        assertNotNull(store.cursor("source65", now))
        store.setScope(policy.copy(epoch = 1))
        assertNull(store.cursor("source65", now))
    }
}
