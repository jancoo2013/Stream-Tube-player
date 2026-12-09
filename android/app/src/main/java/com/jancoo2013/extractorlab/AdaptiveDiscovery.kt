package com.jancoo2013.extractorlab

/** Source scheduling only: final video admission and ranking remain independent. */
internal object AdaptiveDiscovery {
    fun topic(source: String): String? = when (source.substringBefore(':')) {
        "manual" -> ManualInterests.sourceTopic(source)
        "import-topic", "recent-topic" -> source.substringAfterLast(':')
        else -> null
    }

    private fun lane(source: String): String = when (source.substringBefore(':')) {
        "manual", "import-topic", "recent-topic", "topic" -> "topic"
        else -> source.substringBefore(':')
    }

    /** Reuse a due cursor and spend the other turns on different discovery sources. */
    fun replenish(preferred: List<String>, cursors: Set<String>, attempts: Map<String, Long>,
                  budget: Int): List<String> {
        val remaining = preferred.distinct().toMutableList()
        val served = hashSetOf<String>()
        return buildList {
            repeat(budget) { turn ->
                if (remaining.isEmpty()) return@buildList
                val next = (if (turn == 0) remaining.firstOrNull { it in cursors } else null)
                    ?: remaining.filterNot { lane(it) in served }.distinctBy(::lane)
                        .minByOrNull { attempts[lane(it)] ?: Long.MIN_VALUE }
                    ?: remaining.first()
                remaining.remove(next)
                served += lane(next)
                add(next)
            }
        }
    }

    fun laneAttempts(attempts: Map<String, Long>): Map<String, Long> =
        attempts.entries.groupBy { lane(it.key).let { key -> if (key == "semantic-cache") "semantic" else key } }
            .mapValues { (_, entries) -> entries.maxOf { it.value } }

    // Age since the last attempt provides starvation resistance without a fixed
    // topic quota. Scarcity modestly accelerates replenishment of thin pools.
    // All sources of the same topic share one priority, including language variants.
    fun order(sources: List<String>, weights: Map<String, Double>,
              attempts: Map<String, Long>, inventory: Map<String, Int>, now: Long): List<String> {
        val last = attempts.entries.mapNotNull { (source, stamp) ->
            topic(source)?.let { it to stamp }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.maxOrNull()!! }
        fun weight(id: String) = weights[id]?.takeIf { it.isFinite() && it > 0 } ?: 0.0
        fun scarcity(id: String) = 1.0 + 1.0 / (1.0 + (inventory[id] ?: 0).coerceAtLeast(0) / 20.0)
        val groups = sources.distinct().mapNotNull { source ->
            topic(source)?.takeIf { weight(it) > 0 }?.let { it to source }
        }.groupBy({ it.first }, { it.second })
        val topics = groups.keys.sortedWith(
            compareByDescending<String> { it !in last }
                .thenByDescending { id ->
                    val stamp = last[id]
                    val age = if (stamp == null) 1.0 else (now - stamp).coerceAtLeast(1).toDouble()
                    age * weight(id) * scarcity(id)
                }.thenBy { it })
        val queues = topics.map { id -> groups.getValue(id).sortedBy { attempts[it] ?: Long.MIN_VALUE } }
        // First take one due source from each topic; then rotate remaining variants.
        return buildList {
            for (i in 0 until (queues.maxOfOrNull { it.size } ?: 0))
                for (queue in queues) queue.getOrNull(i)?.let { add(it) }
        }
    }
}
