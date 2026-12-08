package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

/** Controlled synthetic comparison. No network, account or viewing data. */
class Rec07DiscoveryComparisonTest {
    private val weights = (1..30).associate { i ->
        "t$i" to when(i) { 1 -> 95.0; 2 -> 40.0; else -> 5.0 }
    }
    private val sources = weights.keys.map { "manual:en:$it:query" }
    private data class Metrics(val requests: Int, val unique: Int, val duplicates: Int,
        val catalog: Int, val byTopic: Map<String, Int>)

    private fun run(adaptive: Boolean): Metrics {
        val attempts = mutableMapOf<String, Long>()
        val counts = mutableMapOf<String, Int>()
        val seen = hashSetOf<Pair<String, Int>>()
        val cache = linkedMapOf<Pair<String, Int>, Long>()
        var duplicates = 0
        var row = 0L
        repeat(240) { tick ->
            val time = tick * 60_000L
            val inventory = cache.keys.groupingBy { AdaptiveDiscovery.topic(it.first)!! }.eachCount()
            val source = if (adaptive) AdaptiveDiscovery.order(sources, weights, attempts, inventory, time).first()
                else sources.sortedBy { attempts[it] ?: Long.MIN_VALUE }.first()
            attempts[source] = time
            val topic = AdaptiveDiscovery.topic(source)!!
            val count = counts.getOrDefault(topic, 0)
            counts[topic] = count + 1
            // The same source has four overlapping pages. A first-page-only
            // implementation sees the same twenty items on every request.
            val start = if (adaptive) (count % 4) * 15 else 0
            if (!adaptive) cache.keys.removeAll { it.first == source }
            for (i in start until start + 20) {
                val key = source to i
                if (!seen.add(key)) duplicates++
                cache[key] = ++row
            }
            if (cache.size > REC_CATALOG_MAX_ROWS) {
                val ordered = cache.entries.sortedByDescending { it.value }
                    .map { CatalogAssociation(it.value, it.key.first) }
                val evicted = CandidateCatalogRetention.evictions(ordered).toHashSet()
                cache.entries.removeAll { it.value in evicted }
            }
        }
        return Metrics(240, seen.size, duplicates, cache.size, counts)
    }

    @Test fun compareFixedFirstPageAndAdaptiveDiscoveryUnderEqualRequestBudget() {
        val old = run(false)
        val updated = run(true)
        println("REC07C synthetic baseline: $old")
        println("REC07C synthetic adaptive: $updated")
        assertEquals(old.requests, updated.requests)
        assertEquals(weights.keys, old.byTopic.keys)
        assertEquals(weights.keys, updated.byTopic.keys)
        assertTrue(updated.unique > old.unique)
        assertTrue(updated.duplicates < old.duplicates)
        assertTrue(updated.catalog <= REC_CATALOG_MAX_ROWS)
        assertTrue(updated.byTopic.getValue("t1") > updated.byTopic.getValue("t30"))
    }
}
