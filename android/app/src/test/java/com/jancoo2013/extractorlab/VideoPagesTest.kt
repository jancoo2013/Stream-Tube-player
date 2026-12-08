package com.jancoo2013.extractorlab

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.Page

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class VideoPagesTest {
    private fun hit(id: String) = LabProvider.Hit(id, null, null, null, -1, -1, null, null, null)
    private fun page(vararg ids: String, next: Page? = null) =
        LabProvider.SearchResult(ids.map(::hit), ids.size, ids.size, 0, null, next)

    @Test fun failedRefreshKeepsResultsAndRetryReplacesFromFirstPage() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pages = VideoPages(scope)
        val cursor = Page("old")
        val requests = mutableListOf<Page?>()
        pages.first {
            requests.add(it)
            when (requests.size) {
                1 -> page("aaaaaaaaaaa", next = cursor)
                2 -> page("bbbbbbbbbbb")
                3 -> throw ProviderFailure("TIMEOUT")
                else -> page("ccccccccccc")
            }
        }
        pages.next()
        pages.refresh()
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), pages.items.map { it.id() })
        assertEquals("TIMEOUT", pages.error)
        pages.retry()
        assertEquals(listOf(null, cursor, null, null), requests)
        assertEquals("ccccccccccc", pages.items.single().id())
        assertFalse(pages.more)
        scope.cancel()
    }

    @Test fun partialRefreshPreservesCachedListAndContinuation() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pages = VideoPages(scope)
        val cursor = Page("cached")
        var requests = 0
        pages.first { next ->
            when (++requests) {
                1 -> page("aaaaaaaaaaa", next = cursor)
                2 -> LabProvider.SearchResult(listOf(hit("bbbbbbbbbbb")), 2, 2, 1, "PARSING", null)
                else -> { assertSame(cursor, next); page("ccccccccccc") }
            }
        }
        pages.refresh()
        assertEquals("PARSING", pages.error)
        assertEquals(listOf("aaaaaaaaaaa"), pages.items.map { it.id() })
        assertTrue(pages.more)
        pages.next()
        assertEquals(listOf("aaaaaaaaaaa", "ccccccccccc"), pages.items.map { it.id() })
        scope.cancel()
    }

    @Test fun appendDeduplicateRetryAndEnd() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pages = VideoPages(scope)
        var requests = 0
        val cursor = Page("continuation")
        pages.first {
            requests++
            when (requests) {
                1 -> page("aaaaaaaaaaa", next = cursor)
                2 -> throw ProviderFailure("TIMEOUT")
                else -> { assertSame(cursor, it); page("aaaaaaaaaaa", "bbbbbbbbbbb") }
            }
        }
        pages.next()
        assertNotNull(pages.error)
        assertEquals(1, pages.items.size)
        pages.next(); pages.next()
        assertEquals(listOf("aaaaaaaaaaa","bbbbbbbbbbb"), pages.items.map { it.id() })
        assertEquals(3, requests)
        assertFalse(pages.more)
        scope.cancel()
    }

    @Test fun newQueryRejectsLateOldResultAndDuplicateRequests() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pages = VideoPages(scope)
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        pages.first { calls++; withContext(NonCancellable) { gate.await() }; page("aaaaaaaaaaa") }
        pages.next()
        assertEquals(1, calls)
        pages.first { page("bbbbbbbbbbb") }
        gate.complete(Unit)
        assertEquals("bbbbbbbbbbb", pages.items.single().id())
        assertFalse(pages.loading)
        scope.cancel()
    }
}
