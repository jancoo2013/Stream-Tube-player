// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.Page

class PlaybackQueueTest {
    private val first = hit('a')
    private val second = hit('b')
    private val third = hit('c')
    private val fourth = hit('d')

    @Test fun opensAtSelectedVideoAndNeverWrapsOrRepeats() = runBlocking {
        val queue = PlaybackQueue(second.id(), listOf(first, second, third, first, third, fourth))
        assertEquals(third, queue.next())
        assertEquals(third, queue.next()) // Looking ahead does not consume an entry.
        queue.consume(third.id())
        assertEquals(fourth, queue.next())
        queue.consume(fourth.id())
        assertNull(queue.next())
        assertEquals(setOf(first.id(), second.id(), third.id(), fourth.id()), queue.excludedIds)
    }

    @Test fun opensLinkedPlaylistInOrderAcrossPagesAndStopsRepeatedCursor() = runBlocking {
        val pageOne = Page("https://www.youtube.com/playlist?list=example", "page-two")
        val pageTwo = Page("https://www.youtube.com/playlist?list=example", "page-three")
        val requested = mutableListOf<Page?>()
        val pages = PlaylistPages(second.id()) { cursor ->
            requested += cursor
            when (cursor) {
                null -> page(listOf(first), pageOne)
                pageOne -> page(listOf(second, third), pageTwo)
                else -> page(listOf(first, third, fourth), pageTwo)
            }
        }
        val queue = PlaybackQueue(second.id(), playlist = pages)
        assertEquals(third, queue.next())
        queue.consume(third.id())
        assertEquals(fourth, queue.next())
        queue.consume(fourth.id())
        assertNull(queue.next())
        assertEquals(listOf(null, pageOne, pageTwo), requested)
    }

    @Test fun usesRecommendationOnlyAfterQueueAndFiltersPreviouslyPlayedIds() = runBlocking {
        val queue = PlaybackQueue(first.id(), listOf(first, second))
        val recommendations = mutableListOf<Set<String>>()
        val recommend: suspend (Set<String>) -> LabProvider.Hit? = { seen ->
            recommendations += seen
            listOf(first, second, third).firstOrNull { it.id() !in seen }
        }
        assertEquals(second, nextPlayableVideo(queue, recommend) { it })
        assertTrue(recommendations.isEmpty())
        queue.consume(second.id())
        assertEquals(third, nextPlayableVideo(queue, recommend) { it })
        assertEquals(listOf(setOf(first.id(), second.id())), recommendations)
        queue.consume(third.id())
        assertNull(nextPlayableVideo(queue, recommend) { it })
    }

    @Test fun skipsUnavailableVideosButStopsImmediatelyOnNetworkFailure() = runBlocking {
        val queue = PlaybackQueue(first.id(), listOf(first, second, third, fourth))
        val attempted = mutableListOf<LabProvider.Hit>()
        val failure = runCatching {
            nextPlayableVideo(queue, { error("Queue still has entries") }) { hit ->
                attempted += hit
                throw ProviderFailure(if (hit == second) "ContentNotAvailableException" else "NETWORK_IO")
            }
        }.exceptionOrNull() as ProviderFailure
        assertEquals("NETWORK_IO", failure.code)
        assertEquals(listOf(second, third), attempted)
        assertEquals(setOf(first.id(), second.id()), queue.excludedIds)
        assertEquals(third, queue.next())
    }

    @Test fun burstOfUnavailableVideosHasABoundedAttemptBudget() = runBlocking {
        val queue = PlaybackQueue(first.id(), ('a'..'z').map(::hit))
        val attempted = mutableListOf<LabProvider.Hit>()
        val failure = runCatching {
            nextPlayableVideo(queue, { null }) { hit ->
                attempted += hit
                throw ProviderFailure("NO_STREAM")
            }
        }.exceptionOrNull() as ProviderFailure
        assertEquals("QUEUE_UNAVAILABLE_LIMIT", failure.code)
        assertEquals(('b'..'f').map(::hit), attempted)
        assertEquals(hit('g'), queue.next())
    }

    @Test fun cancellingPreparationLeavesAnUnplayedCandidateInTheQueue() = runBlocking {
        val queue = PlaybackQueue(first.id(), listOf(first, second))
        val reached = CompletableDeferred<Unit>()
        val result = CompletableDeferred<LabProvider.Hit>()
        val job = launch {
            nextPlayableVideo(queue, { null }) {
                reached.complete(Unit)
                result.await()
            }
        }
        reached.await()
        job.cancelAndJoin()
        assertEquals(second, queue.next())
        assertEquals(setOf(first.id()), queue.excludedIds)
    }

    @Test fun onlyOneTicketForNaturalCompletionAndNoneBeforePlaybackStarts() {
        val gate = PlaybackAdvanceGate()
        assertNull(gate.complete(allowed = true))
        gate.playing()
        val ticket = requireNotNull(gate.complete(allowed = true))
        assertTrue(gate.canCommit(ticket, allowed = true))
        assertNull(gate.complete(allowed = true))
        gate.finish(ticket)
        assertFalse(gate.canCommit(ticket, allowed = true))
    }

    @Test fun stopPauseAndLifecycleChangesRevokeAnOutstandingTransition() {
        val gate = PlaybackAdvanceGate()
        gate.playing()
        val ticket = requireNotNull(gate.complete(allowed = true))
        assertFalse(gate.canCommit(ticket, allowed = eligibility(visible = false)))
        assertFalse(gate.canCommit(ticket, allowed = eligibility(playWhenReady = false)))
        assertFalse(gate.canCommit(ticket, allowed = eligibility(suppressed = true)))
        assertFalse(gate.canCommit(ticket, allowed = eligibility(enabled = false)))
        gate.cancel()
        assertFalse(gate.canCommit(ticket, allowed = true))
        assertNull(gate.complete(allowed = true))
        gate.newItem()
        gate.playing()
        assertNotNull(gate.complete(allowed = true))
    }

    @Test fun backgroundCompletionIsConsumedWithoutDeferringToForeground() {
        val gate = PlaybackAdvanceGate()
        gate.playing()
        assertNull(gate.complete(allowed = eligibility(visible = false)))
        assertNull(gate.complete(allowed = eligibility()))
    }

    @Test fun playbackErrorAndManualEndSeekCannotTriggerAutoplay() {
        val gate = PlaybackAdvanceGate()
        gate.playing()
        gate.error()
        gate.playing() // Existing stream recovery can resume the same video.
        assertNull(gate.complete(allowed = true))
        assertFalse(eligibility(playbackFailed = true))

        gate.newItem()
        gate.playing()
        gate.seek(toEnd = true)
        assertNull(gate.complete(allowed = true))
        gate.seek(toEnd = false)
        gate.playing()
        assertNotNull(gate.complete(allowed = true))
    }

    @Test fun errorDuringNextVideoPreparationRevokesItsTicket() {
        val gate = PlaybackAdvanceGate()
        gate.playing()
        val ticket = requireNotNull(gate.complete(allowed = true))
        gate.error()
        assertFalse(gate.canCommit(ticket, allowed = true))
    }

    private fun eligibility(
        enabled: Boolean = true, visible: Boolean = true, playWhenReady: Boolean = true,
        suppressed: Boolean = false, playbackFailed: Boolean = false
    ) = canAdvanceVideo(enabled, visible, playWhenReady, suppressed, playbackFailed)

    private fun page(hits: List<LabProvider.Hit>, cursor: Page?) =
        LabProvider.SearchResult(hits, hits.size, hits.size, 0, null, cursor)

    private fun hit(letter: Char) = LabProvider.Hit(letter.toString().repeat(11), letter.toString(),
        null, null, 30, -1, null, null, null)
}
