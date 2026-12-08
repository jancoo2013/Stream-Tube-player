// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.semantic

import java.util.Locale

internal enum class TopicVerdict { INSIDE, OUTSIDE, UNCERTAIN }

internal data class SemanticPreference(val id: String, val weight: Int)

/** The caller's independent manual classifier is the only source of absolute eligibility evidence. */
internal class SemanticPolicy(
    languages: List<String>,
    preferences: List<SemanticPreference> = emptyList(),
) {
    private val allowedLanguages = languages.map(::semanticLanguageCode).toSet()
    private val preferences = preferences.toList()
    private val excluded = preferences.filter { it.weight == 0 }
    private val exclusive = preferences.singleOrNull { it.weight == 100 }

    init {
        require(preferences.all { it.id.isNotBlank() && it.weight in 0..100 })
        require(preferences.map { it.id }.distinct().size == preferences.size)
        require(preferences.count { it.weight == 100 } <= 1)
    }

    fun languageAllowed(language: String?): Boolean =
        allowedLanguages.isEmpty() || (language != null && semanticLanguageCode(language) in allowedLanguages)

    fun permits(verdict: (String) -> TopicVerdict): Boolean =
        excluded.all { verdict(it.id) == TopicVerdict.OUTSIDE } &&
            (exclusive == null || verdict(exclusive.id) == TopicVerdict.INSIDE)

    fun adjustment(verdict: (String) -> TopicVerdict): Double {
        val weights = preferences.asSequence().filter {
            it.weight in 1..99 && it.weight != 50 && verdict(it.id) == TopicVerdict.INSIDE
        }.map { (it.weight - 50) / 200.0 }.toList()
        return maxOf(0.0, weights.maxOrNull() ?: 0.0) + minOf(0.0, weights.minOrNull() ?: 0.0)
    }

}

internal fun semanticLanguageCode(value: String): String =
    value.trim().substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
