// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model

internal data class ImportedWeight(val recent: Double, val longTerm: Double) {
    val relevance: Double get() = recent + .55 * longTerm
    operator fun plus(other: ImportedWeight) = ImportedWeight(recent + other.recent, longTerm + other.longTerm)
    operator fun times(factor: Double) = ImportedWeight(recent * factor, longTerm * factor)
}

internal data class ImportedSignals(val topics: Map<String, ImportedWeight> = emptyMap()) {
    val hasInterests get() = topics.isNotEmpty()
    val records get() = topics.size

    fun enrich(profile: Model.Profile) {
        topics.forEach { (topic, weight) ->
            profile.importedRecent[topic] = weight.recent
            profile.importedLongTerm[topic] = weight.longTerm
        }
    }

    /** Explicit manual weights override imported evidence, not add a second
     * independent weight for the same topic. Untouched aggregates are unchanged. */
    fun withoutManualOverrides(manual: List<ManualTopic>): ImportedSignals {
        val ids = manual.map { it.id }.toSet()
        return ImportedSignals(topics.filterKeys { it !in ids })
    }

    fun eligibleTopics(policy: LearningPolicy): Set<String> =
        if (!policy.personal || ManualInterests.exclusiveTopic(policy.manualTopics) != null) emptySet()
        else topics.keys - policy.manualTopics.filter { it.weight == 0 }.map { it.id }.toSet()
}

/** Imported watches are weak observations; no implied playback duration or completion. */
internal class ImportSignalAccumulator(private val now: Long) {
    private class Evidence {
        private var directWeight = ImportedWeight(0.0, 0.0)
        private var observedWeight = ImportedWeight(0.0, 0.0)
        private val daily = mutableMapOf<Long, Int>()

        fun explicit(weight: ImportedWeight) {
            directWeight += weight
        }

        fun observe(day: Long, weight: ImportedWeight) {
            val count = daily.getOrDefault(day, 0)
            if (count < 3) {
                observedWeight += weight
                daily[day] = count + 1
            }
        }

        fun value(minDays: Int = 2): ImportedWeight? {
            val total = directWeight + if (daily.size >= minDays) observedWeight else ImportedWeight(0.0, 0.0)
            return total.takeIf { it.relevance >= .055 }
        }
    }

    private val topics = mutableMapOf<String, Evidence>()
    private val searches = mutableMapOf<String, Evidence>()
    private val seenDays = hashSetOf<Pair<String, Long>>()
    private val searchDays = hashSetOf<Pair<String, Long>>()

    fun add(event: TakeoutEvent) {
        val stamp = event.stamp
        val day = (stamp ?: 0L) / DAY_MS
        val strength = when (event.kind) {
            TakeoutKind.SUBSCRIPTION -> 2.0
            TakeoutKind.LIKE -> 1.45
            TakeoutKind.SAVED -> .8
            TakeoutKind.WATCH -> .38
            TakeoutKind.SEARCH -> .16
        }
        val weight = if (stamp == null || event.kind == TakeoutKind.SUBSCRIPTION) {
            // An active relationship or undated save has no historical time to assign.
            ImportedWeight(0.0, strength)
        } else {
            if (stamp < now - 730 * DAY_MS) return
            ImportedWeight(Model.decay(now, stamp, 35.0), Model.decay(now, stamp, 150.0)) * strength
        }
        if (event.kind == TakeoutKind.SEARCH) {
            ManualInterests.importTopicIds(event.topics).forEach { topic ->
                if (searchDays.add(topic to day)) searches.getOrPut(topic, ::Evidence).observe(day, weight)
            }
            return
        }
        if (event.kind == TakeoutKind.WATCH &&
            (event.video == null || !seenDays.add(event.video to day))) return
        ManualInterests.importTopicIds(event.topics).forEach { topic ->
            val evidence = topics.getOrPut(topic, ::Evidence)
            if (event.kind == TakeoutKind.WATCH) evidence.observe(day, weight) else evidence.explicit(weight)
        }
    }

    fun build(): ImportedSignals {
        val combined = topics.mapNotNull { (topic, evidence) -> evidence.value()?.let { topic to it } }.toMap().toMutableMap()
        for ((topic, evidence) in searches) {
            evidence.value(minDays = 3)?.let { combined.merge(topic, it, ImportedWeight::plus) }
        }
        return ImportedSignals(combined.mapValues { (_, weight) ->
            ImportedWeight(weight.recent.coerceIn(0.0, 4.0), weight.longTerm.coerceIn(0.0, 6.0))
        })
    }
}
