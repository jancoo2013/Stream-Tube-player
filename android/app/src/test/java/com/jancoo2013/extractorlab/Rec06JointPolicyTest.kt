// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import org.junit.Assert.*
import org.junit.Test

/** Tests the actual standalone boundaries together; does not activate production callers. */
class Rec06JointPolicyTest {
    private val now = 100L * RecommendationModel.DAY
    private val profile = RecommendationModel.Profile(emptyList(), now)
    private val topics = listOf(
        ManualTopic("science", "Science", 100),
        ManualTopic("cooking", "Cooking", 0),
        ManualTopic("music", "Music", 0)
    )
    private val learning = LearningPolicy(true, true, .20, 8, listOf("en", "ru"), manualTopics = topics)
    private val preferences = topics.map { SemanticPreference(it.id, it.weight) }
    private val settings = RankingSettings(true, 1.0, 40, 20)
    private fun candidate(id: String = "v", channel: String = "channel", title: String = "Quantum physics lecture") =
        RankingCandidate(RecommendationModel.Candidate(
            RecommendationModel.item(id, channel, title, "", "en", 600, now), true, false, false),
            "metadata-1", RankingSignals(semantic = 1.0, graph = 1.0, novelVideo = true, novelChannel = true))

    @Test fun preflightAndRankingAgreeForEveryAbsoluteVerdictCombination() {
        val c = candidate()
        for (science in TopicVerdict.entries) for (cooking in TopicVerdict.entries)
            for (music in TopicVerdict.entries) for (language in listOf("en", "ru", "fr", null))
                for (blocked in listOf(false, true)) for (hidden in listOf(false, true)) {
                    val verdicts = mapOf("science" to science, "cooking" to cooking, "music" to music)
                    val block = if (blocked) setOf(c.channel) else emptySet()
                    val hide = if (hidden) setOf(c.id) else emptySet()
                    val s = Rec06AdmissionSnapshot.capture(learning, 1, block, hide)
                    val admitted = Rec06Admission(s).candidateAllowed(s, c.candidate.item(), language) {
                        verdicts[it] ?: TopicVerdict.UNCERTAIN
                    }
                    val p = RankingPolicySnapshot(1, 1, learning.languages, preferences, block, hide,
                        mapOf(c.id to RankingFacts(c.metadataRevision, c.channel, language, admitted, verdicts)))
                    val rows = AdaptiveRanking.emit(AdaptiveRanking.rank(listOf(c), profile, p, settings, now), p, now)
                    val expected = science == TopicVerdict.INSIDE && cooking == TopicVerdict.OUTSIDE &&
                        music == TopicVerdict.OUTSIDE && language in listOf("en", "ru") && !blocked && !hidden
                    assertEquals(expected, admitted)
                    assertEquals(expected, rows.isNotEmpty())
                }
    }

    @Test fun staleRankingCannotBeRevivedByRestoringSameSettings() {
        val c = candidate()
        val verdicts = mapOf("science" to TopicVerdict.INSIDE, "cooking" to TopicVerdict.OUTSIDE, "music" to TopicVerdict.OUTSIDE)
        val facts = mapOf(c.id to RankingFacts(c.metadataRevision, c.channel, "en", true, verdicts))
        fun snap(revision: Long, hidden: Set<String> = emptySet()) =
            RankingPolicySnapshot(1, revision, learning.languages, preferences, emptySet(), hidden, facts)
        val initial = snap(1)
        val batch = AdaptiveRanking.rank(listOf(c), profile, initial, settings, now)
        assertEquals(1, AdaptiveRanking.emit(batch, initial, now).size)
        assertTrue(AdaptiveRanking.emit(batch, snap(2, setOf(c.id)), now).isEmpty())
        assertTrue(AdaptiveRanking.emit(batch, snap(3), now).isEmpty())
    }

    @Test fun oldManualVetoCannotBeOverriddenByMaximumRankingSignals() {
        val c = candidate(title = "Quantum physics cooking recipes")
        val verdicts = mapOf("science" to TopicVerdict.INSIDE, "cooking" to TopicVerdict.OUTSIDE, "music" to TopicVerdict.OUTSIDE)
        val s = Rec06AdmissionSnapshot.capture(learning, 1)
        val admitted = Rec06Admission(s).candidateAllowed(s, c.candidate.item(), "en") {
            verdicts[it] ?: TopicVerdict.UNCERTAIN
        }
        assertFalse(admitted)
        val p = RankingPolicySnapshot(1, 1, learning.languages, preferences, emptySet(), emptySet(),
            mapOf(c.id to RankingFacts(c.metadataRevision, c.channel, "en", admitted, verdicts)))
        assertTrue(AdaptiveRanking.emit(AdaptiveRanking.rank(listOf(c), profile, p, settings, now), p, now).isEmpty())
    }
}
