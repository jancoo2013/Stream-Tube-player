// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class HomeImpressionsTest {
    private val a = VisibleHomeCard("aaaaaaaaaaa", "channel-a")
    private val b = VisibleHomeCard("bbbbbbbbbbb", "channel-b")
    private fun tracker() = HomeImpressions().apply { setScope("policy") }
    private fun HomeImpressions.show(generation: Int, start: Long, vararg cards: VisibleHomeCard) {
        for (t in start..start + 800L step 100L) sample(generation, t, cards.toList())
    }

    @Test fun clipsAgainstViewportAndRejectsInvisibleOrTinyEdges() {
        assertFalse(qualifiesHomeImpression(-101, 200, 0, 500))
        assertTrue(qualifiesHomeImpression(-100, 200, 0, 500))
        assertTrue(qualifiesHomeImpression(400, 200, 0, 500))
        assertFalse(qualifiesHomeImpression(401, 200, 0, 500))
        assertFalse(qualifiesHomeImpression(500, 200, 0, 500))
        assertTrue(qualifiesHomeImpression(-500, 1000, 0, 500))
        assertFalse(qualifiesHomeImpression(0, 0, 0, 500))
        assertFalse(qualifiesHomeImpression(0, 200, 100, 100))
    }

    @Test fun fleetingCardsAndUnseenCandidatesAreNotRecorded() {
        val t = tracker()
        for (now in 0L..700L step 100L) t.sample(0, now, listOf(a))
        assertTrue(t.recent(700).isEmpty())
        t.show(0, 800, b)
        assertEquals(listOf(b.videoId), t.recent(1600).map { it.videoId })
    }

    @Test fun qualifiedDwellIsDeduplicatedAndMetadataRetained() {
        val t = tracker()
        t.show(0, 0, a, a, b)
        t.show(0, 900, a, b)
        val records = t.recent(1700)
        assertEquals(2, records.size)
        assertEquals(1700L, records.first { it.videoId == a.videoId }.dwellMs)
        assertEquals(a.channelId, records.first { it.videoId == a.videoId }.channelId)
        t.pause()
        t.show(0, 2000, a)
        assertEquals(2, t.recent(2800).size)
        assertEquals(1700L, t.recent(2800).first { it.videoId == a.videoId }.dwellMs)
    }

    @Test fun backgroundPauseAndSamplingGapCannotCompleteDwell() {
        val t = tracker()
        for (now in 0L..700L step 100L) t.sample(0, now, listOf(a))
        t.pause()
        t.sample(0, 3000, listOf(a))
        t.sample(0, 4000, listOf(a))
        assertTrue(t.recent(4000).isEmpty())
        t.show(0, 4100, a)
        assertEquals(1, t.recent(4900).size)
    }

    @Test fun refreshHasIndependentDwellAndScopeResetClearsHistory() {
        val t = tracker()
        t.show(0, 0, a)
        t.sample(1, 900, listOf(a))
        assertEquals(1, t.recent(900).size)
        t.show(1, 1000, a)
        assertEquals(2, t.recent(1800).size)
        assertEquals(setOf(a.videoId), t.recentIds("policy", 1800))
        assertTrue(t.recentIds("new-policy", 1800).isEmpty())
        assertFalse(t.setScope("policy"))
        assertTrue(t.setScope("new-policy"))
        assertTrue(t.recent(1800).isEmpty())
        t.setScope(null)
        t.show(2, 2000, a)
        assertTrue(t.recent(2800).isEmpty())
    }

    @Test fun recordsAreBoundedAndExpire() {
        val t = tracker()
        val cards = (1..520).map { VisibleHomeCard(it.toString(), null) }.toTypedArray()
        t.show(0, 0, *cards)
        assertEquals(512, t.recent(800).size)
        assertTrue(t.recent(30 * 60_000L + 801).isEmpty())
    }
}
