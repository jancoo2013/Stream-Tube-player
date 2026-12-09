// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import com.jancoo2013.extractorlab.RecommendationModel.ViewingLevel
import org.junit.Assert.*
import org.junit.Test

class SessionPreferencesTest {
    private val now = 1_000_000L
    private val physics = hit(1, 'a', "Quantum physics resonance experiments")
    private val sameChannel = hit(2, 'a', "Laboratory demonstrations")
    private val similar = hit(3, 'b', "Quantum physics resonance tutorial")
    private val cooking = hit(4, 'c', "Bread baking recipes")

    private fun hit(id: Int, channel: Char, title: String) = LabProvider.Hit(
        id.toString().padStart(11, '0'), title, "Studio", null, 30, -1, null, "UC" + channel.toString().repeat(22), now
    )

    private fun item(hit: LabProvider.Hit): Model.Item =
        Model.item(hit.id(), hit.channelId(), hit.title(), null, "en", hit.duration(), now)

    private fun watch(key: String = "visit", duration: Long = 30_000, active: Long = 12_000,
                      covered: Long = active, foreground: Boolean = true, visitKey: String = key) = ViewingSummary(
        key, 0, active, active, covered, if (foreground) 0 else active, 0, 0, 0, false, duration, visitKey,
        if (foreground) active else 0, if (foreground) covered else 0
    )

    private fun evidence(state: SessionPreferences, at: Long = now) = state.evidence(at) { hit, _ -> item(hit) }

    private fun bonus(state: SessionPreferences, hit: LabProvider.Hit, at: Long = now): Double {
        val candidate = Model.Candidate(item(hit), false, false, false)
        return SessionPreferences.bonuses(listOf(candidate), evidence(state, at), 7L)[hit.id()] ?: 0.0
    }

    @Test fun coverageThresholdsAndStrengthAreMonotonicOnBothVideoLengths() {
        val neutral = ViewingLevel.NEUTRAL
        val weak = ViewingLevel.WEAK
        val moderate = ViewingLevel.MODERATE
        val strong = ViewingLevel.STRONG
        val veryStrong = ViewingLevel.VERY_STRONG
        for ((duration, minimum) in listOf(30_000L to 7_500L, 600_000L to 12_000L)) {
            fun signal(covered: Long) = Model.viewingSignal(covered, covered, duration)
            val samples = listOf(
                minimum - 1 to neutral, minimum to weak,
                duration / 3 - 1 to weak, duration / 3 to moderate,
                duration / 2 - 1 to moderate, duration / 2 to strong,
                duration * 4 / 5 - 1 to strong, duration * 4 / 5 to veryStrong,
                duration to veryStrong
            )
            assertEquals(samples.map { it.second }, samples.map { signal(it.first).level() })
            assertTrue(samples.map { signal(it.first).strength() }.zipWithNext().all { (a, b) -> a < b })
            for (boundary in listOf(duration / 2, duration * 4 / 5)) {
                assertEquals(signal(boundary - 1).strength(), signal(boundary).strength(), .001)
            }
            assertEquals(0.0, Model.watchStrength(minimum, minimum, duration, false), 0.0)
            val first = Model.watchStrength(duration, duration, duration, false)
            val repeat = Model.watchStrength(duration, duration, duration, true)
            assertEquals(.60 * first, repeat, 1e-9)
        }
        assertEquals(weak, Model.viewingSignal(5_000, 5_000, 18_000).level())
        assertEquals(weak, Model.viewingSignal(8_000, 8_000, 60_000).level())
        assertEquals(weak, Model.viewingSignal(10_000, 10_000, 60_001).level())
        assertEquals(weak, Model.viewingSignal(20_000, 20_000, 1_200_000).level())
        assertEquals(neutral, Model.viewingSignal(4_999, 24_000, 30_000).level())
        assertEquals(neutral, Model.viewingSignal(9_999, 300_000, 600_000).level())
        assertEquals(neutral, Model.viewingSignal(30_000, 30_000, -1).level())
        assertEquals(neutral, Model.viewingSignal(4_999, 4_999, 4_999).level())
        assertEquals(veryStrong, Model.viewingSignal(5_000, 5_000, 5_000).level())
        assertNull(RankingAdaptation.update(.5, RankingFeedback(RankingFeedbackKind.WATCH, 8_000, 8_000, 30_000)))
    }

    @Test fun weakViewsOnlyReinforceTopicsWithFasterDecayAndBoundedRepetition() {
        val state = SessionPreferences()
        assertEquals(false, state.record(physics, watch(active = 8_000), now))
        val weak = evidence(state).weakTopics.single().strength()
        assertTrue(evidence(state).topics.isEmpty())
        assertTrue(evidence(state).channelWeights.isEmpty())
        assertEquals(0.0, bonus(state, sameChannel), 0.0)
        assertTrue(bonus(state, similar) in 0.00001..0.017)
        repeat(20) { assertEquals(false, state.record(physics, watch("weak$it", active = 8_000), now)) }
        assertEquals(weak, evidence(state).weakTopics.single().strength(), 0.0)
        assertEquals(weak * .5, evidence(state, now + 60_000).weakTopics.single().strength(), 1e-9)
        assertTrue(evidence(state, now + 5 * 60_000).weakTopics.isEmpty())
        repeat(15) {
            state.record(hit(100 + it, 'b', physics.title()), watch("related$it", active = 8_000), now)
        }
        assertTrue(bonus(state, similar) in 0.00001..0.017)
        assertEquals(true, state.record(physics, watch("related14"), now))
        assertNull(state.record(physics, watch("related14"), now + 1))
        val meaningful = evidence(state).topics.single().strength()
        assertTrue(evidence(state, now + 60_000).topics.single().strength() > .5 * meaningful)
    }

    @Test fun unexplainedPositionJumpsAndBufferingProduceNoViewingEvidence() {
        val meter = ViewingMeter()
        meter.running = true
        meter.sample(2_000, 20_000)
        meter.sample(7_000, 20_000)
        meter.running = false // Paused or a failed playback with no running player.
        meter.sample(20_000, 20_000)
        assertEquals(0L, meter.foregroundActive)
        assertEquals(0L, meter.foregroundUnique)
    }

    @Test fun unfinishedViewingImmediatelyCreatesEvidence() {
        val state = SessionPreferences()
        assertEquals(true, state.record(physics, watch(), now))
        assertEquals(1, evidence(state).topics.size)
        assertTrue(bonus(state, sameChannel) > 0.0)
    }

    @Test fun twoAndFiveDistinctVisitsReinforceTheFirst() {
        val state = SessionPreferences()
        state.record(physics, watch("1"), now)
        val first = bonus(state, sameChannel)
        state.record(physics, watch("2"), now)
        val second = bonus(state, sameChannel)
        (3..5).forEach { state.record(physics, watch(it.toString()), now) }
        assertTrue(second > first)
        assertTrue(bonus(state, sameChannel) > second)
    }

    @Test fun shortVideoQualifiesEarlierAndHasStrongerInfluence() {
        val short = SessionPreferences()
        val long = SessionPreferences()
        assertNull(long.record(physics, watch(duration = 600_000, active = 9_000), now))
        short.record(physics, watch(), now)
        long.record(physics, watch(duration = 600_000, active = 240_000), now)
        assertTrue(bonus(short, sameChannel) > bonus(long, sameChannel))
    }

    @Test fun cumulativeCheckpointsOnlyIncreaseUniqueCoverageContribution() {
        val state = SessionPreferences()
        state.record(physics, watch(), now)
        val first = bonus(state, sameChannel)
        assertNull(state.record(physics, watch("changed", active = 15_000, covered = 8_000, visitKey = "visit"), now))
        assertEquals(first, bonus(state, sameChannel), 0.0)
        assertEquals(false, state.record(physics, watch(active = 16_000), now))
        assertEquals(1, evidence(state).topics.size)
        assertTrue(bonus(state, sameChannel) > first)
    }

    @Test fun channelBonusRequiresCanonicalIdAndAnUnseenCandidate() {
        val state = SessionPreferences()
        state.record(physics, watch(), now)
        val candidate = Model.Candidate(item(sameChannel), false, true, false)
        assertTrue(SessionPreferences.bonuses(listOf(candidate), evidence(state), 7L).isEmpty())
        assertEquals(0.0, bonus(state, physics), 0.0)
        assertTrue(bonus(state, sameChannel) > bonus(state, similar))
        val missingId = SessionPreferences()
        missingId.record(hit(12, 'a', "Quantum physics").let {
            LabProvider.Hit(it.id(), it.title(), it.channel(), null, 30, -1, null, null, now)
        }, watch(), now)
        assertTrue(evidence(missingId).channelWeights.isEmpty())
    }

    @Test fun semanticallyRelatedVideosGetABonusAcrossChannels() {
        val state = SessionPreferences()
        state.record(physics, watch(), now)
        assertTrue(bonus(state, similar) > bonus(state, cooking))
        assertEquals(0.0, bonus(state, cooking), 0.0)
    }

    @Test fun newInterestOvertakesAnOldOneWithoutErasingIt() {
        val state = SessionPreferences()
        state.record(physics, watch("old"), now)
        val later = now + 8 * 60_000
        state.record(cooking, watch("new"), later)
        val otherCooking = hit(5, 'c', "Baking bread at home")
        assertTrue(bonus(state, otherCooking, later) > bonus(state, sameChannel, later))
        assertTrue(bonus(state, sameChannel, later) > 0.0)
    }

    @Test fun channelAndTopicDecayAtDifferentRates() {
        val state = SessionPreferences()
        state.record(physics, watch(), now)
        val initial = evidence(state)
        val later = evidence(state, now + 3 * 60_000)
        assertEquals(initial.channelWeights.getValue(physics.channelId()) / 2,
            later.channelWeights.getValue(physics.channelId()), 1e-9)
        assertTrue(later.topics.single().strength() in
            (initial.topics.single().strength() / 2)..initial.topics.single().strength())
    }

    @Test fun reinforcementSaturatesAndTheVisitStoreIsBounded() {
        val state = SessionPreferences()
        repeat(100) { state.record(physics, watch(it.toString()), now) }
        assertEquals(12, evidence(state).topics.size)
        assertTrue(bonus(state, sameChannel) in 0.0..0.23)
        assertTrue(bonus(state, similar) in 0.0..0.15)
    }

    @Test fun inactivityRemovalAndNewProcessEndSessionInfluence() {
        val state = SessionPreferences()
        state.record(physics, watch(), now)
        assertFalse(state.hasRecentVisit(now + 24 * 60_000))
        assertTrue(evidence(state, now + 24 * 60_000).topics.isEmpty())
        assertTrue(evidence(SessionPreferences()).topics.isEmpty())
        state.removeVideo(physics.id())
        assertTrue(evidence(state).topics.isEmpty())
        state.record(physics, watch("new"), now)
        state.clear()
        assertTrue(evidence(state).topics.isEmpty())
    }

    @Test fun backgroundPausesSeeksAndRepeatedIntervalsDoNotCountAsNewCoverage() {
        val meter = ViewingMeter()
        meter.running = true
        meter.inBackground = true
        meter.sample(8_000, 8_000)
        meter.inBackground = false
        meter.anchor(8_000, 30_000) // Seek or SponsorBlock jump.
        meter.sample(11_000, 30_000) // Buffering with no media progress.
        meter.running = false
        meter.sample(13_000, 30_000)
        meter.running = true
        meter.sample(17_000, 34_000)
        meter.anchor(17_000, 30_000)
        meter.sample(21_000, 34_000)
        assertEquals(8_000L, meter.foregroundActive)
        assertEquals(4_000L, meter.foregroundUnique)
        assertEquals(ViewingLevel.NEUTRAL,
            Model.viewingSignal(meter.foregroundActive, meter.foregroundUnique, 45_000).level())
        assertNull(SessionPreferences().record(physics, watch(foreground = false), now))
    }

    @Test fun sessionBonusImprovesTheTargetChannelAcrossFixedSeeds() {
        val baselineCounts = mutableListOf<Int>()
        val adaptiveCounts = mutableListOf<Int>()
        val state = SessionPreferences()
        state.record(physics, watch(), now)
        val candidates = (10..39).map {
            // Regular competing channels start ahead of the session channel in tie order.
            Model.Candidate(item(hit(it, if (it >= 34) 'a' else ('b' + (it % 12)), "Tutorial entry${it.toString(36)}")), false, false, false)
        }
        val profile = Model.Profile(emptyList(), now)
        for (seed in 0L until 16L) {
            fun count(bonuses: Map<String, Double>): Int {
                val result = Model.select(candidates, profile, null, true, emptySet(), emptySet(), now,
                    0.2, 10, emptyMap(), emptyMap(), emptyMap(), emptyMap(),
                    Model.TopicSchedule(emptyMap(), seed), emptySet(), Model.HomeRankContext(emptyList(), 0, 0), bonuses)
                assertEquals(10, result.rows().size)
                return result.rows().count { it.candidate().item().channel() == sameChannel.channelId() }
            }
            baselineCounts += count(emptyMap())
            adaptiveCounts += count(SessionPreferences.bonuses(candidates, evidence(state), seed))
        }
        println("Mean target-channel cards per 10, across 16 paired seeds: " +
            "${baselineCounts.average()} baseline, ${adaptiveCounts.average()} calibrated meaningful")
        assertTrue(adaptiveCounts.average() > baselineCounts.average())
        assertTrue(adaptiveCounts.all { it in 1..4 })
    }
}
