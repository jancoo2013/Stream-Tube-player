// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.semantic

import com.jancoo2013.extractorlab.discovery.DiscoveredInterest

internal enum class MatchKind {
    PHRASE, EQUIVALENT, LEXICAL, RELATED, SHARED_CONTEXT,
}

internal data class RelevanceEvidence(
    val kind: MatchKind,
    val term: String,
    val field: Field,
    val support: Int,
    val contribution: Double,
) {
    enum class Field { TITLE, DESCRIPTION, CHANNEL }
}

internal data class SemanticScore(
    val score: Double,
    val evidence: RelevanceEvidence?,
    val supportingContext: Int,
) {
    val relevant: Boolean get() = score >= 0.52
}

/** Pure read API over the incremental evidence index. Scores are ordinal and uncalibrated. */
internal class SemanticRelevance(private val index: SemanticEvidence) {
    /** null denotes policy ineligibility. The existing manual eligibility result is a separate veto. */
    fun evaluate(
        video: PublicVideoText,
        interest: DiscoveredInterest,
        policy: SemanticPolicy,
        existingManualAllowed: Boolean,
        verdict: (String) -> TopicVerdict = { TopicVerdict.UNCERTAIN },
    ): SemanticScore? {
        if (!existingManualAllowed || !policy.languageAllowed(video.language) || !policy.permits(verdict)) return null
        return evaluateTerms(SemanticText.terms(video),interest,policy,verdict)
    }

    /** Same individual score and admission checks, sharing only immutable parsed video terms.
     * No cross-video cache or retained metadata. Empty interests do not parse the video. */
    fun evaluateAll(
        video: PublicVideoText,
        interests: List<DiscoveredInterest>,
        policy: SemanticPolicy,
        existingManualAllowed: Boolean,
        verdict: (String) -> TopicVerdict = { TopicVerdict.UNCERTAIN },
    ): List<SemanticScore?> {
        val terms by lazy(LazyThreadSafetyMode.NONE) { SemanticText.terms(video) }
        return interests.map { interest ->
            if (!existingManualAllowed || !policy.languageAllowed(video.language) || !policy.permits(verdict)) null
            else evaluateTerms(terms,interest,policy,verdict)
        }
    }

    private fun evaluateTerms(terms: VideoTerms, interest: DiscoveredInterest, policy: SemanticPolicy,
                              verdict: (String) -> TopicVerdict): SemanticScore {
        val score = match(terms,interest)
        // A preference can affect ordering among plausible matches. It cannot create evidence.
        return if (score.relevant) score.copy(score = (score.score + policy.adjustment(verdict)).coerceIn(0.52, 1.0))
        else score
    }

    private fun match(video: VideoTerms, interest: DiscoveredInterest): SemanticScore {
        val anchor = conceptKey(interest) ?: return SemanticScore(0.0, null, 0)
        val anchorWords = anchor.split(' ').toSet()
        val anchorAlias = index.aliases(anchor)
        val relations = (index.related(anchor) + anchorAlias?.let(index::related).orEmpty())
            .groupBy { it.key }.mapValues { (_, links) -> links.maxBy { it.strength } }
        val context = independentContexts(video.title.values.filter { it.key in relations }.map { it.words })
        val narrowContext = interest.canonicalTerms.asSequence().take(16)
            .flatMap { it.split(' ').asSequence() }.filterNot(anchorWords::contains).toSet()
        val senseEvidence = narrowContext.isNotEmpty() && narrowContext.any(video.title::containsKey)
        val fields = listOf(
            RelevanceEvidence.Field.TITLE to video.title,
            RelevanceEvidence.Field.DESCRIPTION to video.description,
            RelevanceEvidence.Field.CHANNEL to video.channel,
        )
        var best: RelevanceEvidence? = null
        for ((field, terms) in fields) {
            val fieldWeight = when (field) {
                RelevanceEvidence.Field.TITLE -> 1.0
                RelevanceEvidence.Field.DESCRIPTION -> 0.46
                RelevanceEvidence.Field.CHANNEL -> 0.32
            }
            for (term in terms.values) {
                val hit = when {
                    term.key == anchor -> {
                        val score = when {
                            anchorWords.size > 1 -> 0.94
                            senseEvidence || context >= 2 -> 0.82
                            context == 1 && narrowContext.isEmpty() -> 0.67
                            else -> 0.42
                        }
                        RelevanceEvidence(MatchKind.PHRASE, term.label, field, index.support(anchor), score)
                    }
                    term.key == anchorAlias ->
                        RelevanceEvidence(MatchKind.EQUIVALENT, term.label, field, index.support(term.key), 0.91)
                    term.words.size == anchorWords.size && anchorWords.size > 1 && term.words == anchorWords && context >= 1 ->
                        RelevanceEvidence(MatchKind.LEXICAL, term.label, field, 0, 0.75)
                    term.key in relations -> {
                        val relation = relations.getValue(term.key)
                        val score = if (term.words.size >= 2 || context >= 2) 0.43 + 0.33 * relation.strength else 0.38
                        RelevanceEvidence(MatchKind.RELATED, term.label, field, relation.support, score)
                    }
                    field == RelevanceEvidence.Field.TITLE && term.words.size >= 2 && relations.isNotEmpty() -> {
                        val shared = index.related(term.key).filter { ' ' in it.key && it.key in relations }
                        val count = independentContexts(shared.map { it.key.split(' ').toSet() })
                        val score = if (count >= 2) 0.48 + 0.16 * shared.map {
                            minOf(it.strength, relations.getValue(it.key).strength)
                        }.average() else 0.0
                        RelevanceEvidence(MatchKind.SHARED_CONTEXT, term.label, field,
                            shared.minOfOrNull { it.support } ?: 0, score)
                    }
                    else -> continue
                }
                val weighted = hit.copy(contribution = hit.contribution * fieldWeight)
                if (weighted.contribution > (best?.contribution ?: 0.0)) best = weighted
            }
        }
        return SemanticScore(best?.contribution ?: 0.0, best, context)
    }

    private fun independentContexts(contexts: List<Set<String>>): Int {
        val counted = HashSet<String>()
        var count = 0
        for (words in contexts.sortedBy { it.size }) {
            if (words.none(counted::contains)) {
                count++
                counted.addAll(words)
            }
        }
        return count
    }
}

internal fun conceptKey(interest: DiscoveredInterest): String? {
    val labelTerms = SemanticText.extract(interest.label.take(160))
    val canonical = interest.canonicalTerms.asSequence().take(16).toSet()
    return labelTerms.filter { canonical.containsAll(it.words) }.maxByOrNull { it.words.size }?.key
        ?: labelTerms.maxByOrNull { it.words.size }?.key
}
