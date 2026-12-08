// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.graph

import java.util.PriorityQueue
import kotlin.math.sqrt

/** Stable bounded best-first traversal over independently evaluated links. */
internal class GraphTraversal(
    private val edges: GraphEdges,
    private val policy: GraphEligibility,
    private val now: Long,
    private val seenVideos: Set<String>,
) {
    private data class Step(val node: GraphNode, val score: Double, val path: List<GraphLink>)
    private data class Gate(val facts: GraphCandidateFacts?)

    private val facts = HashMap<GraphNode, Gate>()
    private val linkOrder = compareByDescending<GraphLink> { it.confidence }.thenBy { it.to }.thenBy { it.relation }

    fun discover(
        seeds: List<GraphSeed>,
        fallback: List<GraphNode>,
        limit: Int,
        kinds: Set<GraphNode.Kind>,
    ): List<GraphCandidate> {
        val queue = PriorityQueue(compareByDescending<Step> { it.score }.thenBy { it.path.size }.thenBy { it.node })
        val seedNodes = seeds.mapTo(HashSet()) { it.node }
        val picked = LinkedHashMap<GraphNode, GraphCandidate>()
        val visited = HashSet<GraphNode>()
        for (seed in seeds) {
            if (!isConcrete(seed.node) || gate(seed.node) != null) queue.add(Step(seed.node, seed.strength, emptyList()))
        }
        var expansions = 0
        while (queue.isNotEmpty() && visited.size < MAX_VISITS) {
            val step = queue.remove()
            if ((step.path.isNotEmpty() && step.node in seedNodes) || !visited.add(step.node)) continue
            val node = step.node
            if (step.path.isNotEmpty() && node.kind in kinds && node !in seedNodes && canEmit(node)) {
                val adjustment = gate(node)?.let(policy::adjustment) ?: 0.0
                val source = if (step.path.size == 1) DiscoverySource.DIRECT else DiscoverySource.INDIRECT
                picked[node] = GraphCandidate(node, (step.score + adjustment * 0.35).coerceIn(0.0, 1.0), source, step.path)
            }
            if (step.path.size == MAX_DEPTH || expansions == MAX_EXPANSIONS) continue
            if (step.path.isNotEmpty() && node.kind == GraphNode.Kind.CHANNEL) continue
            expansions++
            val links = edges.linksFrom(node, now).sortedWith(linkOrder).asSequence()
                .filter { it.to !in visited && it.to !in seedNodes }
                .filter { step.path.isEmpty() || node.kind != GraphNode.Kind.VIDEO ||
                    it.relation == GraphRelation.CHANNEL_MEMBERSHIP }
                .filter { !isConcrete(it.to) || gate(it.to) != null }
                .take(MAX_FAN_OUT)
            // Discount opportunities to branch from high-degree nodes. Keep one path per candidate.
            val hubPenalty = 1.0 / sqrt(1.0 + (edges.degree(node) - 1).coerceAtLeast(0) * 0.03)
            for (link in links) {
                val score = step.score * link.confidence * hubPenalty * 0.94
                if (score >= SCORE_FLOOR) queue.add(Step(link.to, score, step.path + link))
            }
        }

        val ranked = picked.values.sortedWith(compareByDescending<GraphCandidate> { it.discoveryScore }.thenBy { it.node })
        val output = ArrayList<GraphCandidate>(limit)
        val channelCounts = HashMap<String, Int>()
        fun accept(candidate: GraphCandidate) {
            val channel = if (candidate.node.kind == GraphNode.Kind.VIDEO) gate(candidate.node)?.channelId else null
            if (channel == null || channelCounts.getOrDefault(channel, 0) < MAX_PER_CHANNEL) {
                if (channel != null) channelCounts[channel] = channelCounts.getOrDefault(channel, 0) + 1
                output.add(candidate)
            }
        }
        for (candidate in ranked) {
            if (output.size == limit) return output.toList()
            accept(candidate)
        }
        val fallbackSeen = HashSet<GraphNode>()
        for (node in fallback.asSequence().take(MAX_FALLBACK)) {
            if (output.size == limit) break
            if (node.kind !in kinds || node in picked || node in seedNodes || !fallbackSeen.add(node) || !canEmit(node)) {
                continue
            }
            accept(GraphCandidate(node, 0.05, DiscoverySource.FALLBACK, emptyList()))
        }
        return output.toList()
    }

    private fun gate(node: GraphNode): GraphCandidateFacts? =
        facts.getOrPut(node) { Gate(policy.eligibleFacts(node)) }.facts

    private fun canEmit(node: GraphNode): Boolean =
        (node.kind != GraphNode.Kind.VIDEO || node.id !in seenVideos) && gate(node) != null

    companion object {
        const val MAX_DEPTH = 4
        const val MAX_FAN_OUT = 12
        const val MAX_EXPANSIONS = 64
        const val MAX_VISITS = 128
        const val MAX_FALLBACK = 48
        const val MAX_PER_CHANNEL = 2
        private const val SCORE_FLOOR = 0.12

        fun isConcrete(node: GraphNode): Boolean =
            node.kind == GraphNode.Kind.VIDEO || node.kind == GraphNode.Kind.CHANNEL
    }
}
