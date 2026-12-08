// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery

import java.util.Locale

internal object InterestGrouping {
    private const val MAX_INTERESTS = 24
    private const val MAX_GROUPING_INPUT = 120

    fun discover(evidence: Collection<InterestEvidence>, now: Long): List<DiscoveredInterest> {
        val ranked = evidence.mapNotNull { it.evaluate(now) }
            .sortedWith(compareByDescending<RankedInterest> { it.quality + it.specificity }.thenBy { it.key })
            .take(MAX_GROUPING_INPUT)

        val distinct = ArrayList<RankedInterest>()
        for (candidate in ranked) {
            if (distinct.none { redundant(it, candidate) || spellingVariant(it, candidate) }) {
                distinct.add(candidate)
            }
        }
        // Without stand-alone evidence, a recurring fragment shared by otherwise separate topics
        // is often an ambiguous word (for example, an entity name or a common field descriptor).
        val usable = distinct.filter { candidate ->
            candidate.tokens.size > 1 || candidate.standaloneShare >= 0.22
        }.sortedWith(compareByDescending<RankedInterest> { it.relevance }
            .thenByDescending { it.quality }.thenBy { it.key }).take(MAX_INTERESTS)

        return usable.map { child ->
            val parent = usable.asSequence().filter { it !== child }
                .mapNotNull { candidate -> parentStrength(child, candidate)?.let { candidate to it } }
                .sortedWith(compareByDescending<Pair<RankedInterest, Double>> { it.second }
                    .thenByDescending { it.first.quality }.thenBy { it.first.key })
                .firstOrNull()?.first
            DiscoveredInterest(
                id = child.id,
                label = child.evidence.label.replaceFirstChar { it.titlecase(Locale.ROOT) },
                parentId = parent?.id,
                canonicalTerms = child.tokens.toList(),
                stage = child.stage,
                confidence = child.confidence,
                relevance = child.relevance,
                evidenceStrength = child.strength,
                sampledSubjects = child.subjects.size,
                recentActiveDays = child.activeDays,
            )
        }
    }

    private fun redundant(first: RankedInterest, second: RankedInterest): Boolean {
        if (first.tokens.none { it in second.tokens }) return false
        val overlap = first.subjects.compare(second.subjects)
        if (overlap.shared < 2) return false
        if (overlap.leftCoverage() >= 0.87 && overlap.rightCoverage() >= 0.87) {
            val nested = first.tokens.containsAll(second.tokens) || second.tokens.containsAll(first.tokens)
            return nested || (first.standaloneShare < 0.45 && second.standaloneShare < 0.45)
        }
        // A weaker generated phrase from inside a strong phrase contributes no extra distinction.
        return first.tokens.size > second.tokens.size && second.tokens.all { it in first.tokens } &&
            second.standaloneShare < 0.18 && overlap.rightCoverage() >= 0.77
    }

    private fun spellingVariant(first: RankedInterest, second: RankedInterest): Boolean {
        if (first.tokens.size != second.tokens.size || first.tokens.size < 2) return false
        val left = first.tokens.filterNot { it in second.tokens }
        val right = second.tokens.filterNot { it in first.tokens }
        return left.size == 1 && right.size == 1 && oneEditApart(left.single(), right.single())
    }

    private fun oneEditApart(a: String, b: String): Boolean {
        if (minOf(a.length, b.length) < 6 || kotlin.math.abs(a.length - b.length) > 1 || a[0] != b[0]) {
            return false
        }
        val different = a.commonPrefixWith(b).length
        if (a.length == b.length) {
            return a.regionMatches(different + 1, b, different + 1, a.length - different - 1) ||
                (different + 1 < a.length && a[different] == b[different + 1] &&
                    a[different + 1] == b[different] && a.substring(different + 2) == b.substring(different + 2))
        }
        val short = if (a.length < b.length) a else b
        val long = if (a.length < b.length) b else a
        return short.regionMatches(different, long, different + 1, short.length - different)
    }

    private fun parentStrength(child: RankedInterest, candidate: RankedInterest): Double? {
        // Strictly broader subject support under the same sampling threshold.
        val overlap = child.subjects.compare(candidate.subjects)
        if (overlap.shared < 2 || overlap.right < overlap.left + 2 || overlap.leftCoverage() < 0.76 ||
            overlap.rightCoverage() > 0.77 || candidate.standaloneShare < 0.26 || candidate.titleShare < 0.25
        ) return null
        val lexical = child.tokens.size > candidate.tokens.size && child.tokens.containsAll(candidate.tokens)
        if (!lexical && (candidate.evidence.lastTime < child.evidence.lastTime ||
                candidate.quality < 0.82 * child.quality || overlap.leftCoverage() < 0.92)
        ) return null
        // Require strictly greater comparable breadth and a global order to rule out cycles when
        // bounded document samples use different pairwise cutoffs.
        val breadth = candidate.subjects.size.compareTo(child.subjects.size)
        val density = child.subjects.samplingCutoff().compareTo(candidate.subjects.samplingCutoff())
        if (breadth < 0 || (breadth == 0 && (density < 0 || (density == 0 && candidate.key >= child.key)))) {
            return null
        }
        return overlap.leftCoverage() + (if (lexical) 0.5 else 0.0) + 0.24 * overlap.rightCoverage()
    }
}
