// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.graph

import com.jancoo2013.extractorlab.SemanticFixtures
import com.jancoo2013.extractorlab.discovery.DISCOVERY_DAY_MS
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText
import com.jancoo2013.extractorlab.discovery.semantic.SemanticEvidence
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import org.junit.Assert.*
import org.junit.Test

internal class RecommendationGraphTest {
    private val videoA = node(GraphNode.Kind.VIDEO, "a")
    private val videoB = node(GraphNode.Kind.VIDEO, "b")
    private val channel = node(GraphNode.Kind.CHANNEL, "channel")
    private val topic = node(GraphNode.Kind.TOPIC, "optical calibration")
    private val child = node(GraphNode.Kind.SUBTOPIC, "interferometer alignment")
    private val day = DISCOVERY_DAY_MS
    private val epoch = 1L
    private val videoKind = setOf(GraphNode.Kind.VIDEO)

    @Test fun discoversIndirectVideosChannelsAndSubtopicsWithAnAcyclicExplanation() {
        val graph = hierarchy()
        val result = graph.discover(listOf(GraphSeed(topic)), openPolicy(), day).candidates
        val video = result.single { it.node == videoB }
        assertEquals(DiscoverySource.INDIRECT, video.source)
        assertEquals(listOf(GraphRelation.PARENT_SUBTOPIC, GraphRelation.SHARED_TOPIC), video.evidence.map { it.relation })
        assertEquals(2, video.evidence.first().independentSubjects)
        assertEquals(topic, video.evidence.first().hierarchyParent)
        val parent = graph.discover(listOf(GraphSeed(child)), openPolicy(), day).candidates.single { it.node == topic }
        assertEquals(topic, parent.evidence.single().hierarchyParent)
        val viaChannel = result.single { it.node == channel }
        assertEquals(3, viaChannel.evidence.size)
        assertEquals(4, (viaChannel.evidence.map { it.from } + viaChannel.node).distinct().size)
        assertTrue(result.any { it.node == child && it.source == DiscoverySource.DIRECT })
        assertEquals(result, graph.discover(listOf(GraphSeed(topic)), openPolicy(), day).candidates)
    }

    @Test fun doesNotLearnFromSkipsSeekJumpsSearchOrOneReplayedVideo() {
        val graph = LocalRecommendationGraph(epoch)
        val a = metadata(videoA, "aperture correction | mirror tilt")
        val skip = favorite(videoA, day).copy(kind = LocalInterestObservation.Kind.WATCH,
            activeWatchMs = 4_000, uniqueCoveredMs = 90_000, durationMs = 95_000)
        assertFalse(graph.recordEngagement(skip, a))
        assertFalse(graph.recordEngagement(skip.copy(activeWatchMs = 80_000, uniqueCoveredMs = 300), a))
        assertFalse(graph.recordEngagement(skip.copy(kind = LocalInterestObservation.Kind.SEARCH), a))
        assertEquals(GraphSize(0, 0, 0), graph.size())

        val anchor = node(GraphNode.Kind.CONCEPT, SemanticFixtures.key("aperture correction"))
        repeat(80) { graph.recordEngagement(favorite(videoA, day + it), a) }
        val before = graph.discover(listOf(GraphSeed(anchor)), openPolicy(), day + 100).candidates
        assertFalse(before.flatMap { it.evidence }.any { it.relation == GraphRelation.REPEATED_EVIDENCE })

        graph.recordEngagement(favorite(videoB, day + 101),
            metadata(videoB, "aperture correction | mirror tilt"))
        val after = graph.discover(listOf(GraphSeed(anchor)), openPolicy(), day + 101).candidates
        val repeated = after.single { it.node == node(GraphNode.Kind.CONCEPT, SemanticFixtures.key("mirror tilt")) }
        assertEquals(GraphRelation.REPEATED_EVIDENCE, repeated.evidence.single().relation)
        assertEquals(2, repeated.evidence.single().independentSubjects)
        assertTrue(graph.discover(listOf(GraphSeed(videoA)), openPolicy(), day + 101, kinds = videoKind)
            .candidates.any { it.node == videoB && it.evidence.single().relation == GraphRelation.CO_ENGAGEMENT })
    }

    @Test fun admitsCompletedShortVideoAndRealWatchButNotResumePosition() {
        val graph = LocalRecommendationGraph(epoch)
        val watch = favorite(videoA, day).copy(kind = LocalInterestObservation.Kind.WATCH, durationMs = 12_000,
            activeWatchMs = 9_000, uniqueCoveredMs = 9_000)
        assertTrue(graph.recordEngagement(watch, metadata(videoA, "mirror tilt")))
        assertTrue(graph.recordEngagement(watch.copy(subjectKey = videoB.id, durationMs = 90_000,
            activeWatchMs = 24_000, uniqueCoveredMs = 20_000), metadata(videoB, "mirror tilt")))
    }

    @Test fun acceptsRec03AAttestationAndRec03BSemanticEvidenceWithoutDeclaringEquivalence() {
        val graph = LocalRecommendationGraph(epoch)
        val semantic = SemanticEvidence()
        val label = "aperture correction"
        val interest = SemanticFixtures.interest(label)
        val a = metadata(videoA, "aperture correction | mirror tilt")
        val b = metadata(videoB, "aperture correction | mirror tilt")
        semantic.recordAdmitted(favorite(videoA, day).copy(title = a.text.title), "en")
        semantic.recordAdmitted(favorite(videoB, day).copy(title = b.text.title), "en")
        graph.recordInterest(interest, day, semantic)
        val result = graph.discover(listOf(GraphSeed(node(GraphNode.Kind.INTEREST, interest.id))), openPolicy(), day)
        val adjacent = result.candidates.single { it.node.id == SemanticFixtures.key("mirror tilt") }
        assertEquals(DiscoverySource.INDIRECT, adjacent.source)
        assertEquals(listOf(GraphRelation.SEMANTIC_ASSOCIATION, GraphRelation.SEMANTIC_ASSOCIATION),
            adjacent.evidence.map { it.relation })
        graph.recordInterest(interest.copy(sampledSubjects = 1), day + 1, semantic)
        assertTrue(graph.discover(listOf(GraphSeed(node(GraphNode.Kind.INTEREST, interest.id))),
            openPolicy(), day + 1).candidates.isEmpty())
    }

    @Test fun passiveMetadataDoesNotCreateCoEngagementAndCorrectedLinksAreRemoved() {
        val graph = LocalRecommendationGraph(epoch)
        graph.indexPublic(metadata(videoA, "mirror tilt", topics = listOf(topic), related = listOf(videoB)), day)
        graph.indexPublic(metadata(videoB, "angular reference"), day)
        val before = graph.discover(listOf(GraphSeed(videoA)), openPolicy(), day, kinds = videoKind).candidates
        assertEquals(GraphRelation.EXTRACTOR_RELATED, before.single().evidence.single().relation)
        assertTrue(graph.discover(listOf(GraphSeed(videoB)), openPolicy(), day, kinds = videoKind).candidates.isEmpty())
        graph.indexPublic(metadata(videoA, "surface polishing"), day + 1)
        assertTrue(graph.discover(listOf(GraphSeed(videoA)), openPolicy(), day + 1, kinds = videoKind).candidates.isEmpty())
        assertTrue(graph.discover(listOf(GraphSeed(topic)), openPolicy(), day + 1, kinds = videoKind).candidates.isEmpty())
    }

    @Test fun subscriptionIsAnOptionalLocalSeedAndCannotBypassChannelBlock() {
        val graph = hierarchy()
        graph.recordSubscription(favorite(channel, day).copy(kind = LocalInterestObservation.Kind.SUBSCRIBE))
        assertTrue(graph.discover(emptyList(), openPolicy(), day).candidates.isEmpty())
        assertTrue(graph.discover(emptyList(), openPolicy(), day, includeSubscriptions = true).candidates
            .any { it.node == videoB })
        val blocked = GraphEligibility(epoch, SemanticPolicy(emptyList()), setOf(channel.id), emptySet()) {
            GraphCandidateFacts("en", channel.id, true)
        }
        assertTrue(graph.discover(emptyList(), blocked, day, includeSubscriptions = true).candidates.isEmpty())
    }

    @Test fun decaysAndPurgesLinksAndInvalidatesStaleOrCrossProfileBatches() {
        val graph = hierarchy()
        val early = graph.discover(listOf(GraphSeed(topic)), openPolicy(), day)
        val score = early.candidates.single { it.node == videoB }.discoveryScore
        val later = graph.discover(listOf(GraphSeed(topic)), openPolicy(), day * 8)
        assertTrue(later.candidates.single { it.node == videoB }.discoveryScore < score)
        assertTrue(graph.revalidate(early, openPolicy(), day + LocalRecommendationGraph.RESULT_TTL).isEmpty())
        assertTrue(hierarchy().revalidate(early, openPolicy(), day).isEmpty())
        val changed = GraphEligibility(epoch, SemanticPolicy(emptyList()), emptySet(), setOf(videoB.id)) {
            GraphCandidateFacts("en", channel.id, true)
        }
        assertFalse(graph.revalidate(early, changed, day).any { it.node == videoB || it.node == channel })
        graph.prune(day + GRAPH_RETENTION_MS)
        assertEquals(GraphSize(0, 0, 0), graph.size())
        graph.reset(2)
        assertTrue(graph.revalidate(early, openPolicy(), day).isEmpty())
        assertTrue(graph.discover(emptyList(), openPolicy(), day, fallback = listOf(videoA)).candidates.isEmpty())
    }

    @Test fun prunesExpiredVotesEvenWhenTheirEdgeIsStillFresh() {
        val edges = GraphEdges()
        val key = edges.key(topic, child, GraphRelation.PARENT_SUBTOPIC)
        edges.record(key, videoA, 0.82, day)
        edges.record(key, videoB, 0.82, day * 40)
        assertEquals(GraphSize(2, 1, 2), edges.size())
        val now = day + GRAPH_RETENTION_MS
        edges.purge(now)
        edges.pruneVotes(now)
        assertEquals(GraphSize(2, 1, 1), edges.size())
        assertTrue(edges.linksFrom(topic, now).isEmpty())
        edges.record(key, videoA, 0.82, now)
        assertEquals(2, edges.linksFrom(topic, now).single().independentSubjects)
    }

    @Test fun traversalAndFallbackDeduplicateAndCapOneChannel() {
        val graph = LocalRecommendationGraph(epoch)
        val duplicates = List(50) { node(GraphNode.Kind.VIDEO, "duplicate-" + it) }
        for (video in duplicates) graph.indexPublic(metadata(video, "mirror tilt", channel, listOf(topic)), day)
        val other = node(GraphNode.Kind.VIDEO, "other")
        val eligibility = GraphEligibility(epoch, SemanticPolicy(emptyList()), emptySet(), emptySet()) {
            GraphCandidateFacts("en", if (it == other) "other-channel" else channel.id, true)
        }
        val result = graph.discover(listOf(GraphSeed(topic)), eligibility, day, seenVideos = setOf(duplicates.last().id),
            fallback = duplicates.take(4) + listOf(other, other), kinds = videoKind).candidates
        assertEquals(3, result.size)
        assertEquals(result.size, result.map { it.node }.distinct().size)
        assertFalse(result.any { it.node == duplicates.last() })
        assertEquals(DiscoverySource.FALLBACK, result.single { it.node == other }.source)
        assertTrue(result.all { it.evidence.size <= GraphTraversal.MAX_DEPTH })
        assertTrue(graph.size().edges <= GraphEdges.MAX_EDGES)
    }

    @Test fun preservesACompletePolicyMatrixAtEveryVideoEmissionBoundary() {
        val graph = hierarchy()
        val exclusive = "chosen-interest"
        val excluded = "blocked-interest"
        val rules = SemanticPolicy(listOf("en", "ru"), listOf(SemanticPreference(exclusive, 100),
            SemanticPreference(excluded, 0), SemanticPreference("soft-signal", 99)))
        val scenarios = listOf<Triple<List<GraphSeed>, List<GraphNode>, DiscoverySource>>(
            Triple(listOf(GraphSeed(child)), emptyList(), DiscoverySource.DIRECT),
            Triple(listOf(GraphSeed(topic)), emptyList(), DiscoverySource.INDIRECT),
            Triple(emptyList(), listOf(videoB, videoB), DiscoverySource.FALLBACK),
        )
        var eligible = 0
        var rejected = 0
        for (priority in TopicVerdict.entries) for (exclusion in TopicVerdict.entries) {
            for (language in listOf("en-GB", "ru", "es", null)) for (existing in listOf(false, true)) {
                for (restriction in listOf("none", "blocked", "hidden", "unknown channel")) {
                    val blocked = if (restriction in setOf("blocked", "unknown channel")) setOf(channel.id) else emptySet()
                    val hidden = if (restriction == "hidden") setOf(videoB.id) else emptySet()
                    val policy = GraphEligibility(epoch, rules, blocked, hidden) {
                        GraphCandidateFacts(language, channel.id.takeUnless { restriction == "unknown channel" }, existing) {
                            when (it) {
                                exclusive -> priority
                                excluded -> exclusion
                                else -> TopicVerdict.INSIDE
                            }
                        }
                    }
                    val expected = priority == TopicVerdict.INSIDE && exclusion == TopicVerdict.OUTSIDE &&
                        language in listOf("en-GB", "ru") && existing && restriction == "none"
                    for ((seeds, fallback, boundary) in scenarios) {
                        val result = graph.discover(seeds, policy, day, fallback = fallback, kinds = videoKind).candidates
                        if (expected) {
                            assertEquals(boundary, result.single().source)
                            assertEquals(videoB, result.single().node)
                            eligible++
                        } else {
                            assertTrue(result.isEmpty())
                            rejected++
                        }
                    }
                }
            }
        }
        assertEquals(6, eligible)
        assertEquals(858, rejected)
        assertThrows(IllegalArgumentException::class.java) {
            SemanticPolicy(emptyList(), listOf(SemanticPreference(exclusive, 100), SemanticPreference(excluded, 100)))
        }
    }

    @Test fun abstractAndChannelResultsRequireCurrentFactsAndIndependentHardClassification() {
        val graph = hierarchy()
        val rules = SemanticPolicy(listOf("en"), listOf(SemanticPreference("chosen", 100)))
        val current = GraphEligibility(epoch, rules, emptySet(), emptySet()) { node ->
            when (node.kind) {
                GraphNode.Kind.VIDEO -> GraphCandidateFacts("en", channel.id, true) { TopicVerdict.INSIDE }
                GraphNode.Kind.CHANNEL -> GraphCandidateFacts("en", channel.id, true)
                else -> null
            }
        }
        val found = graph.discover(listOf(GraphSeed(topic)), current, day, fallback = listOf(child, channel)).candidates
        assertEquals(listOf(videoB), found.map { it.node })
    }

    private fun hierarchy(): LocalRecommendationGraph = LocalRecommendationGraph(epoch).also {
        it.recordTopicHierarchy(topic, child, videoA, day)
        it.recordTopicHierarchy(topic, child, videoB, day)
        it.indexPublic(metadata(videoB, "angular reference", channel, listOf(child)), day)
    }

    private fun openPolicy() = GraphEligibility(epoch, SemanticPolicy(emptyList()), emptySet(), emptySet()) {
        GraphCandidateFacts("en", channel.id, true)
    }

    private fun metadata(video: GraphNode, title: String, channel: GraphNode? = null,
        topics: List<GraphNode> = emptyList(), related: List<GraphNode> = emptyList()) =
        GraphVideoMetadata(video, channel, PublicVideoText(title, language = "en"), topics, related)

    private fun favorite(node: GraphNode, time: Long) =
        LocalInterestObservation(LocalInterestObservation.Kind.FAVORITE, time, node.id)

    private fun node(kind: GraphNode.Kind, id: String) = GraphNode(kind, id)
}
