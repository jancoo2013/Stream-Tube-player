// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class HomeSaturationReplayTest {
    private val now = 400 * Model.DAY
    private val subjects = listOf(
        listOf("Quantum resonance photon interference", "Optical telescope mirror alignment",
            "Gyroscope angular momentum precession", "Tectonic mantle convection basalt"),
        listOf("Sourdough rye starter fermentation", "Roasted pepper tomato gazpacho",
            "Coffee espresso grinder extraction", "Dumpling dough steaming technique"),
        listOf("Roman legion cavalry formation", "Medieval cathedral stone masonry",
            "Bronze trade coastal settlements", "Byzantine mosaic restoration pigment"),
        listOf("Sicilian dragon chess defense", "Berlin rook endgame position",
            "London bishop opening strategy", "Caro Kann pawn structure"),
    )
    private val details = listOf("demonstration", "results", "measurements", "investigation",
        "instrumentation", "analysis", "variation", "comparison", "methods", "calibration", "examples", "report")
    private data class Entry(val candidate: RankingCandidate, val title: String) {
        val id get() = candidate.id
        val channel get() = candidate.channel
        val topic get() = checkNotNull(candidate.topic)
        val subject get() = checkNotNull(candidate.subtopic)
    }
    private data class Replay(val first: List<Entry>, val pages: List<List<Entry>>, val passNs: List<Long>)

    private fun catalog(seed: Int): List<Entry> {
        val random = Random(seed)
        return subjects.flatMapIndexed { topic, narrow ->
            narrow.flatMapIndexed { subject, terms ->
                details.mapIndexed { index, detail ->
                    val title = "$terms $detail"
                    val id = "$topic:$subject:$index"
                    val channel = "$topic:" + if (index < 4) "lead" else "channel${index % 5}"
                    val item = Model.item(id, channel, title, null, "en", random.nextLong(240, 2400),
                        now - random.nextLong(0, 60) * Model.DAY)
                    val affinity = .24 + random.nextDouble() * .37 +
                        (if (index < 4) .2 else 0.0) + (if (subject == 0) .12 else 0.0)
                    Entry(RankingCandidate(Model.Candidate(item, index < 4, false, false), "local",
                        RankingSignals(semantic = affinity), "topic$topic", "subject$topic:$subject",
                        if (index < 4) "feed" else "discovery"), title)
                }
            }
        }
    }

    private fun replay(catalog: List<Entry>, weights: Map<String, Double>, seed: Long,
                       saturationEnabled: Boolean, meaningful: Boolean = false): Replay {
        fun seen(row: Entry, at: Long, generation: Int) =
            HomeImpression(row.id, row.channel, generation, at - 900, at, 900, row.title, row.topic)
        // A previously prominent topic has been scrolled through; smaller interests have
        // some impressions too. Prepared but unviewed results never enter the replay ledger.
        val ledger = catalog.filter { it.topic == "topic0" }.filterIndexed { index, _ ->
            index % 12 < if (index < 12) 10 else 5
        }.mapIndexed { i, row -> seen(row, now - i * 1_200L, -1) }.toMutableList()
        val firstWatch = catalog.first()
        val item = firstWatch.candidate.candidate.item()
        val byId = catalog.associateBy { it.id }
        val byTopic = catalog.associate { it.id to it.topic }
        val facts = catalog.associate { it.id to RankingFacts("local", it.channel, "en", true, emptyMap()) }
        val policy = RankingPolicySnapshot(1, 0, listOf("en"), emptyList(), emptySet(), emptySet(), facts)
        val profile = Model.Profile(emptyList(), now)
        val settings = RankingSettings(true, .2, 9, 10)
        val pages = mutableListOf<List<Entry>>()
        val passNs = mutableListOf<Long>()
        repeat(5) { page ->
            val at = now + page * 25_000
            val known = if (page == 3) emptyList() else pages.takeLast(if (page > 3) 1 else 3).flatten()
            val rotation = if (page < 3) emptyList() else pages.drop(2).take(2).flatten().take(10)
            val excluded = (known + rotation).mapTo(hashSetOf()) { it.id }
            val prefix = known.takeLast(12)
            val home = Model.HomeRankContext(prefix.map { it.channel }, known.size, 0)
            val start = System.nanoTime()
            val watchStrength = if (meaningful) Model.decay(at, now, 5.0 / 1440) else 0.0
            val watches = if (meaningful) SessionEvidence(
                mapOf(item.channel() to Model.decay(at, now, 3.0 / 1440)),
                listOf(Model.Evidence(item, watchStrength, now))) else SessionEvidence()
            val saturation = if (saturationEnabled)
                HomeSaturation(HomeSaturationInput(at, ledger), watches, mapOf(item.id() to firstWatch.topic))
                else null
            val available = catalog.filterNot { it.id in excluded || (meaningful && it.id == item.id()) }
            val bonuses = SessionPreferences.bonuses(available.map { it.candidate.candidate }, watches, seed, byTopic)
            val candidates = available.map { row ->
                row.candidate.copy(signals = row.candidate.signals.copy(session = bonuses[row.id] ?: 0.0,
                    saturationMultiplier = saturation?.multiplier(row.candidate.candidate.item(), row.title) ?: 1.0))
            }
            val schedule = Model.TopicSchedule(weights, seed + page, saturation?.broadMultipliers.orEmpty())
            for (row in known) schedule.advance(row.topic)
            val ranked = AdaptiveRanking.emit(AdaptiveRanking.rank(candidates, profile, policy, settings, at,
                topicByVideo = byTopic, topicSchedule = schedule, home = home), policy, at)
            passNs += System.nanoTime() - start
            val result = ranked.map { byId.getValue(it.candidate.id) }
            assertEquals(10, result.size)
            assertEquals(10, result.map { it.id }.distinct().size)
            assertTrue(result.none { it.id in excluded })
            pages += result
            ledger += result.take(7).map { seen(it, at, if (page < 3) 0 else 1) }
        }
        return Replay(pages.first(), pages, passNs)
    }

    @Test fun comparesIdenticalCatalogsAcrossMixedInterestsAndFixedSeeds() {
        val scenarios = listOf(listOf(.72, .48, .23, .09), listOf(.90, .25, .14, .06),
            listOf(.50, .46, .40, .12))
        data class Run(val baseline: Replay, val adaptive: Replay, val watched: Replay)
        val runs = scenarios.flatMap { preferences ->
            val weights = preferences.mapIndexed { i, value -> "topic$i" to value }.toMap()
            (1..12).map { seed ->
                val pool = catalog(seed)
                val baseline = replay(pool, weights, seed.toLong(), false)
                val adaptive = replay(pool, weights, seed.toLong(), true)
                val watched = replay(pool, weights, seed.toLong(), true, meaningful = true)
                Run(baseline, adaptive, watched)
            }
        }
        fun peak(rows: List<Entry>, key: (Entry) -> String) =
            rows.groupingBy(key).eachCount().values.max() / rows.size.toDouble()
        fun metrics(runs: List<Replay>): List<Double> = listOf(
            runs.flatMap { it.pages }.map { peak(it, Entry::channel) }.average(),
            runs.flatMap { it.pages }.map { peak(it, Entry::topic) }.average(),
            runs.flatMap { it.pages }.map { peak(it, Entry::subject) }.average(),
            runs.map { it.pages.flatten().distinctBy(Entry::id).size / 50.0 }.average(),
            runs.flatMap { it.pages.flatten() }.count { it.topic == "topic3" } / (50.0 * runs.size),
            runs.flatMap { it.first }.count { it.channel == "0:lead" || it.subject == "subject0:0" } / (10.0 * runs.size),
            runs.flatMap { it.passNs }.sorted().let { it[it.size / 2] / 1_000_000.0 },
            runs.flatMap { it.pages.flatten() }.map { checkNotNull(it.candidate.signals.semantic) }.average()
        )
        val baseline = metrics(runs.map { it.baseline })
        val adaptive = metrics(runs.map { it.adaptive })
        val watched = metrics(runs.map { it.watched })
        fun report(label: String, values: List<Double>) =
            println(label + values.joinToString(prefix = " [", postfix = "]") { "%.4f".format(Locale.ROOT, it) })
        println("Metrics: peak channel, broad, narrow; unique ratio; weak share; first-page related; median ms; mean semantic score")
        report("REC-15A", baseline)
        report("REC-15B", adaptive)
        report("REC-15B after watch", watched)
        assertTrue(adaptive[0] < baseline[0])
        assertTrue(adaptive[1] < baseline[1])
        assertTrue(adaptive[2] < baseline[2])
        assertTrue(adaptive[4] > 0.0)
        assertTrue(watched[5] > adaptive[5])
    }
}
