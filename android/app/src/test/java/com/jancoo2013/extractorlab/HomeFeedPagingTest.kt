// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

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
