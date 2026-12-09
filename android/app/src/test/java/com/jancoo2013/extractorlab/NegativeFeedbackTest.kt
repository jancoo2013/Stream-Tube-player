// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import org.junit.Assert.*
import org.junit.Test

class NegativeFeedbackTest {
    private val now = 100 * DAY_MS
    private val title = "Quantum resonance interference experiments"
    private val wider = "Resonance quantum interference laboratory spectroscopy"
    private fun rejection(id: Int) = SemanticRejection(NegativeFeedback.item(id.toString(), title)!!, now)
    private fun score(n: Int, at: Long = now, positive: List<Model.Evidence> = emptyList()) =
        NegativeFeedback((1..n).map(::rejection), positive, at)

    @Test fun narrowAndWiderEffectsRequireIndependentEvidenceAndStayBounded() {
        val one = score(1).penalty(title)
        val two = score(2).penalty(title)
        val three = score(3).penalty(title)
        val saturated = score(96).penalty(title)
        assertTrue(one > 0 && two > one && three > two)
        assertTrue(three - two < two - one)
        assertTrue(saturated >= three && saturated <= NegativeFeedback.MAX_PENALTY)
        assertEquals(0.0, score(1).penalty(wider), 1e-12)
        assertEquals(0.0, score(2).penalty(wider), 1e-12)
        assertTrue(score(3).penalty(wider) > 0.0)
        assertEquals(0.0, score(96).penalty("Quantum gravity black holes documentary"), 0.0)
        assertNull(NegativeFeedback.item("missing", null))
        assertNull(NegativeFeedback.item("sparse", "Episode 17"))
        assertNull(NegativeFeedback.item("filler", "Ultimate Complete Beginner Guide"))
        println("REC14A penalty single=%.4f twice=%.4f three=%.4f saturated=%.4f".format(one, two, three, saturated))
    }

    @Test fun evidenceDecaysAndOnlySubsequentMeaningfulViewingRestoresScore() {
        val nowScore = score(1).penalty(title)
        val minutes = score(1, now + 8 * 60_000).penalty(title)
        val hours = score(1, now + 4 * 3_600_000).penalty(title)
        val day = score(1, now + DAY_MS).penalty(title)
        val persistent = score(3, now + DAY_MS).penalty(title)
        val week = score(3, now + 7 * DAY_MS).penalty(title)
        assertTrue(nowScore > minutes && minutes > hours && hours > day)
        assertTrue(persistent > day && persistent > week && week > 0.0)
        val watch = Model.Evidence(NegativeFeedback.item("watch", title)!!, .8, now + 1)
        val after = now + 2
        val baseline = score(1, after).penalty(title)
        val first = score(1, after, listOf(watch)).penalty(title)
        val second = score(1, after, listOf(watch, Model.Evidence(watch.item(), .8, after))).penalty(title)
        assertTrue(baseline > first && first > second && second > 0)
        assertEquals(baseline, score(1, after, listOf(Model.Evidence(watch.item(), .8, now - 1))).penalty(title), 0.0)
        println("REC14A decay now=%.4f at8m=%.4f at4h=%.4f at1d=%.4f threeAt1d=%.4f threeAt7d=%.4f recovery1=%.4f recovery2=%.4f"
            .format(nowScore, minutes, hours, day, persistent, week, first, second))
    }

    @Test fun identicalRankingFixtureMeasuresExposureAndPreservesUnrelatedScores() {
        val titles = (1..60).associate { n ->
            val name = if (n % 2 == 1 && n <= 48) title else "Sourdough bread baking tutorial"
            n.toString().padStart(11, '0') to name
        }
        val cluster = titles.filterValues { it == title }.keys
        val repeatIds = titles.keys.toList().takeLast(4).toSet()
        val facts = titles.keys.associateWith { RankingFacts("revision", it, "en", true) }
        val policy = RankingPolicySnapshot(0, 0, emptyList(), emptyList(), emptySet(), emptySet(), facts)
        val profile = Model.Profile(emptyList(), now)
        val feedback = score(1)
        fun rank(active: Boolean, limit: Int, mixedTopics: Boolean = false): List<RankedVideo> {
            val candidates = titles.map { (id, name) ->
                RankingCandidate(Model.Candidate(Model.item(id, id, name, null, "en", 30, now), false, id in repeatIds, false),
                    "revision", RankingSignals(rejectionPenalty = if (active) feedback.penalty(name) else 0.0))
            }
            val topicByVideo = if (!mixedTopics) emptyMap() else titles.mapValues { (id, _) ->
                if (id in cluster) "science" else "cooking"
            }
            val schedule = Model.TopicSchedule(if (mixedTopics) mapOf("science" to 80.0, "cooking" to 15.0)
                else emptyMap(), 14L)
            return AdaptiveRanking.emit(AdaptiveRanking.rank(candidates, profile, policy, RankingSettings(true, 0.0, 0, limit), now,
                topicByVideo = topicByVideo, topicSchedule = schedule, repeatIds = repeatIds, home = Model.HomeRankContext(emptyList(), 0, 0)), policy, now)
        }
        val before = rank(false, 20)
        val after = rank(true, 20)
        val beforeCluster = before.count { it.candidate.id in cluster }
        val afterCluster = after.count { it.candidate.id in cluster }
        assertTrue(beforeCluster > afterCluster)
        assertEquals(20, after.size)
        assertEquals(1, after.count { it.candidate.id in repeatIds })
        val mixedAfter = rank(true, 20, mixedTopics = true)
        assertTrue(mixedAfter.any { it.candidate.id !in cluster })
        assertTrue(mixedAfter.any { it.candidate.id in cluster })
        assertEquals(1, mixedAfter.count { it.candidate.id in repeatIds })
        assertEquals(rank(false, 20, mixedTopics = true).count { it.candidate.id in cluster },
            mixedAfter.count { it.candidate.id in cluster })
        val allBefore = rank(false, 60).associateBy { it.candidate.id }
        val unrelated = rank(true, 60).filter { it.candidate.id !in cluster }
        unrelated.forEach { assertEquals(allBefore.getValue(it.candidate.id).score, it.score, 0.0) }
        println("REC14A exposure top20 rejectedCluster=$beforeCluster->$afterCluster unrelated=${20-beforeCluster}->${20-afterCluster}; unrelated scores unchanged=${unrelated.size}")

        repeat(25) { rank(false, 20); rank(true, 20) }
        val baseline = LongArray(100)
        val learned = LongArray(100)
        for (i in baseline.indices) {
            baseline[i] = kotlin.system.measureNanoTime { rank(false, 20) }
            learned[i] = kotlin.system.measureNanoTime { rank(true, 20) }
        }
        println("REC14A host ranking 60 candidates median ms %.3f -> %.3f"
            .format(baseline.sorted()[50] / 1e6, learned.sorted()[50] / 1e6))
    }
}
