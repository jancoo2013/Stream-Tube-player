// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import org.junit.Assert.*
import org.junit.Test

class HomeSaturationTest {
    private val now = 400 * Model.DAY
    private val quantum = "Quantum resonance photon interference"
    private val optics = "Optical telescope mirror alignment"
    private val mechanics = "Gyroscope angular momentum precession"
    private val target = Model.item("target", "source", quantum, null, "en", 60, now)

    private fun impressions(count: Int, title: String = quantum, channel: String? = "source",
                            topic: String? = "science", prefix: String = title) =
        (1..count).map { HomeImpression("$prefix-$it", channel, 0, now - 800, now, 800, title, topic) }

    private fun snapshot(seen: List<HomeImpression>, at: Long = now,
                         watches: SessionEvidence = SessionEvidence()) =
        HomeSaturation(HomeSaturationInput(at, seen), watches,
            watches.topics.associate { it.item().id() to "science" })

    @Test fun unseenFleetingAndObsoleteScopeSnapshotsStayNeutral() {
        val tracker = HomeImpressions()
        val policy = LearningPolicy(true, true, .2, 1)
        val scope = policy to 1L
        tracker.setScope(scope)
        assertNull(tracker.saturationInput(scope, now))
        val card = VisibleHomeCard(target.id(), target.channel(), quantum, "science")
        for (i in 0..5) tracker.sample(1, now + i * 100L, listOf(card))
        tracker.sample(1, now + 600, emptyList())
        assertNull(tracker.saturationInput(scope, now + 600))
        for (i in 7..15) tracker.sample(1, now + i * 100L, listOf(card))
        val qualified = checkNotNull(tracker.saturationInput(scope, now + 1500))
        assertTrue(HomeSaturation(qualified).multiplier(target, quantum) < 1.0)
        assertNull(tracker.saturationInput(policy.copy(learning = false) to 2L, now + 1500))
        assertNull(tracker.saturationInput(policy.copy(epoch = 2) to 2L, now + 1500))
        assertNull(tracker.saturationInput(policy to 3L, now + 1500))
        tracker.setScope(policy to 3L)
        assertNull(tracker.saturationInput(policy to 3L, now + 1500))
    }

    @Test fun onlyDistinctQualifiedVideosAccumulateAndPressureRecovers() {
        val one = impressions(1, title = optics)
        val duplicate = (1..100).map { one.single().copy(generation = it) }
        assertEquals(snapshot(one).multiplier(target, quantum), snapshot(duplicate).multiplier(target, quantum), 0.0)
        assertEquals(1.0, snapshot(impressions(2, optics)).multiplier(target, quantum), 0.0)
        val four = snapshot(impressions(4, optics)).multiplier(target, quantum)
        val twelve = impressions(12, optics)
        val fresh = snapshot(twelve).multiplier(target, quantum)
        assertTrue(1.0 > four && four > fresh)
        assertTrue(snapshot(twelve, now + 5 * 60_000).multiplier(target, quantum) > fresh)
        assertEquals(1.0, snapshot(twelve, now + 30 * 60_000).multiplier(target, quantum), 0.0)
    }

    @Test fun narrowSubjectsAndChannelsAreIndependentOfBroadTopic() {
        val onlyQuantum = impressions(16, channel = null)
        assertTrue(snapshot(onlyQuantum).multiplier(target, quantum) < 1.0)
        assertEquals(snapshot(onlyQuantum).multiplier(target, quantum),
            snapshot(onlyQuantum).multiplier(target, quantum, "culture"), 0.0)
        assertTrue(snapshot(onlyQuantum).broadMultipliers.isEmpty())
        val other = Model.item("other", "separate", optics, null, "en", 60, now)
        assertEquals(1.0, snapshot(onlyQuantum).multiplier(other, optics, "science"), 0.0)
        val diverse = onlyQuantum + impressions(8, optics, null) + impressions(8, mechanics, null)
        assertTrue(snapshot(diverse).broadMultipliers.getValue("science") < 1.0)
        assertTrue(snapshot(diverse.map { it.copy(broadTopic = null) }).broadMultipliers.isEmpty())
        assertTrue(snapshot(diverse.map { it.copy(title = "Official new video") }).broadMultipliers.isEmpty())
        assertEquals(1.0, snapshot(diverse, now + 30 * 60_000L).multiplier(other, optics, "science"), 1e-12)
    }

    @Test fun meaningfulViewingCounterbalancesPressureAndTheSessionBonusStaysBounded() {
        val watched = Model.item("watched", "source", quantum, null, "en", 30, now)
        val evidence = Model.Evidence(watched, 1.0, now)
        val meaningful = SessionEvidence(mapOf("source" to 1.0), listOf(evidence))
        val candidates = listOf(Model.Candidate(target, false, false, false))
        val bonus = SessionPreferences.bonuses(candidates, meaningful, 17L).getValue(target.id())
        val strong = SessionEvidence(mapOf("source" to 12.0), List(12) { evidence })
        val stronger = SessionPreferences.bonuses(candidates, strong, 17L).getValue(target.id())
        val seen = impressions(6)
        val ordinary = snapshot(seen).multiplier(target, quantum)
        val withWatch = snapshot(seen, watches = meaningful).multiplier(target, quantum)
        assertTrue(withWatch > ordinary)
        assertTrue(bonus + HomeSaturation.scoreAdjustment(withWatch) > 0.0)
        assertTrue(stronger > bonus && stronger <= .38)
        assertTrue(snapshot(impressions(512), watches = strong).multiplier(target, quantum) < withWatch)
        assertTrue(snapshot(impressions(512)).multiplier(target, quantum) in .23..1.0)
    }

    @Test fun coldStartAndDisabledSettingsPreserveRankingAndAdmissionStillVetoes() {
        val candidates = listOf("ok", "wrongTopic", "blocked", "hidden", "wrongLanguage", "zero").map {
            val item = Model.item(it, it, quantum, null, "en", 60, now)
            RankingCandidate(Model.Candidate(item, false, false, false), "r",
                RankingSignals(semantic = .8, saturationMultiplier = .35))
        }
        val facts = candidates.associate { row ->
            row.id to RankingFacts("r", row.channel, if (row.id == "wrongLanguage") "ru" else "en", true,
                mapOf("science" to if (row.id == "wrongTopic") TopicVerdict.OUTSIDE else TopicVerdict.INSIDE,
                    "excluded" to if (row.id == "zero") TopicVerdict.INSIDE else TopicVerdict.OUTSIDE))
        }
        val policy = RankingPolicySnapshot(1, 1, listOf("en"),
            listOf(SemanticPreference("science", 100), SemanticPreference("excluded", 0)),
            setOf("blocked"), setOf("hidden"), facts)
        fun rank(pool: List<RankingCandidate>, settings: RankingSettings) = AdaptiveRanking.emit(
            AdaptiveRanking.rank(pool, Model.Profile(emptyList(), now), policy, settings, now,
                home = Model.HomeRankContext(emptyList(), 0, 0)), policy, now)
        val settings = RankingSettings(true, .2, 5)
        val active = rank(candidates, settings)
        assertEquals(listOf("ok"), active.map { it.candidate.id })
        assertTrue(active.single().contributions.getValue("saturation") < 0.0)
        // Policy can enable adaptive Home ordering before there is a learned profile.
        assertTrue(rank(candidates, settings.copy(personal = false, sessionEnabled = true)).single()
            .contributions.getValue("saturation") < 0.0)
        assertFalse(rank(candidates, settings.copy(sessionEnabled = false)).single().contributions.containsKey("saturation"))
        assertFalse(rank(candidates, RankingSettings(false, .2, 5)).single().contributions.containsKey("saturation"))
        val noImpressions = snapshot(emptyList())
        assertEquals(1.0, noImpressions.multiplier(target, quantum), 0.0)
        val neutral = candidates.map { it.copy(signals = it.signals.copy(saturationMultiplier = 1.0)) }
        val cold = candidates.map { it.copy(signals = it.signals.copy(
            saturationMultiplier = noImpressions.multiplier(it.candidate.item(), quantum))) }
        assertEquals(rank(neutral, settings), rank(cold, settings))
    }

    @Test fun saturationRerankKeepsEveryExposedPositionAndContinuationDeduplicates() =
        kotlinx.coroutines.runBlocking {
            fun row(n: Int): RecRow {
                val id = n.toString()
                val hit = LabProvider.Hit(id, "$quantum $n", "Channel", null, 300, -1, null, "source", now)
                val item = Model.item(id, "source", hit.title(), null, "en", 300, now)
                return RecRow(hit, "", Model.Score(Model.Candidate(item, false, false, false), emptyMap(), 0.0, ""))
            }
            val oldRows = (1..20).map(::row)
            val policy = LearningPolicy(true, true, .2, 1)
            val old = HomeFeedCapture(
                FeedSnapshot(oldRows, emptyList(), true, emptyMap(), 20, 0, 0, now, 0,
                    emptyList(), emptyList(), 0, false, false),
                policy, 1, 0, 0, 0, oldRows.map { it.hit.id() }.toSet())
            val exposed = mutableSetOf("4")
            var reads = 0
            val result = readWithHomeExposure(old, exposed::toSet, rerank = true) { ids ->
                val prefix = oldRows.take(oldRows.indexOfLast { it.hit.id() in ids } + 1)
                if (reads++ == 0) exposed += "8"
                old.copy(feed = old.feed.copy(rows = appendHomeRows(prefix, (6..30).map(::row), 10)),
                    saturationApplied = true)
            }
            assertEquals(2, reads)
            assertEquals(oldRows.take(8), result.feed.rows.take(8))
            val rows = result.feed.rows
            val continued = appendHomeRows(rows, (10..35).map(::row), 10)
            assertEquals(rows, continued.take(rows.size))
            assertEquals(continued.size, continued.map { it.hit.id() }.distinct().size)
            assertEquals(rows.size + 10, continued.size)
        }
}
