// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import org.junit.Assert.*
import org.junit.Test

internal class AdaptiveRankingTest {
    private val now = 100L * RecommendationModel.DAY
    private val profile = RecommendationModel.Profile(emptyList(), now)
    private val settings = RankingSettings(true, 0.5, 20, 20)
    private fun candidate(id: String, channel: String = "ch$id", title: String = "distinct title $id",
                          s: RankingSignals = RankingSignals(semantic = 0.7)) =
        RankingCandidate(RecommendationModel.Candidate(
            RecommendationModel.item(id, channel, title, "", "en", 600, now), false, false, false),
            "v1", s, "topic", "sub$id", "public")

    private fun policy(pool: List<RankingCandidate>, prefs: List<SemanticPreference> = emptyList(),
                       verdicts: Map<String, TopicVerdict> = emptyMap(),
                       hidden: Set<String> = emptySet(), blocked: Set<String> = emptySet(),
                       language: String? = "en", allowed: Boolean = true) =
        RankingPolicySnapshot(1, 1, listOf("en"), prefs, blocked, hidden,
            pool.associate { it.id to RankingFacts(it.metadataRevision, it.channel, language, allowed, verdicts) })

    private fun rank(pool: List<RankingCandidate>, p: RankingPolicySnapshot,
                     s: RankingSettings = settings) =
        AdaptiveRanking.emit(AdaptiveRanking.rank(pool, profile, p, s, now), p, now)

    @Test fun absolutePolicyExhaustiveMatrix() {
        val c = candidate("video")
        val prefs = listOf(SemanticPreference("exclusive", 100), SemanticPreference("excluded", 0))
        for (included in TopicVerdict.values()) for (excluded in TopicVerdict.values())
            for (language in listOf("en", "ru", null)) for (blocked in listOf(false, true))
                for (hidden in listOf(false, true)) for (allowed in listOf(false, true))
                    for (explore in listOf(0.0, 1.0)) {
                        val p = policy(listOf(c), prefs, mapOf("exclusive" to included, "excluded" to excluded),
                            if (hidden) setOf(c.id) else emptySet(), if (blocked) setOf(c.channel) else emptySet(),
                            language, allowed)
                        val expected = included == TopicVerdict.INSIDE && excluded == TopicVerdict.OUTSIDE &&
                            language == "en" && !blocked && !hidden && allowed
                        val result = AdaptiveRanking.rank(listOf(c), profile, p, settings.copy(exploration = explore), now)
                        assertEquals(expected, AdaptiveRanking.emit(result, p, now).isNotEmpty())
                    }
    }

    @Test fun unknownAndConflictingEvidenceFailsClosed() {
        val c = candidate("v")
        val p = policy(listOf(c), listOf(SemanticPreference("zero", 0)))
        assertTrue(rank(listOf(c), p).isEmpty())
        val open = policy(listOf(c))
        assertTrue(rank(listOf(c.copy(metadataRevision = "old")), open).isEmpty())
        assertTrue(rank(listOf(c, c.copy(metadataRevision = "old")), open).isEmpty())
        assertEquals(1, rank(listOf(c, c), open).size)
        assertTrue(rank(listOf(c), policy(emptyList())).isEmpty())
    }

    @Test fun multipleExclusiveRejected() {
        try {
            policy(emptyList(), listOf(SemanticPreference("a", 100), SemanticPreference("b", 100)))
            fail("multiple exclusive preferences")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun staleBatchCannotBeEmitted() {
        val c = candidate("v")
        val p = policy(listOf(c))
        val batch = AdaptiveRanking.rank(listOf(c), profile, p, settings, now)
        assertEquals(1, AdaptiveRanking.emit(batch, p, now).size)
        assertTrue(AdaptiveRanking.emit(batch, policy(listOf(c)), now).isEmpty())
        assertTrue(AdaptiveRanking.emit(batch, p, now - 1).isEmpty())
        assertTrue(AdaptiveRanking.emit(batch, p, now + AdaptiveRanking.MAX_AGE_MS + 1).isEmpty())
    }

    @Test fun correlatedSignalsDoNotStackAndNaNIsSafe() {
        val a = candidate("a", s = RankingSignals(semantic = 0.8))
        val b = candidate("b", s = RankingSignals(semantic = 0.8, graph = 0.8, emerging = 0.8, established = 0.8, imported = 0.8))
        val c = candidate("c", s = RankingSignals(semantic = Double.NaN, graph = Double.POSITIVE_INFINITY))
        val pool = listOf(a,b,c)
        val rows = rank(pool, policy(pool)).associateBy { it.candidate.id }
        assertEquals(rows.getValue("a").score, rows.getValue("b").score, 1e-12)
        assertTrue(rows.getValue("c").score.isFinite())
    }

    @Test fun coldStartDoesNotInventInterestAndSubscriptionStillHelps() {
        val a = candidate("a", s = RankingSignals(novelChannel = true))
        val b = candidate("b", s = RankingSignals()).let { it.copy(candidate = RecommendationModel.Candidate(it.candidate.item(), true, false, false)) }
        val pool = listOf(a,b)
        val rows = rank(pool, policy(pool), settings.copy(meaningfulSubjects = 0))
        assertEquals("b", rows.first().candidate.id)
        assertTrue(rows.all { it.contributions["interest"] == 0.0 && it.contributions["novelty"] == 0.0 })
    }

    @Test fun deterministicDiversityAndConservativeDuplicates() {
        val a = candidate("a", "same", "one two three four five six")
        val b = candidate("b", "same", "one two three four five six")
        val c = candidate("c", "same", "one two three four five different")
        val d = candidate("d", "other", "one two three four five six")
        val pool = listOf(a,b,c,d)
        val p = policy(pool)
        val one = rank(pool, p)
        assertEquals(one, rank(pool.reversed(), p))
        assertEquals(listOf("a", "d", "c"), one.map { it.candidate.id })
        assertFalse(AdaptiveRanking.nearDuplicate(a, c))
        assertFalse(AdaptiveRanking.nearDuplicate(a, d))
    }

    @Test fun explicitManualPreferenceAndRepeatedExposureAffectOrdering() {
        val a = candidate("a", s = RankingSignals(semantic = 0.7, exposures = 4))
        val b = candidate("b")
        val pool = listOf(a,b)
        assertEquals("b", rank(pool, policy(pool)).first().candidate.id)
        val p = RankingPolicySnapshot(1,1,listOf("en"),listOf(SemanticPreference("ordinary", 95)),
            emptySet(),emptySet(), mapOf(a.id to RankingFacts("v1",a.channel,"en",true,mapOf("ordinary" to TopicVerdict.INSIDE)),
                b.id to RankingFacts("v1",b.channel,"en",true,mapOf("ordinary" to TopicVerdict.OUTSIDE))))
        val rows = rank(pool.map { it.copy(signals = it.signals.copy(exposures = 0)) },p)
        assertEquals("a", rows.first().candidate.id)
    }

    @Test fun onlyCompletedDistinctFeedbackLearns() {
        val guard = RankingFeedbackGuard()
        val watch = RankingFeedback(RankingFeedbackKind.WATCH, 60_000, 55_000, 60_000, naturalCompletion = true)
        assertNull(guard.apply(1,"session",false,0.3,watch))
        assertNull(guard.apply(2,"seek",true,0.3,watch.copy(coveredMs = 100)))
        assertNull(guard.apply(3,"impression",true,0.3,RankingFeedback(RankingFeedbackKind.IMPRESSION)))
        assertNull(guard.apply(4,"no-view",true,0.3,RankingFeedback(RankingFeedbackKind.NO_OPPORTUNITY)))
        val learned = guard.apply(5,"session",true,0.0,watch)!!
        assertTrue(learned > 0 && learned < 0.12)
        assertNull(guard.apply(6,"session",true,learned,watch))
        assertNull(guard.apply(4,"old",true,learned,watch))
        assertTrue(RankingAdaptation.update(learned, RankingFeedback(RankingFeedbackKind.REJECTION))!! < learned)
    }

    @Test fun precomputedVetoesMatchDirectPolicyAndKeepSnapshotIsolated() {
        val prefs = listOf(SemanticPreference("exclusive",100),SemanticPreference("excluded",0),
            SemanticPreference("ordinary",80))
        val direct = com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy(listOf("en","ru"),prefs)
        val hidden = mutableSetOf("id-2")
        val blocked = mutableSetOf("ch-3")
        val facts = linkedMapOf<String,RankingFacts>()
        val pool = (0 until 1200).map { i ->
            val c = candidate("id-$i", if (i%11==0) "" else "ch-"+i%20,
                "The distinct subject $i",RankingSignals(semantic=(i%10)/10.0))
            val verdicts = mutableMapOf("exclusive" to TopicVerdict.entries[i%3],
                "excluded" to TopicVerdict.entries[(i/3)%3],
                "ordinary" to TopicVerdict.INSIDE)
            facts[c.id] = RankingFacts(if(i%17==0) "old" else c.metadataRevision,
                if(i%19==0) "different" else c.channel,
                listOf("en","ru","fr",null)[(i/7)%4],i%13!=0,verdicts)
            c
        }
        fun expected(c: RankingCandidate): Boolean {
            val f = facts[c.id] ?: return false
            return c.id.isNotBlank() && c.metadataRevision.isNotBlank() &&
                c.metadataRevision==f.metadataRevision && c.channel==f.channel.orEmpty() &&
                c.id !in hidden && f.channel !in blocked &&
                !(blocked.isNotEmpty() && f.channel.isNullOrBlank()) &&
                f.productionAllowed && direct.languageAllowed(f.language) &&
                direct.permits { f.verdicts[it] ?: TopicVerdict.UNCERTAIN }
        }
        val snapshot = RankingPolicySnapshot(1,1,listOf("en","ru"),prefs,blocked,hidden,facts)
        val admitted = pool.filter(::expected)
        assertTrue(admitted.isNotEmpty())
        for(c in pool) assertEquals(c.id,expected(c),snapshot.eligible(c)!=null)
        val settings = RankingSettings(true,.5,20,60)
        val reference = rank(admitted,snapshot,settings)
        assertEquals(reference,rank(pool,snapshot,settings))
        val admittedIds = admitted.map { it.id }.toSet()
        for(f in facts.values) (f.verdicts as MutableMap<String,TopicVerdict>).clear()
        facts.clear()
        hidden.clear()
        blocked.clear()
        assertEquals(admittedIds,pool.filter { snapshot.eligible(it)!=null }.map { it.id }.toSet())
        val first = admitted.first()
        assertNull(snapshot.eligible(first.copy(metadataRevision="other")))
        val wrongChannel = candidate(first.id,"unrelated-channel")
        assertNull(snapshot.eligible(wrongChannel))
        assertEquals(reference,rank(pool,snapshot,settings))
        assertEquals(0.8 * ((80-50)/200.0),reference.first().contributions.getValue("manual"),1e-12)
    }

    @Test fun maximumPoolAndOutputAreBounded() {
        val pool = (0 until 1200).map { candidate("id-$it", "ch-"+it%80) }
        val p = policy(pool)
        val rows = rank(pool, p, settings.copy(limit = 60))
        assertEquals(60, rows.size)
        assertEquals(60, rows.map { it.candidate.id }.distinct().size)
    }
}
