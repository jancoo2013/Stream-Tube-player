// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.graph

import com.jancoo2013.extractorlab.discovery.DISCOVERY_DAY_MS
import com.jancoo2013.extractorlab.discovery.DiscoveredInterest
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.interestDecay
import com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText
import com.jancoo2013.extractorlab.discovery.semantic.SemanticEvidence
import com.jancoo2013.extractorlab.discovery.semantic.SemanticText
import com.jancoo2013.extractorlab.discovery.semantic.conceptKey
import kotlin.math.ln

internal data class GraphVideoMetadata(
    val video: GraphNode,
    val channel: GraphNode?,
    val text: PublicVideoText,
    val topics: List<GraphNode> = emptyList(),
    val extractorRelated: List<GraphNode> = emptyList(),
) {
    init {
        require(video.kind == GraphNode.Kind.VIDEO)
        require(channel == null || channel.kind == GraphNode.Kind.CHANNEL)
    }
}

/** One in-memory graph per local profile. Invoke all methods on the same background worker. */
internal class LocalRecommendationGraph(initialEpoch: Long) {
    private data class Engagement(val time: Long, val weight: Double, val context: Set<GraphNode>)

    private val edges = GraphEdges()
    private val recent = LinkedHashMap<GraphNode, Engagement>()
    private val subscriptions = LinkedHashMap<GraphNode, Long>()
    private val generation = Any()
    private var epoch = initialEpoch
    private var revision = 0L
    private var lastWrite = -1L

    fun size(): GraphSize = edges.size()

    fun reset(newEpoch: Long) {
        require(newEpoch > epoch)
        epoch = newEpoch
        revision++
        lastWrite = -1L
        edges.clear()
        recent.clear()
        subscriptions.clear()
    }

    /** Drop physically expired edges on the caller's existing worker, even without new observations. */
    fun prune(now: Long) {
        startUpdate(now)
        edges.pruneVotes(now)
    }

    /** Index an already available public item. Passive metadata does not imply engagement. */
    fun indexPublic(metadata: GraphVideoMetadata, now: Long) {
        startUpdate(now)
        updatePublicLinks(metadata, publicContext(metadata), now)
    }

    /**
     * Submit one real local viewing summary or save action, with matching extractor metadata.
     * Seek jumps are excluded by the caller's distinct playback coverage, not by resume position.
     */
    fun recordEngagement(observation: LocalInterestObservation, metadata: GraphVideoMetadata): Boolean {
        require(observation.subjectKey == metadata.video.id)
        val weight = engagementWeight(observation)
        if (weight == 0.0) return false
        val now = observation.occurredAtMs
        startUpdate(now)
        val subject = metadata.video
        val context = publicContext(metadata)
        updatePublicLinks(metadata, context, now)
        val concepts = context.filter { it.kind == GraphNode.Kind.CONCEPT }.take(3)
        for ((i, first) in concepts.withIndex()) {
            for (second in concepts.drop(i + 1)) {
                add(first, second, GraphRelation.REPEATED_EVIDENCE, subject, weight, now)
            }
        }
        recent.entries.asSequence().filter { (other, event) ->
            other != subject && now - event.time <= CO_ENGAGEMENT_WINDOW && event.context.any(context::contains)
        }.take(4).forEach { (other, event) ->
            // A pair needs two different videos with independently meaningful playback/save evidence.
            val key = edges.key(subject, other, GraphRelation.CO_ENGAGEMENT)
            val sharedStrength = 0.8 * minOf(weight, event.weight)
            edges.record(key, subject, sharedStrength, now)
            edges.record(key, other, sharedStrength, now)
        }
        recent.remove(subject)
        recent[subject] = Engagement(now, weight, context)
        if (recent.size > MAX_RECENT) recent.remove(recent.keys.first())
        return true
    }

    fun recordSubscription(observation: LocalInterestObservation) {
        require(observation.kind == LocalInterestObservation.Kind.SUBSCRIBE)
        val channel = GraphNode(GraphNode.Kind.CHANNEL, observation.subjectKey)
        startUpdate(observation.occurredAtMs)
        subscriptions.remove(channel)
        subscriptions[channel] = observation.occurredAtMs
        if (subscriptions.size > MAX_SUBSCRIPTIONS) subscriptions.remove(subscriptions.keys.first())
    }

    /** Import one current REC-03A interest and optionally its REC-03B distinct-video associations. */
    fun recordInterest(interest: DiscoveredInterest, now: Long, semantic: SemanticEvidence? = null) {
        require(interest.confidence in 0.0..1.0 && interest.sampledSubjects >= 0)
        val node = GraphNode(GraphNode.Kind.INTEREST, interest.id)
        val supported = interest.sampledSubjects >= 2 && interest.confidence >= 0.55
        val anchor = if (supported) conceptKey(interest)?.let { GraphNode(GraphNode.Kind.CONCEPT, it) } else null
        val parent = if (supported) interest.parentId?.let { GraphNode(GraphNode.Kind.INTEREST, it) } else null
        startUpdate(now)
        for (key in edges.keys(node)) {
            val other = key.other(node)
            if (key.relation == GraphRelation.SEMANTIC_ASSOCIATION && other != anchor) {
                removeSemanticVotes(other, node, emptySet())
                edges.removeVote(key, node)
            }
            if (key.relation == GraphRelation.PARENT_SUBTOPIC && other != parent) edges.removeVote(key, node)
        }
        if (parent != null) {
            add(parent, node, GraphRelation.PARENT_SUBTOPIC, node, interest.confidence, now, interest.sampledSubjects)
        }
        if (anchor == null) return
        add(node, anchor, GraphRelation.SEMANTIC_ASSOCIATION, node, interest.confidence, now, interest.sampledSubjects)
        val related = semantic?.related(anchor.id).orEmpty().asSequence().filter {
            it.key.length <= 192 && ' ' in it.key && it.support >= 2
        }.take(6).toList()
        if (semantic != null) removeSemanticVotes(anchor, node, related.mapTo(HashSet()) { it.key })
        for (relation in related) {
            add(anchor, GraphNode(GraphNode.Kind.CONCEPT, relation.key), GraphRelation.SEMANTIC_ASSOCIATION,
                node, relation.strength, now, relation.support)
        }
    }

    /** A local public-metadata classification can corroborate a specific topic hierarchy edge. */
    fun recordTopicHierarchy(parent: GraphNode, child: GraphNode, sourceVideo: GraphNode, now: Long) {
        require(parent.kind in TOPIC_KINDS && child.kind == GraphNode.Kind.SUBTOPIC)
        require(sourceVideo.kind == GraphNode.Kind.VIDEO)
        startUpdate(now)
        add(parent, child, GraphRelation.PARENT_SUBTOPIC, sourceVideo, 0.82, now)
    }

    fun discover(
        seeds: List<GraphSeed>,
        policy: GraphEligibility,
        now: Long,
        seenVideos: Set<String> = emptySet(),
        fallback: List<GraphNode> = emptyList(),
        includeSubscriptions: Boolean = false,
        limit: Int = 24,
        kinds: Set<GraphNode.Kind> = GraphNode.Kind.entries.toSet(),
    ): GraphBatch {
        require(now >= 0 && now >= lastWrite)
        require(limit in 1..MAX_RESULTS)
        if (policy.epoch != epoch) return batch(emptyList(), now)
        val subscriptionSeeds = if (includeSubscriptions) {
            subscriptions.entries.toList().asReversed().asSequence()
                .filter { now - it.value < GRAPH_RETENTION_MS }
                .take(MAX_SUBSCRIPTION_SEEDS)
                .map { GraphSeed(it.key, 0.74 * interestDecay(now - it.value, 28.0)) }.toList()
        } else emptyList()
        val search = GraphTraversal(edges, policy, now, seenVideos)
        val candidates = search.discover(seeds.take(MAX_SEEDS) + subscriptionSeeds, fallback, limit, kinds)
        return batch(candidates, now)
    }

    /** Check graph generation, policy epoch and each candidate again, immediately before consumption. */
    fun revalidate(batch: GraphBatch, policy: GraphEligibility, now: Long): List<GraphCandidate> {
        if (batch.generation !== generation || batch.revision != revision || batch.epoch != epoch ||
            policy.epoch != epoch || now < batch.computedAtMs || now - batch.computedAtMs >= RESULT_TTL
        ) return emptyList()
        return batch.candidates.filter { candidate ->
            policy.permits(candidate.node) && candidate.evidence.all { link ->
                !GraphTraversal.isConcrete(link.from) || policy.permits(link.from)
            }
        }
    }

    private fun batch(candidates: List<GraphCandidate>, now: Long) =
        GraphBatch(candidates, generation, epoch, revision, now)

    private fun startUpdate(now: Long) {
        require(now >= 0 && now >= lastWrite) { "Expected chronological graph input" }
        lastWrite = now
        revision++
        edges.purge(now)
        while (recent.isNotEmpty() && now - recent.entries.first().value.time > CO_ENGAGEMENT_WINDOW) {
            recent.remove(recent.keys.first())
        }
        while (subscriptions.isNotEmpty() && now - subscriptions.entries.first().value >= GRAPH_RETENTION_MS) {
            subscriptions.remove(subscriptions.keys.first())
        }
    }

    private fun removeSemanticVotes(anchor: GraphNode, source: GraphNode, retained: Set<String>) {
        for (key in edges.keys(anchor)) {
            val other = key.other(anchor)
            if (key.relation == GraphRelation.SEMANTIC_ASSOCIATION &&
                other.kind == GraphNode.Kind.CONCEPT && other.id !in retained
            ) edges.removeVote(key, source)
        }
    }

    private fun publicContext(metadata: GraphVideoMetadata): Set<GraphNode> {
        val titleConcepts = SemanticText.terms(metadata.text).title.values
        val words = HashSet<String>()
        val phrases = titleConcepts.asSequence()
            .filter { it.words.size >= 2 && it.key.length <= 192 && SemanticText.querySafe(it) }
            .filter { term -> term.words.none(words::contains).also { distinct -> if (distinct) words.addAll(term.words) } }
            .take(4).map { GraphNode(GraphNode.Kind.CONCEPT, it.key) }
        return (metadata.topics.asSequence().take(4).filter { it.kind in TOPIC_KINDS } + phrases).toSet()
    }

    private fun updatePublicLinks(metadata: GraphVideoMetadata, context: Set<GraphNode>, now: Long) {
        val video = metadata.video
        val current = LinkedHashMap<GraphEdges.Key, Double>()
        metadata.channel?.let { current[edges.key(video, it, GraphRelation.CHANNEL_MEMBERSHIP)] = 0.86 }
        context.forEach { current[edges.key(video, it, GraphRelation.SHARED_TOPIC)] = 0.80 }
        metadata.extractorRelated.asSequence().take(6).filter { it.kind == GraphNode.Kind.VIDEO && it != video }
            .forEach { current[edges.key(video, it, GraphRelation.EXTRACTOR_RELATED)] = 0.52 }
        edges.keys(video).filter { it.relation in PUBLIC_RELATIONS && it !in current }
            .forEach { edges.removeVote(it, video) }
        current.forEach { (key, weight) -> edges.record(key, video, weight, now) }
    }

    private fun add(
        a: GraphNode, b: GraphNode, relation: GraphRelation, subject: GraphNode,
        weight: Double, now: Long, support: Int = 1,
    ) = edges.record(edges.key(a, b, relation), subject, weight, now, support)

    private fun engagementWeight(o: LocalInterestObservation): Double = when (o.kind) {
        LocalInterestObservation.Kind.FAVORITE -> 0.96
        LocalInterestObservation.Kind.WATCH_LATER -> 0.68
        LocalInterestObservation.Kind.WATCH -> {
            val duration = o.durationMs.coerceAtLeast(0)
            val active = o.activeWatchMs.coerceIn(0, 45 * 60_000L)
            val covered = o.uniqueCoveredMs.coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
            val completion = if (duration > 0) covered.toDouble() / duration else 0.0
            val shortWatch = duration in 1..30_000 && active >= 3_000 && covered >= 3_000 && completion >= 0.65
            if (shortWatch || (active >= 15_000 && covered >= 10_000)) {
                val effective = minOf(active.toDouble(), 2.0 * covered) / 60_000
                (0.43 + 0.10 * ln(1.0 + effective) + 0.37 * completion).coerceAtMost(1.0)
            } else 0.0
        }
        else -> 0.0
    }

    companion object {
        const val MAX_SEEDS = 12
        const val MAX_RESULTS = 40
        const val MAX_RECENT = 24
        const val MAX_SUBSCRIPTIONS = 128
        const val MAX_SUBSCRIPTION_SEEDS = 4
        const val RESULT_TTL = 30_000L
        private const val CO_ENGAGEMENT_WINDOW = 60 * 60_000L
        private val TOPIC_KINDS = setOf(GraphNode.Kind.TOPIC, GraphNode.Kind.SUBTOPIC)
        private val PUBLIC_RELATIONS = setOf(GraphRelation.CHANNEL_MEMBERSHIP, GraphRelation.SHARED_TOPIC,
            GraphRelation.EXTRACTOR_RELATED)
    }
}
