// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.SemanticFixtures.DAY
import com.jancoo2013.extractorlab.SemanticFixtures.favorite
import com.jancoo2013.extractorlab.SemanticFixtures.interest
import com.jancoo2013.extractorlab.SemanticFixtures.key
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.semantic.*
import org.junit.Assert.*
import org.junit.Test

class SemanticDiscoveryTest {
    private val noRestrictions = SemanticPolicy(listOf("en", "ru"))
    private fun profile(domain: SemanticFixtures.Domain) =
        SemanticLocalProfile().apply { domain.observations().forEach { record(it, "en") } }

    @Test fun learnsWithoutATaxonomyAndProvidesAReasonForIndirectMatches() {
        for (domain in SemanticFixtures.development) {
            val profile = profile(domain)
            val interest = profile.interests(domain.observations().last().occurredAtMs)
                .first { key(it.label) == key(domain.seed) }
            val matcher = SemanticRelevance(profile.evidence)
            fun score(video: PublicVideoText) = checkNotNull(matcher.evaluate(video, interest, noRestrictions, true))
            assertEquals(MatchKind.PHRASE, score(PublicVideoText(domain.variant, language = "en")).evidence?.kind)
            val related = score(PublicVideoText(domain.related, language = "en"))
            assertTrue(related.toString(), related.relevant)
            assertEquals(MatchKind.RELATED, related.evidence?.kind)
            assertTrue(checkNotNull(related.evidence).support >= 2)
            assertTrue(score(PublicVideoText(domain.secondary, language = "en")).relevant)
            val shared = score(PublicVideoText(domain.bridge, language = "en"))
            assertTrue(shared.toString(), shared.relevant)
            assertEquals(MatchKind.SHARED_CONTEXT, shared.evidence?.kind)
            assertFalse(score(PublicVideoText(domain.neighborWrongSense, language = "en")).relevant)
            assertFalse(score(PublicVideoText(domain.unrelated, domain.seed, domain.seed, "en")).relevant)
        }
    }

    @Test fun contextualSenseAndExactTopicStaySeparate() {
        val matcher = SemanticRelevance(SemanticEvidence())
        val bass = interest("bass").copy(canonicalTerms = listOf("bass", "guitar", "fretboard"))
        fun relevant(title: String) = matcher.evaluate(PublicVideoText(title, language = "en"), bass,
            noRestrictions, true)?.relevant == true
        assertTrue(relevant("Bass guitar fretboard"))
        assertFalse(relevant("Bass fishing with trout bait"))
        assertFalse(relevant("Bass"))
    }

    @Test fun confirmedBilingualPairsDedupeButWeakOrConflictingTranslationsDoNot() {
        val domain = SemanticFixtures.evaluation.first()
        val translated = checkNotNull(domain.russian)
        val interests = listOf(interest(domain.seed), interest(translated), interest(domain.related))
        val index = SemanticEvidence()
        index.recordAdmitted(favorite("one", DAY, "${domain.seed} = $translated"))
        index.recordAdmitted(favorite("one", 2 * DAY, "${domain.seed} = $translated"))
        assertEquals(3, groupEquivalentInterests(interests, index).size)
        index.recordAdmitted(favorite("two", 3 * DAY, "$translated = ${domain.seed}"))
        assertEquals(2, groupEquivalentInterests(interests, index).size)
        val translation = SemanticRelevance(index).evaluate(PublicVideoText(translated, language = "ru"),
            interests.first(), noRestrictions, true)
        assertEquals(MatchKind.EQUIVALENT, translation?.evidence?.kind)
        val russianQueries = DynamicQueries(index).generate(interests, SemanticPolicy(listOf("ru-RU")))
        assertEquals(listOf(translated), russianQueries.map { it.text })
        assertEquals(1, DynamicQueries(index).generate(interests, noRestrictions).size)
        index.recordAdmitted(favorite("three", 4 * DAY, "${domain.seed} = морской песок"))
        assertEquals(3, groupEquivalentInterests(interests, index).size)
        assertEquals(null, index.aliases(key(translated)))
    }

    @Test fun distinctRelatedQueriesAndColdStartRespectBudgetAndProvenance() {
        val domain = SemanticFixtures.development.first()
        val profile = profile(domain)
        val generator = DynamicQueries(profile.evidence)
        val anchors = listOf(interest(domain.seed), interest(domain.narrower, domain.seed),
            interest(domain.secondary, emerging = true))
        val unrestricted = generator.generate(anchors, noRestrictions, 100)
        assertTrue(unrestricted.toString(), unrestricted.map { it.purpose }.containsAll(QueryPurpose.entries))
        assertTrue(unrestricted.size in 4..12)
        assertEquals(unrestricted.size, unrestricted.map { key(it.text) }.distinct().size)
        assertEquals(1, unrestricted.count { it.purpose == QueryPurpose.EXPLORATION })
        assertEquals(emptyList<Any>(), generator.generate(emptyList(), noRestrictions))

        val search = "my private identifier"
        for (i in 1..5) {
            profile.record(LocalInterestObservation(LocalInterestObservation.Kind.SEARCH,
                (100 + i) * DAY, "", title = search, localQuery = search))
        }
        assertTrue(generator.generate(listOf(interest(search)), noRestrictions).isEmpty())
        val index = SemanticEvidence()
        index.recordAdmitted(favorite("single", DAY, search), "en")
        assertTrue(DynamicQueries(index).generate(listOf(interest(search)), noRestrictions).isEmpty())
        index.recordAdmitted(favorite("unverified", 2 * DAY, search))
        index.recordAdmitted(favorite("french", 3 * DAY, search), "fr")
        assertTrue(DynamicQueries(index).generate(listOf(interest(search)), noRestrictions).isEmpty())
        assertEquals(0, generator.generate(anchors, noRestrictions, 0).size)
    }

    @Test fun absolutePolicyVetoesApplyBeforeLexicalAndSemanticExpansion() {
        val domain = SemanticFixtures.development.first()
        val profile = profile(domain)
        val scorer = SemanticRelevance(profile.evidence)
        val policy = SemanticPolicy(listOf("en"), listOf(SemanticPreference("required", 100),
            SemanticPreference("excluded", 0), SemanticPreference("ordinary", 75)))
        val exact = PublicVideoText(domain.seed, language = "en")
        val anchor = interest(domain.seed)
        val allowed: (String) -> TopicVerdict = {
            if (it == "excluded") TopicVerdict.OUTSIDE else TopicVerdict.INSIDE
        }
        assertNull(scorer.evaluate(exact, anchor, policy, true))
        assertNull(scorer.evaluate(exact, anchor, policy, false, allowed))
        assertNull(scorer.evaluate(exact.copy(language = null), anchor, policy, true, allowed))
        assertNull(scorer.evaluate(exact, anchor, policy, true) { TopicVerdict.INSIDE })
        assertTrue(checkNotNull(scorer.evaluate(exact, anchor, policy, true, allowed)).relevant)
        val generated = DynamicQueries(profile.evidence).generate(listOf(anchor), policy) { query, id ->
            when {
                id == "excluded" && query.text == domain.related -> TopicVerdict.INSIDE
                id == "excluded" -> TopicVerdict.OUTSIDE
                query.text == domain.seed || query.text == domain.related -> TopicVerdict.INSIDE
                else -> TopicVerdict.UNCERTAIN
            }
        }
        assertEquals(listOf(domain.seed), generated.map { it.text })
        assertThrows(IllegalArgumentException::class.java) {
            SemanticPolicy(emptyList(), listOf(SemanticPreference("one", 100), SemanticPreference("two", 100)))
        }
    }

    @Test fun incrementalReplacementAndEvictionRevokeEvidence() {
        val index = SemanticEvidence()
        index.recordAdmitted(favorite("a", DAY, "tungsten carbide | carbide burr"))
        index.recordAdmitted(favorite("b", 2 * DAY, "carbide burr | tungsten carbide"))
        assertTrue(index.related(key("tungsten carbide")).any { it.key == key("carbide burr") })
        index.recordAdmitted(favorite("a", 3 * DAY, "ceramic coating"))
        assertTrue(index.related(key("tungsten carbide")).isEmpty())
        repeat(400) { i -> index.recordAdmitted(favorite("tail-$i", (4L + i) * DAY, "cutting insert")) }
        assertEquals(384, index.indexedVideos)
        assertEquals(0, index.support(key("tungsten carbide")))
        assertTrue(index.indexedTerms <= 384 * 26)
    }
}
