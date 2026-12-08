// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.graph

import com.jancoo2013.extractorlab.discovery.DISCOVERY_DAY_MS
import com.jancoo2013.extractorlab.discovery.interestDecay
import com.jancoo2013.extractorlab.discovery.interestHash
import kotlin.math.sqrt

internal const val GRAPH_RETENTION_MS = 56 * DISCOVERY_DAY_MS

/** Edge storage owned by one serialized worker. All adjacency and evidence storage is capped. */
internal class GraphEdges {
    internal data class Key(
        val first: GraphNode,
        val second: GraphNode,
        val relation: GraphRelation,
    ) {
        fun other(node: GraphNode): GraphNode = if (first == node) second else first
    }

    private data class Vote(val time: Long, val strength: Double, val subjects: Int)
    private class Edge {
        var touched = 0L
        val votes = LinkedHashMap<Long, Vote>()
    }

    private val edges = LinkedHashMap<Key, Edge>()
    private val adjacency = HashMap<GraphNode, LinkedHashSet<Key>>()
    private var voteCount = 0

    fun size() = GraphSize(adjacency.size, edges.size, voteCount)

    fun clear() {
        edges.clear()
        adjacency.clear()
        voteCount = 0
    }

    fun purge(now: Long) {
        while (true) {
            val oldest = edges.entries.firstOrNull() ?: return
            if (now - oldest.value.touched < GRAPH_RETENTION_MS) return
            remove(oldest.key)
        }
    }

    fun pruneVotes(now: Long) {
        // Ordinary updates prune the touched edge. An explicit prune also frees votes on idle edges.
        val emptied = ArrayList<Key>()
        for ((key, edge) in edges) {
            discardExpiredVotes(edge, now)
            if (edge.votes.isEmpty()) emptied.add(key)
        }
        emptied.forEach(::remove)
    }

    fun key(a: GraphNode, b: GraphNode, relation: GraphRelation): Key =
        if (relation == GraphRelation.EXTRACTOR_RELATED || relation == GraphRelation.PARENT_SUBTOPIC || a < b) {
            Key(a, b, relation)
        } else {
            Key(b, a, relation)
        }

    fun keys(node: GraphNode): List<Key> = adjacency[node]?.toList().orEmpty()

    fun degree(node: GraphNode): Int = adjacency[node]?.size ?: 0

    fun removeVote(key: Key, source: GraphNode) {
        val edge = edges[key] ?: return
        if (edge.votes.remove(subjectId(source)) != null) voteCount--
        if (edge.votes.isEmpty()) remove(key)
    }

    /** Attested aggregate support replaces a single slot and never adds to subject votes. */
    fun record(key: Key, source: GraphNode, strength: Double, now: Long, attestedSupport: Int = 1) {
        if (key.first == key.second || strength <= 0.0) return
        val sourceId = subjectId(source)
        val edge = edges[key] ?: insert(key)
        discardExpiredVotes(edge, now)
        val previous = edge.votes[sourceId]
        val refresh = 3 * DISCOVERY_DAY_MS
        if (previous != null && now - previous.time < refresh &&
            attestedSupport == previous.subjects && strength <= previous.strength
        ) return

        if (previous == null) {
            if (edge.votes.size == MAX_SUBJECTS_PER_EDGE) {
                edge.votes.remove(edge.votes.keys.first())
                voteCount--
            }
            voteCount++
        } else {
            edge.votes.remove(sourceId)
        }
        edge.votes[sourceId] = Vote(now, strength.coerceAtMost(1.0), attestedSupport.coerceIn(1, MAX_SUBJECTS_PER_EDGE))
        edge.touched = now
        edges.remove(key)
        edges[key] = edge
        for (node in listOf(key.first, key.second)) {
            adjacency.getValue(node).apply { remove(key); add(key) }
        }
    }

    fun linksFrom(node: GraphNode, now: Long): List<GraphLink> {
        val result = ArrayList<GraphLink>()
        for (key in adjacency[node].orEmpty()) {
            if (key.relation == GraphRelation.EXTRACTOR_RELATED && key.first != node) continue
            var directSubjects = 0
            var attestedSubjects = 0
            var best = 0.0
            var secondBest = 0.0
            for (vote in edges.getValue(key).votes.values) {
                val elapsed = now - vote.time
                if (elapsed >= GRAPH_RETENTION_MS) continue
                val strength = vote.strength * interestDecay(elapsed, key.relation.halfLifeDays)
                if (strength < 0.08) continue
                if (vote.subjects == 1) directSubjects++ else attestedSubjects = maxOf(attestedSubjects, vote.subjects)
                if (strength >= best) {
                    secondBest = best
                    best = strength
                } else {
                    secondBest = maxOf(secondBest, strength)
                }
            }
            val support = maxOf(directSubjects, attestedSubjects)
            if (support < key.relation.minimumSupport) continue
            // Two live independent observations matter more than one exceptionally strong one.
            val strength = if (directSubjects >= 2 && attestedSubjects < 2) sqrt(best * secondBest) else best
            val confidence = (strength * (0.88 + 0.03 * minOf(4, support))).coerceAtMost(1.0)
            val parent = key.first.takeIf { key.relation == GraphRelation.PARENT_SUBTOPIC }
            result.add(GraphLink(node, key.other(node), key.relation, confidence, support, parent))
        }
        return result
    }

    private fun discardExpiredVotes(edge: Edge, now: Long) {
        val votes = edge.votes.values.iterator()
        while (votes.hasNext() && now - votes.next().time >= GRAPH_RETENTION_MS) {
            votes.remove()
            voteCount--
        }
    }

    private fun insert(key: Key): Edge {
        for (node in listOf(key.first, key.second)) {
            val neighbors = adjacency[node]
            if (neighbors?.size == MAX_DEGREE) remove(neighbors.first())
        }
        while (edges.size >= MAX_EDGES ||
            adjacency.size + listOf(key.first, key.second).count { it !in adjacency } > MAX_NODES
        ) {
            remove(edges.keys.first())
        }
        for (node in listOf(key.first, key.second)) {
            adjacency.getOrPut(node) { LinkedHashSet() }.add(key)
        }
        return Edge().also { edges[key] = it }
    }

    private fun remove(key: Key) {
        val edge = edges.remove(key) ?: return
        voteCount -= edge.votes.size
        for (node in listOf(key.first, key.second)) {
            val neighbors = adjacency.getValue(node)
            neighbors.remove(key)
            if (neighbors.isEmpty()) adjacency.remove(node)
        }
    }

    private fun subjectId(node: GraphNode): Long = interestHash(node.kind.name + ":" + node.id)

    companion object {
        const val MAX_NODES = 4096
        const val MAX_EDGES = 8192
        const val MAX_DEGREE = 40
        const val MAX_SUBJECTS_PER_EDGE = 8
    }
}
