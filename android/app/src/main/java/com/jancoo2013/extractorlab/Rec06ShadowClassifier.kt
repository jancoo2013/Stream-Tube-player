// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict

internal data class Rec06AuditCandidate(val id: String, val title: String?, val language: String?)
internal data class Rec06TopicAudit(
    val eligiblePool: Int,
    val sampled: Int,
    val completeMetadata: Int,
    val inside: Int,
    val outside: Int,
    val uncertain: Int,
    val hypotheticalPass: Int,
    val absoluteTopics: Int,
    val skippedTopicBudget: Boolean = false,
)

/** Read-only diagnostics: these counts cannot authorize ranking, playback or requests. */
internal object Rec06ShadowClassifier {
    const val MAX_VIDEOS = 32
    const val MAX_TOPICS = 8

    fun audit(candidates: List<Rec06AuditCandidate>, topics: List<ManualTopic>,
              lookup: (Rec06AuditCandidate) -> Rec06FullMetadata?): Rec06TopicAudit? {
        val absolute = topics.filter { it.weight == 0 || it.weight == 100 }
        if (absolute.isEmpty()) return null
        val unique = candidates.groupBy { it.id }.values.mapNotNull { copies ->
            copies.first().takeIf { first -> copies.all { it == first } }
        }.sortedBy { it.id }
        val policy = runCatching {
            SemanticPolicy(emptyList(), absolute.map { SemanticPreference(it.id,it.weight) })
        }.getOrNull()
        if (absolute.size > MAX_TOPICS || policy == null)
            return Rec06TopicAudit(unique.size,0,0,0,0,0,0,absolute.size,true)
        val sample = unique.take(MAX_VIDEOS)
        var complete = 0
        var inside = 0
        var outside = 0
        var uncertain = 0
        var pass = 0
        for (candidate in sample) {
            val evidence = lookup(candidate)?.takeIf {
                it.videoId() == candidate.id && it.title() == candidate.title
            }
            if (evidence != null) complete++
            val verdicts = absolute.associate { topic ->
                val verdict = if (evidence == null) TopicVerdict.UNCERTAIN else
                    Rec06TopicClassifier.classify(topic,evidence.title(),evidence.description(),candidate.language)
                when (verdict) {
                    TopicVerdict.INSIDE -> inside++
                    TopicVerdict.OUTSIDE -> outside++
                    TopicVerdict.UNCERTAIN -> uncertain++
                }
                topic.id to verdict
            }
            if (policy.permits { verdicts[it] ?: TopicVerdict.UNCERTAIN }) pass++
        }
        return Rec06TopicAudit(unique.size,sample.size,complete,inside,outside,uncertain,pass,absolute.size)
    }
}
