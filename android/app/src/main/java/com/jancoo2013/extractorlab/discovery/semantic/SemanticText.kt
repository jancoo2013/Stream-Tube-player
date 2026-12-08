// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.semantic

import com.jancoo2013.extractorlab.discovery.InterestLanguage
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation

/** Only extractor-provided, public video metadata belongs in these fields. */
internal data class PublicVideoText(
    val title: String,
    val description: String = "",
    val channel: String = "",
    val language: String? = null,
)

internal enum class SemanticLanguage(val code: String) { RUSSIAN("ru"), ENGLISH("en") }

internal data class SemanticTerm(val key: String, val label: String, val language: SemanticLanguage?) {
    val words: Set<String> = key.split(' ').toSet()
}

internal data class VideoTerms(
    val title: Map<String, SemanticTerm>,
    val description: Map<String, SemanticTerm>,
    val channel: Map<String, SemanticTerm>,
    val translation: Pair<String, String>?,
)

internal object SemanticText {
    private val ru = Regex("[а-яё]", RegexOption.IGNORE_CASE)
    private val en = Regex("[a-z]", RegexOption.IGNORE_CASE)
    private val unsafeQuery = Regex("[@#:/\\\\]|\\p{Nd}|[\\p{Cc}\\p{Cf}]")

    fun terms(text: PublicVideoText): VideoTerms {
        // A full bilingual title with an explicit equivalence separator is a proposed alias.
        // Its support is checked across independently engaged videos by the index.
        val pieces = text.title.take(240).split('=', limit = 3)
        val title = pieces.flatMap { extract(it) }.distinctBy { it.key }
        val alias = if (pieces.size == 2) {
            val left = completePhrase(pieces[0])
            val right = completePhrase(pieces[1])
            if (left != null && right != null && left.language != right.language) {
                if (left.language == SemanticLanguage.ENGLISH) left.key to right.key else right.key to left.key
            } else null
        } else null
        return VideoTerms(
            title.associateBy { it.key },
            extract(text.description.take(320)).take(12).associateBy { it.key },
            extract(text.channel.take(120)).take(6).associateBy { it.key },
            alias,
        )
    }

    fun extract(text: String): List<SemanticTerm> = features(text).map { term(it.key, it.label) }

    fun querySafe(term: SemanticTerm): Boolean =
        term.language != null && term.label.length in 4..64 && !unsafeQuery.containsMatchIn(term.label)

    private fun completePhrase(text: String): SemanticTerm? {
        val features = features(text)
        val words = features.count { ' ' !in it.key }
        val feature = features.singleOrNull {
            it.standalone && words in 2..4 && it.key.count { char -> char == ' ' } + 1 == words
        } ?: return null
        return term(feature.key, feature.label).takeIf { querySafe(it) }
    }

    private fun features(text: String) = InterestLanguage.extract(
        LocalInterestObservation(LocalInterestObservation.Kind.FAVORITE, 0, "", title = text),
    ).features

    private fun term(key: String, label: String) = SemanticTerm(key, label, when {
        ru.containsMatchIn(key) && !en.containsMatchIn(key) -> SemanticLanguage.RUSSIAN
        en.containsMatchIn(key) && !ru.containsMatchIn(key) -> SemanticLanguage.ENGLISH
        else -> null
    })
}
