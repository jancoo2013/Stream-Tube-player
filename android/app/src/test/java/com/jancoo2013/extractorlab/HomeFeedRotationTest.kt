package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class HomeFeedRotationTest {
    @Test fun shortFeedsRotateEvenWithoutNewNetworkResults() {
        val rows = listOf("a", "b", "c")
        assertEquals(listOf("b", "c", "a"), rotateRecommendationRows(rows, 1) { it == "a" })
        assertEquals(listOf("c", "a", "b"), rotateRecommendationRows(rows, 2) { it == "b" })
        assertEquals(rows, rotateRecommendationRows(rows, 0))
    }

    @Test fun changedRankingCannotRepeatThePreviouslyDisplayedLeader() {
        val old = (0 until 25).toList()
        val newRanking = old.toMutableList().apply { add(10, removeAt(0)) }
        val refreshed = rotateRecommendationRows(newRanking, 1) { it == old.first() }
        assertNotEquals(old.first(), refreshed.first())
        assertEquals(newRanking.size, refreshed.size)
        assertEquals(newRanking.toSet(), refreshed.toSet())
    }

    @Test fun wraparoundAndSingleCandidateHaveHonestFallbacks() {
        val rows = listOf("a", "b")
        assertEquals(listOf("b", "a"), rotateRecommendationRows(rows, 2) { it == "a" })
        assertEquals(listOf("a"), rotateRecommendationRows(listOf("a"), 1) { it == "a" })
        assertTrue(rotateRecommendationRows(emptyList<String>(), 1).isEmpty())
        assertEquals(rows, rotateRecommendationRows(rows, -1))
        assertEquals(rows, rotateRecommendationRows(rows, 1, 0))
    }

    @Test fun repeatedRefreshPreservesEveryEligibleItemAndChangesLeader() {
        for (size in 2..60) {
            val rows = (0 until size).toList()
            var displayed = rows
            for (generation in 1..120) {
                val leader = displayed.first()
                displayed = rotateRecommendationRows(rows, generation) { it == leader }
                assertNotEquals(leader, displayed.first())
                assertEquals(rows.size, displayed.size)
                assertEquals(rows.toSet(), displayed.toSet())
            }
        }
    }
}
