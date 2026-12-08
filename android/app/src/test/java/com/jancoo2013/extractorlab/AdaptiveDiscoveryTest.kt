package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class AdaptiveDiscoveryTest {
    private fun source(id: String, variant: String = "ru") = "manual:$variant:$id:query"

    @Test fun thirtyUnequalTopicsAreServedAndHighWeightsReceiveMoreRequests() {
        val ids = (1..30).map { "t$it" }
        val weights = ids.mapIndexed { i, id -> id to (5.0 + i * 3.0) }.toMap()
        val sources = ids.flatMap { listOf(source(it), source(it, "en")) }
        val attempts = mutableMapOf<String, Long>()
        val counts = mutableMapOf<String, Int>()
        repeat(3000) { step ->
            val chosen = AdaptiveDiscovery.order(sources, weights, attempts, emptyMap(), step * 60_000L).first()
            val id = AdaptiveDiscovery.topic(chosen)!!
            attempts[chosen] = step * 60_000L
            counts[id] = (counts[id] ?: 0) + 1
        }
        assertEquals(ids.toSet(), counts.keys)
        assertTrue(counts.getValue("t30") > counts.getValue("t1") * 5)
        assertTrue(counts.getValue("t1") > 2)
    }

    @Test fun unseenWeakTopicsWinBeforeRepeatedStrongTopicsAndVariantsRotate() {
        val high = source("high")
        val highEn = source("high", "en")
        val low = source("low")
        val weights = mapOf("high" to 95.0, "low" to 5.0)
        val order = AdaptiveDiscovery.order(listOf(high, highEn, low), weights,
            mapOf(high to 100L), emptyMap(), 200L)
        assertEquals(listOf(low, highEn, high), order)
    }

    @Test fun depletedTopicsAreRefilledAndRecentWeightChangesPriority() {
        val a = source("a")
        val b = source("b")
        val attempts = mapOf(a to 100L, b to 100L)
        assertEquals(b, AdaptiveDiscovery.order(listOf(a,b), mapOf("a" to 20.0,"b" to 20.0),
            attempts, mapOf("a" to 120,"b" to 0), 200L).first())
        assertEquals(a, AdaptiveDiscovery.order(listOf(a,b), mapOf("a" to 40.0,"b" to 20.0),
            attempts, mapOf("a" to 120,"b" to 0), 200L).first())
    }

    @Test fun excludedOrUnavailableTopicsAreNeverScheduled() {
        val sources = listOf(source("allowed"), source("zero"), "import-topic:en:absent",
            "recent-topic:ru:0:recent", "public:overview")
        val result = AdaptiveDiscovery.order(sources, mapOf("allowed" to 5.0, "zero" to 0.0,
            "recent" to 10.0), emptyMap(), emptyMap(), 100L)
        assertEquals(setOf(source("allowed"), "recent-topic:ru:0:recent"), result.toSet())
        assertTrue(AdaptiveDiscovery.order(emptyList(), mapOf("allowed" to 5.0),
            emptyMap(), emptyMap(), 100L).isEmpty())
    }
}
