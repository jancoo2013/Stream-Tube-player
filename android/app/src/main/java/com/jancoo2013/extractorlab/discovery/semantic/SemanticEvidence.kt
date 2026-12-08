// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.semantic

import com.jancoo2013.extractorlab.discovery.InterestDiscovery
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.interestHash
import kotlin.math.sqrt

internal data class ConceptRelation(val key: String, val support: Int, val strength: Double)

/** Incremental index on the same serialized worker as REC-03A. Reset both on policy invalidation. */
internal class SemanticEvidence {
    private data class Document(
        val terms: Map<String, SemanticTerm>,
        val foreground: Set<String>,
        val translation: Pair<String, String>?,
        val language: String?,
    )

    private val documents = LinkedHashMap<Long, Document>()
    private val postings = HashMap<String, MutableSet<Long>>()
    private val translations = HashMap<String, MutableMap<String, Int>>()
    private val relatedCache = HashMap<String, List<ConceptRelation>>()

    /** Ingest admitted live video engagement only. Search and channel rows cannot enter this index. */
    fun recordAdmitted(observation: LocalInterestObservation, publicLanguage: String? = null) {
        if (observation.kind == LocalInterestObservation.Kind.SEARCH ||
            observation.kind == LocalInterestObservation.Kind.SUBSCRIBE ||
            observation.subjectKey.isBlank()
        ) return
        val subject = interestHash("public-video:" + observation.subjectKey.take(192))
        val previous = documents[subject]
        val text = SemanticText.terms(PublicVideoText(
            observation.title, observation.description, observation.channelMetadata,
        ))
        // Prioritize title phrases and whole-word contextual evidence before secondary fields.
        val foreground = text.title.values.take(12) +
            text.title.values.filter { it.words.size == 1 }.take(8)
        if (foreground.isEmpty()) return
        val terms = (foreground + text.description.values.take(3) + text.channel.values.take(3))
            .distinctBy { it.key }.associateBy { it.key }
        val doc = Document(terms, foreground.mapTo(HashSet()) { it.key }, text.translation,
            publicLanguage?.let(::semanticLanguageCode)?.takeIf { it == "en" || it == "ru" })
        if (doc == previous) {
            // Engagement renews recency without increasing independent support.
            documents.remove(subject)
            documents[subject] = doc
            return
        }
        relatedCache.clear()
        if (previous != null) remove(subject, previous)
        if (documents.size == CAPACITY) {
            val eldest = documents.entries.first()
            remove(eldest.key, eldest.value)
        }
        documents[subject] = doc
        change(doc, subject, 1)
    }

    fun aliases(key: String): String? {
        val partners = translations[key] ?: return null
        // Even an unconfirmed contradictory pairing leaves equivalence unresolved.
        val (other, votes) = partners.entries.singleOrNull() ?: return null
        if (translations[other]?.keys?.singleOrNull() != key) return null
        return other.takeIf {
            votes >= 2 && votes * 2 >= maxOf(support(key), support(other))
        }
    }

    fun publicPhrase(key: String): SemanticTerm? {
        val subjects = postings[key] ?: return null
        if (subjects.size < 2) return null
        val alias = aliases(key)
        val usable = subjects.mapNotNull { id ->
            val doc = documents.getValue(id)
            val term = doc.terms.getValue(key)
            val translated = alias != null && (doc.translation == (key to alias) || doc.translation == (alias to key))
            term.takeIf { SemanticText.querySafe(it) && (translated || it.language?.code == doc.language) }
        }
        // Require the same observed wording on distinct videos as well as normalized support.
        return usable.groupBy { it.label }.values.filter { it.size >= 2 }
            .maxWithOrNull(compareBy<List<SemanticTerm>> { it.size }.thenBy { it.first().label })
            ?.first()
    }

    fun support(key: String): Int = postings[key]?.size ?: 0

    fun related(key: String): List<ConceptRelation> {
        if (support(key) < 2) return emptyList()
        return relatedCache.getOrPut(key) {
            val source = postings.getValue(key)
            val counts = HashMap<String, Int>()
            val words = key.split(' ').toSet()
            val alias = aliases(key)
            for (id in source) {
                val document = documents.getValue(id)
                val language = document.terms.getValue(key).language
                for ((other, term) in document.terms) {
                    if (language != term.language) continue
                    if (other == key || alias == other || words.containsAll(term.words) || term.words.containsAll(words)) continue
                    if (key !in document.foreground && other !in document.foreground) continue
                    counts[other] = (counts[other] ?: 0) + 1
                }
            }
            counts.asSequence().filter { it.value >= 2 }.map { (other, count) ->
                val targetSupport = support(other)
                val geometric = count / sqrt(source.size.toDouble() * targetSupport)
                // A narrow concept can reliably point into a broader one even if the inverse is rare.
                val narrowToBroad = count.toDouble() / minOf(source.size, targetSupport)
                ConceptRelation(other, count, maxOf(geometric, 0.90 * narrowToBroad))
            }.filter { it.strength >= 0.29 }
                .sortedWith(compareByDescending<ConceptRelation> { it.strength }
                    .thenByDescending { it.support }.thenByDescending { ' ' in it.key }.thenBy { it.key })
                .take(NEIGHBORS).toList()
        }
    }

    val indexedVideos: Int get() = documents.size
    val indexedTerms: Int get() = postings.size

    private fun remove(subject: Long, doc: Document) {
        change(doc, subject, -1)
        documents.remove(subject)
    }

    private fun change(doc: Document, subject: Long, delta: Int) {
        for (key in doc.terms.keys) {
            val ids = postings.getOrPut(key) { LinkedHashSet() }
            if (delta > 0) ids.add(subject) else ids.remove(subject)
            if (ids.isEmpty()) postings.remove(key)
        }
        doc.translation?.let { (left, right) ->
            changeTranslation(left, right, delta)
            changeTranslation(right, left, delta)
        }
    }

    private fun changeTranslation(key: String, other: String, delta: Int) {
        val partners = translations.getOrPut(key) { HashMap() }
        val count = (partners[other] ?: 0) + delta
        if (count == 0) partners.remove(other) else partners[other] = count
        if (partners.isEmpty()) translations.remove(key)
    }

    private companion object {
        const val CAPACITY = 384
        const val NEIGHBORS = 18
    }
}

/** Convenience adapter using the existing engagement and event admission logic exactly once. */
internal class SemanticLocalProfile {
    private val discovery = InterestDiscovery()
    val evidence = SemanticEvidence()

    fun record(observation: LocalInterestObservation, publicLanguage: String? = null): Boolean {
        if (!discovery.record(observation)) return false
        evidence.recordAdmitted(observation, publicLanguage)
        return true
    }

    fun interests(nowMs: Long) = discovery.snapshot(nowMs)
}
