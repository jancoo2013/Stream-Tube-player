// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.semantic

import com.jancoo2013.extractorlab.discovery.DiscoveredInterest

internal enum class QueryPurpose { ESTABLISHED, SUBTOPIC, RELATED, EXPLORATION }

/** Only text and language are eligible to leave the device. Other fields are local explanations. */
internal data class DiscoveryQuery(
    val text: String,
    val language: SemanticLanguage,
    val purpose: QueryPurpose,
    val supportingVideos: Int,
)

internal data class SemanticInterestGroup(val representative: DiscoveredInterest, val equivalentIds: Set<String>)

/** Deduplicates the ephemeral snapshot without rewriting REC-03A or persisted manual topic IDs. */
internal fun groupEquivalentInterests(
    interests: List<DiscoveredInterest>,
    index: SemanticEvidence,
): List<SemanticInterestGroup> = interests.take(24).groupBy { interest ->
    val key = conceptKey(interest) ?: return@groupBy interest.id
    minOf(key, index.aliases(key) ?: key)
}.values.map { members ->
    val preferred = members.sortedWith(compareByDescending<DiscoveredInterest> { it.relevance }
        .thenByDescending { it.confidence }.thenBy { it.id }).first()
    SemanticInterestGroup(preferred, members.mapTo(LinkedHashSet()) { it.id })
}

/** No transport or history access. Every emitted phrase has independently recurring public wording. */
internal class DynamicQueries(private val index: SemanticEvidence) {
    private data class Candidate(
        val term: SemanticTerm,
        val purpose: QueryPurpose,
        val priority: Double,
    )

    fun generate(
        interests: List<DiscoveredInterest>,
        policy: SemanticPolicy,
        limit: Int = 8,
        verdict: (DiscoveryQuery, String) -> TopicVerdict = { _, _ -> TopicVerdict.UNCERTAIN },
    ): List<DiscoveryQuery> {
        val budget = limit.coerceIn(0, MAX_OUTPUT)
        if (budget == 0) return emptyList()
        val pool = ArrayList<Candidate>()
        val groups = groupEquivalentInterests(interests, index)
        val anchors = groups.flatMap { group ->
            group.equivalentIds.map { it to conceptKey(group.representative) }
        }.toMap()
        for (group in groups) {
            val interest = group.representative
            val anchor = conceptKey(interest) ?: continue
            val persistent = interest.stage == DiscoveredInterest.Stage.PERSISTENT
            val priority = 0.65 * interest.relevance + 0.15 * interest.confidence +
                (if (persistent) 0.20 else 0.0) + 0.30 * minOf(index.support(anchor), 10) / 10
            val parent = anchors[interest.parentId]
            val anchorWords = anchor.split(' ').toSet()
            val confirmedParent = parent != null && parent != anchor && (
                anchorWords.containsAll(parent.split(' ')) ||
                    index.related(anchor).any { it.key == parent && it.strength >= 0.34 }
                )
            val purpose = when {
                confirmedParent -> QueryPurpose.SUBTOPIC
                persistent -> QueryPurpose.ESTABLISHED
                else -> QueryPurpose.EXPLORATION
            }
            val alias = index.aliases(anchor)
            if (purpose != QueryPurpose.EXPLORATION || index.support(anchor) >= 3) {
                add(pool, anchor, purpose, priority)
                alias?.let { add(pool, it, purpose, priority) }
            }
            for (key in listOfNotNull(anchor, alias)) {
                for (relation in index.related(key).filter { ' ' in it.key }.take(10)) {
                    // Shared-context-only paths are useful for ranking but too weak for outbound queries.
                    val kind = if (relation.strength >= 0.34) QueryPurpose.RELATED else QueryPurpose.EXPLORATION
                    if (relation.support >= (if (kind == QueryPurpose.RELATED) 2 else 3)) {
                        add(pool, relation.key, kind, priority * relation.strength, minimumWords = 2)
                        index.aliases(relation.key)?.let {
                            add(pool, it, kind, priority * relation.strength, minimumWords = 2)
                        }
                    }
                }
            }
        }
        val eligible = pool.groupBy { it.term.key to it.purpose }.values.map { options -> options.maxBy { it.priority } }.mapNotNull { candidate ->
            val language = candidate.term.language ?: return@mapNotNull null
            if (!policy.languageAllowed(language.code)) return@mapNotNull null
            val query = DiscoveryQuery(candidate.term.label, language, candidate.purpose,
                index.support(candidate.term.key))
            if (!policy.permits { verdict(query, it) }) return@mapNotNull null
            candidate.copy(priority = candidate.priority + policy.adjustment { verdict(query, it) })
        }
        val classes = eligible.sortedWith(compareByDescending<Candidate> { it.priority }
            .thenBy { it.term.key }).groupBy { it.purpose }.mapValues { ArrayDeque(it.value) }
        val chosen = ArrayList<SemanticTerm>()
        val output = ArrayList<DiscoveryQuery>()
        val order = QueryPurpose.entries
        repeat(budget) {
            var selected = false
            for (offset in order.indices) {
                val purpose = order[(it + offset) % order.size]
                if (purpose == QueryPurpose.EXPLORATION && output.any { query -> query.purpose == purpose }) continue
                val queue = classes[purpose] ?: continue
                while (queue.isNotEmpty()) {
                    val candidate = queue.removeFirst()
                    val term = candidate.term
                    val language = checkNotNull(term.language)
                    if (chosen.any { nearDuplicate(it, term) }) continue
                    val query = DiscoveryQuery(term.label, language, purpose, index.support(term.key))
                    output.add(query)
                    chosen.add(term)
                    selected = true
                    break
                }
                if (selected) break
            }
            if (!selected) return output
        }
        return output
    }

    private fun add(
        pool: MutableList<Candidate>,
        key: String,
        purpose: QueryPurpose,
        priority: Double,
        minimumWords: Int = 1,
    ) {
        val term = index.publicPhrase(key) ?: return
        if (term.words.size >= minimumWords) pool.add(Candidate(term, purpose, priority))
    }

    private fun nearDuplicate(a: SemanticTerm, b: SemanticTerm): Boolean {
        if (a.key == b.key || index.aliases(a.key) == b.key) return true
        val overlap = a.words.count(b.words::contains)
        return overlap.toDouble() / (a.words.size + b.words.size - overlap) >= 0.80
    }

    private companion object {
        const val MAX_OUTPUT = 12
    }
}
