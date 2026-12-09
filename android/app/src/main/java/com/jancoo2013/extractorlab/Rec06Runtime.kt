// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import com.jancoo2013.extractorlab.discovery.DiscoveredInterest
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.graph.*
import com.jancoo2013.extractorlab.discovery.semantic.*
import java.security.MessageDigest

internal fun semanticCacheKey(source: String): String {
    require(source.startsWith("semantic:"))
    val digest = MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
    return "semantic-cache:" + digest.joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 255) }
}

internal data class Rec06PublicItem(val candidate: Model.Candidate, val text: PublicVideoText,
    val family: String, val recommendationLanguage: String? = text.language)

internal class Rec06Replay(private val scope: LearningPolicy, private val now: Long,
                           private val blocked: Set<String>, private val hidden: Set<String>) {
    private val local = SemanticLocalProfile()
    private val graph = LocalRecommendationGraph(scope.epoch)
    private val observed = LinkedHashMap<String, GraphVideoMetadata>()
    private val observedLanguages = HashMap<String, String?>()
    private val observedChannels = LinkedHashSet<String>()
    private val subjects = LinkedHashSet<String>()
    private val watchedSubjects = hashSetOf<String>()
    private val seedIds = LinkedHashSet<String>()
    private val engagement = HashMap<String,Double>()
    private var interests: List<DiscoveredInterest> = emptyList()
    // Absolute sliders are applied by ManualInterests before ranking; do not require
    // independent tri-state proof a second time in the scoring-only policy.
    private val preferences = scope.manualTopics.filter { it.weight in 1..99 }
        .map { SemanticPreference(it.id, it.weight) }
    private val gate = SemanticPolicy(scope.languages, preferences)
    // Ordinary preferences are applied only by the final ranker, not twice through semantic scores.
    // Text-language classification and spoken-language admission are separate.
    private val relevanceGate = SemanticPolicy(emptyList())
    private val snapshot = Rec06AdmissionSnapshot.capture(scope, 0, blocked, hidden)
    private val admission = Rec06Admission(snapshot)

    private fun video(id: String) = GraphNode(GraphNode.Kind.VIDEO, id)
    private fun channel(id: String?) = id?.takeIf { it.isNotBlank() && it.length <= 192 }?.let { GraphNode(GraphNode.Kind.CHANNEL, it) }
    fun record(o: LocalInterestObservation, channelId: String?, language: String?, ended: Boolean = false,
               recommendationLanguage: String? = language) {
        if (o.occurredAtMs !in 0..now || o.subjectKey.length > 192) return
        if (o.kind == LocalInterestObservation.Kind.WATCH &&
            !Model.viewingSignal(o.activeWatchMs, o.uniqueCoveredMs, o.durationMs).level().meaningful()) return
        if (o.kind == LocalInterestObservation.Kind.SUBSCRIBE) {
            if (o.subjectKey in blocked || o.subjectKey.isBlank()) return
            if (local.record(o)) graph.recordSubscription(o)
            observedChannels += o.subjectKey
            return
        }
        if (o.kind == LocalInterestObservation.Kind.SEARCH) {
            local.record(o)
            return
        }
        if (o.subjectKey.isBlank() || o.subjectKey in hidden || channelId in blocked ||
            (blocked.isNotEmpty() && channelId.isNullOrBlank()) || !gate.languageAllowed(recommendationLanguage)) return
        if (scope.hasAbsoluteRules() && !ManualInterests.allowed(
                Model.item(o.subjectKey,channelId,o.title,o.description,language,o.durationMs / 1000,0L,o.channelMetadata),
                scope.manualTopics)) return
        if (!local.record(o, language)) return
        val metadata = GraphVideoMetadata(video(o.subjectKey), channel(channelId),
            PublicVideoText(o.title, o.description, o.channelMetadata, language))
        graph.recordEngagement(o, metadata)
        observed[o.subjectKey] = metadata
        observedLanguages[o.subjectKey] = recommendationLanguage
        if (!channelId.isNullOrBlank()) {
            observedChannels += channelId
            val feedback = when(o.kind) {
                LocalInterestObservation.Kind.WATCH -> RankingFeedback(RankingFeedbackKind.WATCH,
                    o.activeWatchMs, o.uniqueCoveredMs, o.durationMs, !watchedSubjects.add(o.subjectKey), ended)
                LocalInterestObservation.Kind.FAVORITE -> RankingFeedback(RankingFeedbackKind.FAVORITE)
                LocalInterestObservation.Kind.WATCH_LATER -> RankingFeedback(RankingFeedbackKind.WATCH_LATER)
                else -> null
            }
            if (feedback != null) RankingAdaptation.update(engagement[channelId] ?: 0.0, feedback)?.let {
                engagement[channelId] = it
            }
        }
        subjects += o.subjectKey
        seedIds.remove(o.subjectKey)
        seedIds += o.subjectKey
    }
    fun finish() {
        interests = groupEquivalentInterests(local.interests(now), local.evidence).map { it.representative }.take(8)
        interests.forEach { graph.recordInterest(it, now, local.evidence) }
    }
    fun queries(): List<String> {
        if (!scope.engine2Active() || scope.manualTopics.any { it.weight == 100 }) return emptyList()
        return DynamicQueries(local.evidence).generate(interests, gate, limit = 12).filter {
            admission.metadataQueryAllowed(snapshot, it.language.code)
        }.map { "semantic:${it.language.code}:${it.text}" }.distinct()
    }
    // Shared admission for new ranking and revalidation of an existing home prefix.
    fun admits(row: Rec06PublicItem): Boolean {
        val item = row.candidate.item()
        return item.id().isNotBlank() && item.id().length <= 192 &&
            (blocked.isEmpty() || item.channel().isNotBlank()) &&
            scope.admitsRecommendationLanguage(row.recommendationLanguage) &&
            admission.metadataCandidateAllowed(snapshot, item, row.recommendationLanguage)
    }

    fun rank(input: List<Rec06PublicItem>, profile: Model.Profile, personalized: Boolean, limit: Int,
             previousPage: Set<String> = emptySet(), topicByVideo: Map<String, String> = emptyMap(),
             topicSchedule: Model.TopicSchedule = Model.TopicSchedule(emptyMap(), 0),
             repeatIds: Set<String> = emptySet(), home: Model.HomeRankContext? = null,
             sessionBonuses: Map<String, Double> = emptyMap(),
             negativeFeedback: NegativeFeedback? = null,
             saturationMultiplier: ((Model.Item, String) -> Double)? = null): Model.Selection {
        val eligible = input.filter(::admits)
        val queues = eligible.groupBy { it.family to topicByVideo[it.candidate.item().id()] }.values.map { group ->
            // Sample the bounded ranking pool across channels within each source/topic.
            val channels = ArrayDeque(group.groupBy { it.candidate.item().channel() }.values.map { it.iterator() })
            ArrayDeque(buildList {
                while (channels.isNotEmpty()) {
                    val channel = channels.removeFirst()
                    add(channel.next())
                    if (channel.hasNext()) channels.addLast(channel)
                }
            })
        }
        val bounded = buildList {
            while (size < AdaptiveRanking.MAX_POOL && queues.any { it.isNotEmpty() }) {
                for (q in queues) if (q.isNotEmpty() && size < AdaptiveRanking.MAX_POOL) add(q.removeFirst())
            }
        }
        // Bound semantic/graph work separately from ranking the full pool.
        val enriched = bounded.take(320)
        val meta = observed.toMutableMap()
        val admittedLanguages = observedLanguages.toMutableMap()
        for (row in enriched) {
            val i = row.candidate.item()
            val m = GraphVideoMetadata(video(i.id()), channel(i.channel()), row.text)
            meta[i.id()] = m
            admittedLanguages[i.id()] = row.recommendationLanguage
            graph.indexPublic(m, now)
        }
        val graphPolicy = GraphEligibility(scope.epoch, gate, blocked, hidden) { n ->
            when (n.kind) {
                GraphNode.Kind.VIDEO -> meta[n.id]?.let { GraphCandidateFacts(admittedLanguages[n.id], it.channel?.id, true) }
                GraphNode.Kind.CHANNEL -> if (scope.languages.isEmpty()) GraphCandidateFacts(null, n.id, true) else null
                else -> null
            }
        }
        val seeds = (interests.map { GraphSeed(GraphNode(GraphNode.Kind.INTEREST, it.id), it.confidence.coerceIn(.01,1.0)) } +
            seedIds.toList().takeLast(4).map { GraphSeed(video(it)) }).take(12)
        val graphScores = graph.revalidate(graph.discover(seeds, graphPolicy, now,
            includeSubscriptions = true, kinds = setOf(GraphNode.Kind.VIDEO), limit = 40), graphPolicy, now)
            .associate { it.node.id to it.discoveryScore }
        val matcher = SemanticRelevance(local.evidence)
        val facts = LinkedHashMap<String,RankingFacts>()
        val candidates = bounded.mapIndexed { index, row ->
            val item = row.candidate.item()
            val matches = if (index < 320) {
                val scores = matcher.evaluateAll(row.text,interests,relevanceGate,true)
                interests.mapIndexedNotNull { i, interest ->
                    scores[i]?.takeIf { it.relevant }?.let { interest to it.score }
                }
            } else emptyList()
            val strongest = matches.maxByOrNull { it.second }
            // Soft membership is heuristic only; no absolute topic verdict is inferred.
            val soft = scope.manualTopics.filter { home == null && it.weight in 1..99 && it.weight != 50 }
                .associate { it.id to if (ManualInterests.allowed(item, listOf(it.copy(weight = 100)))) TopicVerdict.INSIDE else TopicVerdict.UNCERTAIN }
            val revision = index.toString() // Unique within this synchronous, immutable batch only.
            facts[item.id()] = RankingFacts(revision, item.channel(), row.recommendationLanguage, true, soft,
                ContentLanguages.priority(row.recommendationLanguage, scope) / .24)
            RankingCandidate(row.candidate, revision, RankingSignals(
                established = matches.filter { it.first.stage == DiscoveredInterest.Stage.PERSISTENT }.maxOfOrNull { it.first.relevance * it.second },
                emerging = matches.filter { it.first.stage == DiscoveredInterest.Stage.EMERGING }.maxOfOrNull { it.first.relevance * it.second },
                semantic = strongest?.second, graph = graphScores[item.id()], engagement = engagement[item.channel()],
                novelChannel = item.channel().isNotBlank() && item.channel() !in observedChannels,
                novelVideo = !row.candidate.seen(), exposures = if (item.id() in previousPage) 1 else 0,
                session = sessionBonuses[item.id()] ?: 0.0,
                rejectionPenalty = negativeFeedback?.penalty(row.text.title) ?: 0.0,
                saturationMultiplier = saturationMultiplier?.invoke(item, row.text.title) ?: 1.0),
                topic = strongest?.first?.parentId ?: strongest?.first?.id,
                subtopic = strongest?.first?.id, sourceFamily = row.family)
        }
        val rankingPreferences = if (home != null && topicSchedule.active()) emptyList() else preferences
        val policy = RankingPolicySnapshot(scope.epoch, 0, scope.languages, rankingPreferences, blocked, hidden, facts)
        val batch = AdaptiveRanking.rank(candidates, profile, policy, RankingSettings(personalized, scope.exploration, subjects.size, limit, scope.personal && scope.learning), now, topicByVideo = topicByVideo, topicSchedule = topicSchedule, repeatIds = repeatIds, home = home)
        val emitted = AdaptiveRanking.emit(batch, policy, now)
        val scores = emitted.map { row ->
            val reason = row.contributions.filterValues { it >= .055 }.maxByOrNull { it.value }?.key.orEmpty()
            Model.Score(row.candidate.candidate, row.contributions, row.score,
                when (reason) { "interest" -> "semantic"; "engagement" -> "channel"; "freshness" -> "fresh"; else -> reason })
        }
        return Model.Selection(scores, input.size - bounded.size, 0)
    }
}

// Rebuild from bounded existing local evidence on the Library single-thread executor.
// Do not treat cumulative checkpoints as individual events. Only ended watches have an
// explicit completion marker today. Legacy local aggregate remains available to ranking.
internal fun LibraryDb.rec06Replay(p: LearningPolicy, now: Long, blocked: Set<String>, hidden: Set<String>): Rec06Replay {
    val result = Rec06Replay(p, now, blocked, hidden)
    if (!p.engine2Active() || !p.personal) return result
    val subscriptions = subscriptions().associateBy { it.id }
    rows("""SELECT e.kind,e.video_id,e.term,e.stamp,e.active,e.covered,e.duration,
        v.title,v.channel_id,v.rec_text,v.rec_language,v.channel_name,e.ended
        FROM rec_evidence e LEFT JOIN videos v ON v.id=e.video_id
        WHERE e.stamp>=? AND e.stamp<=? AND (
          (e.kind='watch' AND e.viewing_calibrated=1 AND e.ended=1 AND EXISTS (SELECT 1 FROM history h WHERE h.video_id=e.video_id)) OR
          (e.kind IN ('favorite','later') AND EXISTS (SELECT 1 FROM collections c WHERE c.kind=e.kind AND c.video_id=e.video_id)) OR
          e.kind IN ('sub','query'))
        ORDER BY e.stamp,e.key LIMIT 768""", (now-240*DAY_MS).toString(), now.toString()) { c ->
        val type = when(c.getString(0)) {
            "watch" -> LocalInterestObservation.Kind.WATCH
            "favorite" -> LocalInterestObservation.Kind.FAVORITE
            "later" -> LocalInterestObservation.Kind.WATCH_LATER
            "sub" -> LocalInterestObservation.Kind.SUBSCRIBE
            "query" -> LocalInterestObservation.Kind.SEARCH
            else -> return@rows Unit
        }
        val id = c.getString(1).orEmpty()
        val term = c.getString(2).orEmpty()
        if (type == LocalInterestObservation.Kind.SUBSCRIBE && term !in subscriptions) return@rows Unit
        val subject = if (type == LocalInterestObservation.Kind.SUBSCRIBE || type == LocalInterestObservation.Kind.SEARCH) term else id
        val observation = LocalInterestObservation(type,c.getLong(3),subject,c.getString(7).orEmpty(),
            c.getString(9).orEmpty(),if (type == LocalInterestObservation.Kind.SUBSCRIBE) subscriptions[term]?.name.orEmpty()
            else c.getString(11).orEmpty(),if (type == LocalInterestObservation.Kind.SEARCH) term else "",
            c.getLong(4),c.getLong(5),c.getLong(6))
        result.record(observation,c.getString(8),ContentLanguages.recommendationTitle(observation.title),c.getInt(12)==1,
            AudioChoices.recommendationLanguage(observation.title, c.getString(10), p))
    }
    result.finish()
    return result
}
