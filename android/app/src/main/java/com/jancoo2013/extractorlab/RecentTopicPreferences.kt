// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import kotlin.math.exp

/** Derived, time-limited weights. The persisted slider and imported profile are the baseline. */
internal object RecentTopicPreferences {
    private const val HALF_LIFE_DAYS = .25
    const val WINDOW_MS = 2 * Model.DAY
    private const val MAX_BOOST = 20.0

    fun meaningful(active: Long, covered: Long): Boolean =
        Model.isMeaningfulWatch(active, covered) && covered >= 5_000

    fun effective(base: Map<String, Double>, manual: List<ManualTopic>,
                  evidence: List<Model.Evidence>, now: Long,
                  eligible: (Model.Item) -> Boolean): Map<String, Double> {
        if (evidence.isEmpty() || ManualInterests.exclusiveTopic(manual) != null) return base
        val excluded = manual.filter { it.weight == 0 }.mapTo(hashSetOf()) { it.id }
        val positiveManual = manual.filter { it.weight in 1..99 }
        val imported = base.keys - manual.map { it.id }.toSet()
        val mass = hashMapOf<String, Double>()
        for (signal in evidence) {
            val item = signal.item()
            if (!eligible(item) || !ManualInterests.allowed(item,manual)) continue
            val matches = ManualInterests.diversityMatches(item,positiveManual,imported).ifEmpty {
                ManualInterests.importTopicStrengths(item).filterKeys { it !in excluded }
            }
            val strength = signal.strength() * Model.decay(now,signal.time(),HALF_LIFE_DAYS)
            val total = matches.values.sum()
            for ((topic, match) in matches) {
                mass.merge(topic, strength * (match / total), Double::plus)
            }
        }
        val boosts = mass.mapValues { (topic, value) ->
            minOf(MAX_BOOST, base[topic]?.times(0.5) ?: MAX_BOOST) * (1 - exp(-value))
        }
        val emerging = boosts.filterKeys { it !in base }.values.sum()
        val emergingScale = if (base.isEmpty() || emerging == 0.0) 1.0
            else minOf(1.0, base.values.sum() * 0.30 / emerging)
        return base + boosts.mapValues { (topic, boost) ->
            base[topic]?.plus(boost) ?: boost * emergingScale
        }
    }
}

/** The same derived topic preferences drive discovery and final home ranking. */
internal fun effectiveDiscoveryWeights(data: Learned, policy: LearningPolicy, now: Long,
                                      blocked: Set<String>, dismissed: Set<String>): Map<String, Double> {
    if (!policy.personal || ManualInterests.exclusiveTopic(policy.manualTopics) != null) return emptyMap()
    val eligible = data.imported.withoutManualOverrides(policy.manualTopics).eligibleTopics(policy)
    val imported = data.imported.topics.filterKeys { it in eligible }.mapValues { it.value.relevance }
        .filterValues { it.isFinite() && it > 0 }
    val maxImported = imported.values.maxOrNull() ?: 1.0
    val baseline = imported.mapValues { 95.0 * (it.value / maxImported) } +
        policy.manualTopics.filter { it.weight in 1..99 }.associate { it.id to it.weight.toDouble() }
    return RecentTopicPreferences.effective(baseline, policy.manualTopics, data.recentTopicEvidence, now) { item ->
        item.id() !in dismissed && item.channel() !in blocked &&
            (!policy.engine2Active() || blocked.isEmpty() || item.channel().isNotBlank())
    }
}
