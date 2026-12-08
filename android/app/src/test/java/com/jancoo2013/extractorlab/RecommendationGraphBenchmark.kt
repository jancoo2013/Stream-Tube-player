// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.DiscoveredInterest
import com.jancoo2013.extractorlab.discovery.InterestDiscovery
import com.jancoo2013.extractorlab.discovery.graph.GraphCandidateFacts
import com.jancoo2013.extractorlab.discovery.graph.GraphEdges
import com.jancoo2013.extractorlab.discovery.graph.GraphEligibility
import com.jancoo2013.extractorlab.discovery.graph.GraphEvaluationFixtures
import com.jancoo2013.extractorlab.discovery.graph.GraphNode
import com.jancoo2013.extractorlab.discovery.graph.GraphSeed
import com.jancoo2013.extractorlab.discovery.graph.GraphSize
import com.jancoo2013.extractorlab.discovery.graph.LocalRecommendationGraph
import com.jancoo2013.extractorlab.discovery.semantic.SemanticEvidence
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.SemanticRelevance
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import java.io.File
import java.lang.ref.Reference
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

internal class RecommendationGraphBenchmark {
    private enum class Method(val usesSemantic: Boolean, val usesGraph: Boolean) {
        KEYWORD(false, false), SEMANTIC(true, false), GRAPH(false, true), SEMANTIC_GRAPH(true, true),
    }

    private data class Hit(val node: GraphNode, val score: Double, val source: String, val depth: Int = 0)

    private class Fit(private val method: Method, private val interests: List<DiscoveredInterest>) {
        val graph = if (method.usesGraph) LocalRecommendationGraph(EPOCH) else null
        private val semantic = if (method.usesSemantic) SemanticEvidence() else null
        private val discovery = if (method.usesSemantic) InterestDiscovery() else null
        private val relevance = semantic?.let(::SemanticRelevance)
        private val seeds = interests.map { GraphSeed(GraphNode(GraphNode.Kind.INTEREST, it.id)) }
        private val keywordTerms = interests.map { interest ->
            RecommendationModel.words(interest.label, null).keys.filter { ' ' !in it }
        }

        fun update(history: GraphEvaluationFixtures.History) {
            if (discovery?.record(history.event) == true) {
                semantic?.recordAdmitted(history.event, history.metadata.text.language)
            }
            graph?.recordEngagement(history.event, history.metadata)
        }

        fun prepare(catalog: List<GraphEvaluationFixtures.Item>, now: Long) {
            graph?.let { local -> catalog.forEach { local.indexPublic(it.metadata, now) } }
            refreshInterests(now)
        }

        fun refreshInterests(now: Long) {
            graph?.let { local -> interests.forEach { local.recordInterest(it, now, semantic) } }
        }

        fun retrieve(
            catalog: List<GraphEvaluationFixtures.Item>,
            rules: SemanticPolicy,
            gate: GraphEligibility,
            seen: Set<String>,
            now: Long,
        ): List<Hit> {
            val aboveThreshold = if (method == Method.GRAPH) emptyList() else catalog.mapNotNull { item ->
                val node = item.metadata.video
                val facts = gate.eligibleFacts(node) ?: return@mapNotNull null
                if (node.id in seen) return@mapNotNull null
                val score = if (relevance == null) keywordScore(item) else interests.maxOfOrNull { interest ->
                    relevance.evaluate(item.metadata.text, interest, rules, facts.existingManualAllowed, facts.topicVerdict)
                        ?.takeIf { it.relevant }?.score ?: 0.0
                } ?: 0.0
                if (score == 0.0) null else Hit(node, score, if (relevance == null) "KEYWORD" else "SEMANTIC")
            }.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.node })

            val walked = graph?.discover(seeds, gate, now, seen, limit = TOP_K,
                kinds = setOf(GraphNode.Kind.VIDEO))?.candidates.orEmpty().map {
                Hit(it.node, it.discoveryScore, it.source.name, it.evidence.size)
            }
            // Keep REC-03B ordering and use remaining slots for eligible graph discoveries.
            // This offline evaluation union is outside the production ranking path.
            return (aboveThreshold + walked).distinctBy { it.node }.take(TOP_K)
        }

        private fun keywordScore(item: GraphEvaluationFixtures.Item): Double {
            val text = item.metadata.text
            val tokens = RecommendationModel.words(text.title, text.description)
            return keywordTerms.maxOfOrNull { terms ->
                if (terms.isEmpty()) 0.0 else terms.minOf { tokens[it] ?: 0.0 }
            } ?: 0.0
        }
    }

    @Test fun writeReproducibleEvaluation() {
        val path = System.getenv("REC04_BENCHMARK_DIR")
        assumeTrue(!path.isNullOrBlank())
        val splits = System.getenv("REC04_BENCHMARK_SPLIT") ?: "all"
        require(splits in setOf("development", "held-out", "all"))
        File(path!!).apply { mkdirs() }.let { output ->
            val labels = mutableListOf("split,profile,video,channel,language,topic,label,eligible,seen,case")
            val predictions = mutableListOf("split,profile,method,round,rank,video,channel,score,source,depth,relevant,eligible,repeat")
            val quality = mutableListOf("split,profile,method,emitted,relevant,eligible_relevant,precision,recall," +
                "novel_relevant_videos,novel_relevant_channels,topic_diversity,repeats,second_round_emitted,repetition_rate," +
                "false_associations,policy_violations")
            if (splits != "held-out") evaluate("development", GraphEvaluationFixtures.development, labels, predictions, quality)
            if (splits != "development") evaluate("held-out", GraphEvaluationFixtures.heldOut, labels, predictions, quality)
            output.writeLines("labels.csv", labels)
            output.writeLines("predictions.csv", predictions)
            output.writeLines("quality.csv", quality)
            if (splits != "development") output.writeLines("performance.csv", measurePerformance())
            output.writeLines("runtime.txt", listOf(
                "java.version=" + System.getProperty("java.version"),
                "java.vm.name=" + System.getProperty("java.vm.name"),
                "os.name=" + System.getProperty("os.name"),
                "os.arch=" + System.getProperty("os.arch"),
                "processors=" + Runtime.getRuntime().availableProcessors(),
                "max_heap_bytes=" + Runtime.getRuntime().maxMemory(),
                "split=" + splits,
            ))
        }
    }

    private fun evaluate(
        split: String,
        profiles: List<GraphEvaluationFixtures.Profile>,
        labels: MutableList<String>,
        predictions: MutableList<String>,
        quality: MutableList<String>,
    ) {
        for (profile in profiles) {
            val catalog = profile.items
            val byNode = catalog.associateBy { it.metadata.video }
            val rules = SemanticPolicy(profile.languages, profile.manual)
            val gate = eligibility(catalog, rules)
            val seen = catalog.filter { it.seen }.mapTo(HashSet()) { it.metadata.video.id }
            val knownChannels = profile.history.mapTo(HashSet()) { it.metadata.channel }
            val eligibleRelevant = catalog.count { it.relevance && it.expectedAllowed && !it.seen }
            for (item in catalog) {
                val metadata = item.metadata
                labels.add(listOf(split, profile.id, metadata.video.id, metadata.channel?.id, metadata.text.language,
                    item.topic, item.relevance, item.expectedAllowed, item.seen, item.reason).joinToString(","))
            }
            val now = profile.history.last().event.occurredAtMs
            for (method in Method.entries) {
                val fit = Fit(method, profile.interests)
                profile.history.forEach(fit::update)
                fit.prepare(catalog, now)
                val first = fit.retrieve(catalog, rules, gate, seen, now)
                val past = seen + first.map { it.node.id }
                val second = fit.retrieve(catalog, rules, gate, past, now)
                for ((round, result) in listOf(first, second).withIndex()) {
                    val alreadySeen = if (round == 0) seen else past
                    result.forEachIndexed { index, hit ->
                        val item = byNode.getValue(hit.node)
                        predictions.add(listOf(split, profile.id, method, round + 1, index + 1, hit.node.id,
                            item.metadata.channel?.id, hit.score, hit.source, hit.depth, item.relevance,
                            item.expectedAllowed, hit.node.id in alreadySeen).joinToString(","))
                    }
                }
                val relevant = first.map { byNode.getValue(it.node) }.filter { it.relevance && it.expectedAllowed && !it.seen }
                val repeats = second.count { it.node.id in past } + first.count { it.node.id in seen }
                val falseAssociations = first.count { !byNode.getValue(it.node).relevance }
                val violations = (first + second).count { !byNode.getValue(it.node).expectedAllowed }
                assertEquals("Absolute restrictions in " + split + "/" + profile.id + "/" + method, 0, violations)
                quality.add(listOf(split, profile.id, method, first.size, relevant.size, eligibleRelevant,
                    ratio(relevant.size, first.size), ratio(relevant.size, eligibleRelevant),
                    relevant.size, relevant.map { it.metadata.channel }.filterNot(knownChannels::contains).distinct().size,
                    relevant.map { it.topic }.distinct().size, repeats, second.size,
                    ratio(repeats, first.size + second.size), falseAssociations, violations).joinToString(","))
            }
        }
    }

    private fun measurePerformance(): List<String> {
        val rows = mutableListOf("method,observations,sample,construction_ns,incremental_count,incremental_ns," +
            "discovery_count,discovery_ns,retained_heap_delta_bytes,nodes,edges,votes")
        val scale = GraphEvaluationFixtures.scale(10_272)
        val interests = GraphEvaluationFixtures.development.flatMap { it.domains }.map {
            SemanticFixtures.interest(it.anchor)
        }
        val catalog = scale.takeLast(128).map { GraphEvaluationFixtures.Item(it.metadata, true, "scale", "scale") }
        val rules = SemanticPolicy(listOf("en"))
        val gate = eligibility(catalog, rules)
        for (size in listOf(100, 1_000, 10_000)) for (method in Method.entries) {
            val initial = scale.take(size)
            val updates = scale.subList(size, size + 32)
            val now = updates.last().event.occurredAtMs
            repeat(9) { sample ->
                val before = if (sample >= 2) heapBytes() else 0L
                val start = System.nanoTime()
                val fit = Fit(method, interests)
                initial.forEach(fit::update)
                fit.prepare(catalog, initial.last().event.occurredAtMs)
                val built = System.nanoTime()
                updates.forEach(fit::update)
                fit.refreshInterests(now)
                val updated = System.nanoTime()
                var hits = 0
                repeat(12) { hits += fit.retrieve(catalog, rules, gate, emptySet(), now).size }
                val discovered = System.nanoTime()
                val graphSize = fit.graph?.size() ?: GraphSize(0, 0, 0)
                if (sample >= 2) {
                    val retained = heapBytes() - before
                    rows.add(listOf(method, size, sample - 1, built - start, updates.size, updated - built, 12,
                        discovered - updated, retained, graphSize.nodes, graphSize.edges, graphSize.votes).joinToString(","))
                }
                check(hits in 0..(TOP_K * 12))
                check(graphSize.nodes <= GraphEdges.MAX_NODES && graphSize.edges <= GraphEdges.MAX_EDGES &&
                    graphSize.votes <= GraphEdges.MAX_EDGES * GraphEdges.MAX_SUBJECTS_PER_EDGE)
                Reference.reachabilityFence(fit)
            }
        }
        return rows
    }

    private fun eligibility(catalog: List<GraphEvaluationFixtures.Item>, rules: SemanticPolicy): GraphEligibility {
        val items = catalog.associateBy { it.metadata.video }
        val blocked = catalog.filter { it.blocked }.mapNotNull { it.metadata.channel?.id }.toSet()
        val hidden = catalog.filter { it.hidden }.mapTo(HashSet()) { it.metadata.video.id }
        return GraphEligibility(EPOCH, rules, blocked, hidden) { node ->
            items[node]?.let { item ->
                GraphCandidateFacts(item.metadata.text.language, item.metadata.channel?.id, !item.manualVeto) {
                    when (it) {
                        "chosen" -> item.chosen
                        "excluded" -> item.excluded
                        else -> TopicVerdict.UNCERTAIN
                    }
                }
            }
        }
    }

    private fun heapBytes(): Long {
        System.gc()
        System.gc()
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private fun File.writeLines(name: String, rows: List<String>) =
        resolve(name).writeText(rows.joinToString("\n", postfix = "\n"))

    private fun ratio(n: Int, d: Int): Double = if (d == 0) 0.0 else n.toDouble() / d

    companion object {
        private const val EPOCH = 1L
        private const val TOP_K = 8
    }
}
