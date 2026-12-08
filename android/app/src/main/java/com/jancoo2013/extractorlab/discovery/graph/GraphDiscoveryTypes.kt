// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.graph

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict

internal data class GraphNode(val kind: Kind, val id: String) : Comparable<GraphNode> {
    enum class Kind { VIDEO, CHANNEL, INTEREST, TOPIC, SUBTOPIC, CONCEPT }

    init {
        require(id.length <= 192 && id.isNotBlank())
    }

    override fun compareTo(other: GraphNode): Int {
        val kindOrder = kind.compareTo(other.kind)
        return if (kindOrder == 0) id.compareTo(other.id) else kindOrder
    }
}

internal enum class GraphRelation(val minimumSupport: Int, val halfLifeDays: Double) {
    CHANNEL_MEMBERSHIP(1, 28.0),
    SHARED_TOPIC(1, 21.0),
    SEMANTIC_ASSOCIATION(2, 14.0),
    CO_ENGAGEMENT(2, 14.0),
    PARENT_SUBTOPIC(2, 28.0),
    REPEATED_EVIDENCE(2, 14.0),
    EXTRACTOR_RELATED(1, 7.0),
}

internal data class GraphLink(
    val from: GraphNode,
    val to: GraphNode,
    val relation: GraphRelation,
    val confidence: Double,
    val independentSubjects: Int,
    val hierarchyParent: GraphNode? = null,
)

internal enum class DiscoverySource { DIRECT, INDIRECT, FALLBACK }

internal data class GraphCandidate(
    val node: GraphNode,
    val discoveryScore: Double,
    val source: DiscoverySource,
    val evidence: List<GraphLink>,
)

internal data class GraphSeed(val node: GraphNode, val strength: Double = 1.0) {
    init {
        require(strength > 0.0 && strength <= 1.0)
    }
}

/** Facts come from current catalog metadata and manual classifiers, outside the graph. */
internal data class GraphCandidateFacts(
    val language: String?,
    val channelId: String?,
    val existingManualAllowed: Boolean,
    val topicVerdict: (String) -> TopicVerdict = { TopicVerdict.UNCERTAIN },
)

internal class GraphEligibility(
    val epoch: Long,
    private val semantic: SemanticPolicy,
    blockedChannels: Set<String>,
    hiddenVideos: Set<String>,
    private val facts: (GraphNode) -> GraphCandidateFacts?,
) {
    private val blockedChannels = blockedChannels.toSet()
    private val hiddenVideos = hiddenVideos.toSet()

    fun permits(node: GraphNode): Boolean = eligibleFacts(node) != null

    fun eligibleFacts(node: GraphNode): GraphCandidateFacts? {
        if (node.kind == GraphNode.Kind.VIDEO && node.id in hiddenVideos) return null
        if (node.kind == GraphNode.Kind.CHANNEL && node.id in blockedChannels) return null
        val item = facts(node) ?: return null
        if (item.channelId in blockedChannels) return null
        if (node.kind == GraphNode.Kind.VIDEO && blockedChannels.isNotEmpty() &&
            item.channelId.isNullOrBlank()
        ) return null
        return item.takeIf { it.existingManualAllowed && semantic.languageAllowed(it.language) &&
            semantic.permits(it.topicVerdict) }
    }

    fun adjustment(item: GraphCandidateFacts): Double = semantic.adjustment(item.topicVerdict)
}

internal class GraphBatch internal constructor(
    val candidates: List<GraphCandidate>,
    internal val generation: Any,
    internal val epoch: Long,
    internal val revision: Long,
    internal val computedAtMs: Long,
)

internal data class GraphSize(val nodes: Int, val edges: Int, val votes: Int)
