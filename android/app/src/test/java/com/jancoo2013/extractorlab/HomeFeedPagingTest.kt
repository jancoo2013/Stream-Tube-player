// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HomeFeedPagingTest {
    private fun row(n: Int, repeat: Boolean = false): RecRow {
        val id = n.toString().padStart(11, '0')
        val hit = LabProvider.Hit(id, "Video $n", "Channel", null, 300, -1,
            null, "UC" + "a".repeat(22), 0L)
        val item = RecommendationModel.item(id, hit.channelId(), hit.title(), null, null, 300, 0L)
        return RecRow(hit, "", RecommendationModel.Score(
            RecommendationModel.Candidate(item, false, repeat, false), emptyMap(), 0.0, ""),
            repeatWatch = repeat)
    }

    private fun capture(rows: List<RecRow>, revision: Long = 0, refresh: Int = 0) = HomeFeedCapture(
        FeedSnapshot(rows, emptyList(), false, emptyMap(), 0, 0, 0, 0, 0, emptyList(), emptyList(), 0, false, false),
        LearningPolicy(true, true, .2, 0), revision, 0, 0, refresh, rows.mapTo(hashSetOf()) { it.hit.id() },
        sessionRevision = revision
    )

    @Test fun cardsExposedAndScrolledPastDuringReadStayInTheOriginalPrefix() = runBlocking {
        val old = capture((1..25).map { row(it, it == 20) })
        val history = mutableSetOf(old.feed.rows.first().hit.id())
        val started = CompletableDeferred<Unit>()
        val unblocked = CompletableDeferred<Unit>()
        var reads = 0
        val pending = async {
            readWithHomeExposure(old, history::toSet) { seen ->
                if (reads++ == 0) { started.complete(Unit); unblocked.await() }
                val prefix = old.feed.rows.take(old.feed.rows.indexOfLast { it.hit.id() in seen } + 1)
                capture(appendHomeRows(prefix, (26..49).map { row(it) }, 10), revision = 1)
            }
        }
        started.await()
        history.add(old.feed.rows[19].hit.id()) // Exposed briefly before returning to the first row.
        unblocked.complete(Unit)
        val result = pending.await()
        assertEquals(2, reads)
        assertEquals(old.feed.rows.take(20), result.feed.rows.take(20))
        assertEquals(result.feed.rows.size, result.seenIds.size)
        for (n in result.feed.rows.indices) assertTrue(result.feed.rows.take(n + 1).count { it.repeatWatch } * 20 <= n + 1)
    }

    @Test fun continuousExposureUsesOneBoundedFallbackAndRejectsStalePublication() = runBlocking {
        val old = capture((1..5).map { row(it) })
        val history = mutableSetOf<String>()
        var reads = 0
        val result = readWithHomeExposure(old, history::toSet) { seen ->
            if (reads < 2) history += old.feed.rows[reads].hit.id()
            reads++
            capture(old.feed.rows.filter { it.hit.id() in seen }, revision = 1)
        }
        assertEquals(3, reads)
        assertEquals(old.feed.rows, result.feed.rows)
        val home = HomeFeedSession()
        assertTrue(home.publish(null, old, 0, current = true))
        val newer = capture(listOf(row(9)), revision = 2)
        assertTrue(home.publish(old, newer, 0, current = true))
        assertFalse(home.publish(old, result, 0, current = true))
        assertFalse(home.publish(newer, result, 0, current = false))
        assertFalse(home.publish(newer, result, 1, current = true))
        assertSame(newer, home.capture)
    }

    @Test fun discoveryDeferralsAndFailuresStayPendingWithinABoundedRetryBudget() {
        val pending = HomeSessionDiscovery()
        assertEquals(100L, pending.readyAt(1, 100))
        pending.record(1, SessionDiscoveryResult.Deferred(40_000), 100)
        assertEquals(40_000L, pending.readyAt(1, 500))
        pending.record(1, SessionDiscoveryResult.Cancelled, 40_000)
        assertEquals(40_000L, pending.readyAt(1, 40_000))
        pending.record(1, SessionDiscoveryResult.Failed(80_000), 40_000)
        assertEquals(80_000L, pending.readyAt(1, 50_000))
        pending.record(1, SessionDiscoveryResult.Failed(120_000), 80_000)
        assertNull(pending.readyAt(1, 120_000))
        assertEquals(90_000L, pending.readyAt(2, 90_000))
        pending.record(1, SessionDiscoveryResult.Completed, 90_001)
        assertEquals(90_002L, pending.readyAt(2, 90_002))
        repeat(4) { pending.record(2, SessionDiscoveryResult.Deferred(130_000), 90_003) }
        assertNull(pending.readyAt(2, 130_000))
    }

    @Test fun appendPreservesPrefixAndDeduplicatesAcrossPages() {
        val prefix = (1..60).map { row(it) }
        val extended = appendHomeRows(prefix, (55..90).map { row(it) }, 10)
        assertEquals(prefix, extended.take(60))
        assertEquals((61..70).map { row(it).hit.id() }, extended.drop(60).map { it.hit.id() })
        assertEquals(70, extended.map { it.hit.id() }.toSet().size)
    }

    @Test fun repeatLimitIsGlobalNotPerPage() {
        val prefix = (1..19).map { row(it) }
        val next = appendHomeRows(prefix, listOf(row(99, true)) + (20..35).map { row(it) }, 10)
        assertEquals(prefix, next.take(19))
        assertTrue(next[19].repeatWatch)
        assertEquals(29, next.size)
        for (n in 1..next.size) assertTrue(next.take(n).count { it.repeatWatch } * 20 <= n)
    }

    @Test fun removedPrefixRowsCannotLeaveExcessRepeats() {
        val shortened = (1..18).map { row(it) } + row(99, true)
        assertEquals(18, appendHomeRows(shortened, emptyList(), 0).size)
    }

    @Test fun prefetchStartsFourRowsBeforeEndAndNotOnEmptyFeed() {
        assertFalse(homeNearEnd(100, 0))
        assertFalse(homeNearEnd(6, 10))
        assertTrue(homeNearEnd(7, 10))
        assertTrue(homeNearEnd(1, 2))
        assertTrue(homeNeedsContinuation(-1, 10, 0))
        assertFalse(homeNeedsContinuation(10, 10, 60))
        assertFalse(homeNeedsContinuation(56, 60, 60))
        assertTrue(homeNeedsContinuation(57, 60, 60))
    }
}
