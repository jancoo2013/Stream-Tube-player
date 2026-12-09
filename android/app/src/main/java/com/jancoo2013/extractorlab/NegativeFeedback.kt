// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import com.jancoo2013.extractorlab.discovery.InterestLanguage
import kotlin.math.exp

internal data class SemanticRejection(val item: Model.Item, val stamp: Long)

/** Immutable feedback for a ranking pass. Title vocabulary deliberately omits channel and broad topic metadata. */
internal class NegativeFeedback(
    rejections: List<SemanticRejection>,
    positiveWatches: List<Model.Evidence>,
    now: Long,
) {
    private class Signal(val item: Model.Item, val immediate: Double, val persistent: Double)
    private val byTerm: Map<String, List<Signal>> = buildMap<String, MutableList<Signal>> {
        for ((item, stamp) in rejections) {
            val recovery = positiveWatches.sumOf { watch ->
                if (watch.time() <= stamp) 0.0
                else similarity(item, watch.item()).takeIf { it >= CLOSE }?.let {
                    watch.strength() * it
                } ?: 0.0
            }
            val remaining = exp(-0.55 * recovery)
            val immediate = remaining * (0.8 * Model.decay(now, stamp, 8.0 / 1440) +
                0.2 * Model.decay(now, stamp, 4.0 / 24))
            val signal = Signal(item, immediate, remaining * Model.decay(now, stamp, 7.0))
            for (term in item.titleTokens()) getOrPut(term) { mutableListOf() }.add(signal)
        }
    }

    fun penalty(title: String): Double {
        if (byTerm.isEmpty()) return 0.0
        val candidate = item("", title) ?: return 0.0
        val matches = mutableSetOf<Signal>()
        for (term in candidate.titleTokens()) byTerm[term]?.let(matches::addAll)
        var immediate = 0.0
        var close = 0.0
        var strongestClose = 0.0
        var wider = 0.0
        var strongestWider = 0.0
        var secondWider = 0.0
        for (event in matches) {
            val similarity = similarity(candidate, event.item)
            if (similarity < WIDER) continue
            val support = similarity * event.persistent
            wider += support
            if (support >= strongestWider) {
                secondWider = strongestWider
                strongestWider = support
            } else if (support > secondWider) secondWider = support
            if (similarity < CLOSE) continue
            immediate += similarity * event.immediate
            close += support
            strongestClose = maxOf(strongestClose, support)
        }
        // Only independent corroboration contributes to the persistent layers.
        return 0.18 * squash(immediate) + 0.09 * squash(close - strongestClose) +
            0.04 * squash(wider - strongestWider - secondWider)
    }

    private fun squash(mass: Double) = 1.0 - exp(-1.5 * mass.coerceAtLeast(0.0))

    companion object {
        const val MAX_AGE_MS = 56 * DAY_MS
        const val MAX_PENALTY = 0.31
        private const val CLOSE = 0.45
        private const val WIDER = 0.28

        fun item(id: String, title: String?): Model.Item? {
            return narrowItem(Model.item(id, null, title?.take(240), null, null, 0, 0))
        }

        fun narrowItem(raw: Model.Item): Model.Item? {
            val tokens = raw.titleTokens().filterTo(hashSetOf(), InterestLanguage::isContentWord)
            if (tokens.size < 3) return null
            val words = raw.words().filterKeys { term ->
                term in tokens || (' ' in term && term.substringBefore(' ') in tokens &&
                    term.substringAfter(' ') in tokens)
            }
            return Model.Item(raw.id(), "", words, "", "", 0, "", tokens, emptyMap())
        }

        private fun similarity(a: Model.Item, b: Model.Item): Double {
            val shared = a.titleTokens().count { it in b.titleTokens() }
            return if (shared >= 3) Model.similarity(a, b) else 0.0
        }
    }
}
