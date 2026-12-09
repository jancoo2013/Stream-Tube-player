// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import kotlin.math.*

/** All scores are bounded ordinal evidence, never probabilities. Null means unavailable. */
internal data class RankingSignals(
    val established: Double? = null, val emerging: Double? = null,
    val semantic: Double? = null, val graph: Double? = null,
    val engagement: Double? = null, val imported: Double? = null,
    val novelChannel: Boolean = false, val novelVideo: Boolean = false,
    val exposures: Int = 0,
    val session: Double = 0.0,
    val rejectionPenalty: Double = 0.0,
    val saturationMultiplier: Double = 1.0,
)

internal data class RankingCandidate(
    val candidate: RecommendationModel.Candidate,
    val metadataRevision: String,
    val signals: RankingSignals = RankingSignals(),
    val topic: String? = null, val subtopic: String? = null,
    val sourceFamily: String? = null,
) {
    val id get() = candidate.item().id()
    val channel get() = candidate.item().channel()
}

/** Independent content facts; never derive verdicts from ranking scores or graph edges. */
internal data class RankingFacts(
    val metadataRevision: String,
    val channel: String?, val language: String?,
    val productionAllowed: Boolean,
    val verdicts: Map<String, TopicVerdict> = emptyMap(),
    val languagePriority: Double = 0.0,
)

internal class RankingPolicySnapshot(
    val epoch: Long, val revision: Long,
    languages: List<String>, preferences: List<SemanticPreference>,
    blocked: Set<String>, hidden: Set<String>,
    facts: Map<String, RankingFacts>,
) {
    private val policy = SemanticPolicy(languages, preferences)
    private val blocked = blocked.toSet()
    private val hidden = hidden.toSet()
    // Facts and policy are fixed for this snapshot. Evaluate invariant vetoes once,
    // then bind the candidate identity and metadata revision at every selection boundary.
    private val eligibleFacts = facts.mapNotNull { (id, original) ->
        val f = original.copy(verdicts = java.util.Collections.unmodifiableMap(original.verdicts.toMap()))
        if (id.isBlank() || f.metadataRevision.isBlank() || id in this.hidden ||
            f.channel in this.blocked || (this.blocked.isNotEmpty() && f.channel.isNullOrBlank()) ||
            !f.productionAllowed || !policy.languageAllowed(f.language) ||
            !policy.permits { topic -> f.verdicts[topic] ?: TopicVerdict.UNCERTAIN }) null
        else id to f
    }.toMap()

    fun eligible(c: RankingCandidate): RankingFacts? {
        val f = eligibleFacts[c.id] ?: return null
        return f.takeIf { c.metadataRevision == it.metadataRevision && c.channel == it.channel.orEmpty() }
    }
    fun manual(f: RankingFacts): Double =
        policy.adjustment { f.verdicts[it] ?: TopicVerdict.UNCERTAIN }
}

internal data class RankingSettings(
    val personal: Boolean, val exploration: Double, val meaningfulSubjects: Int,
    val limit: Int = 60,
    val sessionEnabled: Boolean = personal,
    val rejectionEnabled: Boolean = sessionEnabled,
)

internal data class RankingVariant(
    val semantic: Boolean = true, val graph: Boolean = true,
    val novelty: Boolean = true, val diversity: Boolean = true,
)

internal data class RankedVideo(
    val candidate: RankingCandidate, val contributions: Map<String, Double>,
    val score: Double, val adjustedScore: Double,
)

internal class RankingBatch internal constructor(
    private val policy: RankingPolicySnapshot,
    private val atMs: Long,
    private val rows: List<RankedVideo>,
) {
    internal fun emit(current: RankingPolicySnapshot, now: Long): List<RankedVideo> {
        if (policy !== current || now < atMs || now - atMs > AdaptiveRanking.MAX_AGE_MS) return emptyList()
        return rows.filter { current.eligible(it.candidate) != null }
    }
}

/** Stateless pure JVM scorer. Caller serializes preparation, ranking and final emission. */
internal object AdaptiveRanking {
    const val MAX_POOL = 1200
    const val MAX_RESULTS = 60
    const val MAX_AGE_MS = 30_000L
    private fun unit(x: Double?): Double = x?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0

    fun rank(
        pool: List<RankingCandidate>, profile: RecommendationModel.Profile,
        policy: RankingPolicySnapshot, settings: RankingSettings, now: Long,
        variant: RankingVariant = RankingVariant(),
        topicByVideo: Map<String, String> = emptyMap(),
        topicSchedule: RecommendationModel.TopicSchedule = RecommendationModel.TopicSchedule(emptyMap(), 0),
        repeatIds: Set<String> = emptySet(),
        home: RecommendationModel.HomeRankContext? = null,
    ): RankingBatch {
        require(pool.size <= MAX_POOL)
        require(now >= 0 && settings.limit in 0..MAX_RESULTS)
        val explore = unit(settings.exploration)
        val maturity = settings.meaningfulSubjects.coerceIn(0, 40) / 40.0
        // Sparse profiles get less inferred novelty, not invented interests.
        val discovery = if (settings.personal) explore * (0.25 + 0.75 * maturity) else 0.0
        // Conflicting duplicate metadata is not a basis for guessing eligibility.
        val remaining = pool.groupBy { it.id }.values.mapNotNull { copies ->
            val c = copies.first()
            if (copies.any { it != c }) return@mapNotNull null
            val f = policy.eligible(c) ?: return@mapNotNull null
            val base = RecommendationModel.score(c.candidate, profile, null, settings.personal, now).parts()
            val s = c.signals
            fun part(key: String) = base[key] ?: 0.0
            val prior = unit((part("recent") + part("established") + part("imported")) / 0.50)
            val semantic = if (variant.semantic) unit(s.semantic) else 0.0
            val graph = if (variant.graph) unit(s.graph) else 0.0
            // Overlapping evidence shares one budget. A stronger signal may replace,
            // but not stack on top of, a weaker signal derived from the same history.
            val interest = maxOf(prior, unit(s.established), unit(s.emerging),
                unit(s.imported), semantic, graph)
            val engagement = maxOf(unit(part("channel") / 0.14), unit(s.engagement))
            val contributions = linkedMapOf(
                "interest" to if (settings.personal) 0.52 * interest else 0.0,
                "session" to if (settings.sessionEnabled) s.session.coerceIn(0.0, 0.38) else 0.0,
                "engagement" to if (settings.personal) 0.13 * engagement * (1.0 - interest) else 0.0,
                "subscription" to if (settings.personal && c.candidate.subscription()) 0.10 else 0.0,
                "freshness" to 0.09 * unit(part("fresh") / 0.075),
                "format" to if (settings.personal) 0.035 * unit(part("duration") / 0.035) else 0.0,
                "languagePriority" to 0.10 * unit(f.languagePriority),
                "manual" to if (settings.personal) 0.8 * policy.manual(f) else 0.0,
                "seen" to if (settings.personal && c.candidate.seen()) -0.15 else 0.0,
                "exposure" to if (settings.personal) -0.045 * s.exposures.coerceIn(0, 4) else 0.0,
                "novelty" to if (variant.novelty && settings.personal && interest >= 0.40 &&
                    (s.novelChannel || s.novelVideo) && !c.candidate.seen() && s.exposures <= 0)
                    0.13 * discovery * interest * (if (s.novelChannel) 1.0 else 0.6) else 0.0,
            )
            if (settings.rejectionEnabled && s.rejectionPenalty.isFinite() && s.rejectionPenalty > 0) {
                contributions["rejection"] = -s.rejectionPenalty.coerceAtMost(NegativeFeedback.MAX_PENALTY)
            }
            if (home != null && settings.sessionEnabled) {
                val adjustment = HomeSaturation.scoreAdjustment(s.saturationMultiplier)
                if (adjustment < 0.0) contributions["saturation"] = adjustment
            }
            val score = contributions.values.sum()
            RankedVideo(c, contributions, score, score)
        }.sortedBy { it.candidate.id }.toMutableList()
        val rows = ArrayList<RankedVideo>()
        val channels = HashMap<String, Int>()
        val topics = HashMap<String, Int>()
        val subtopics = HashMap<String, Int>()
        val families = HashMap<String, Int>()
        val formats = HashMap<String, Int>()
        fun count(map: Map<String, Int>, key: String?) = if (key.isNullOrBlank()) 0 else map[key] ?: 0
        fun add(map: MutableMap<String, Int>, key: String?) {
            if (!key.isNullOrBlank()) map[key] = count(map, key) + 1
        }
        while (remaining.isNotEmpty() && rows.size < settings.limit) {
            val repeatSlot = (home?.hasRepeatRoom() ?: ((rows.size + 1) % 20 == 0)) &&
                remaining.any { it.candidate.id in repeatIds }
            val available = remaining.filter { (it.candidate.id in repeatIds) == repeatSlot }
            if (available.isEmpty()) break
            val topic = if (topicSchedule.active()) {
                topicSchedule.next(available.mapTo(hashSetOf()) { topicByVideo[it.candidate.id].orEmpty() })
            } else null
            var best = -1
            var value = Double.NEGATIVE_INFINITY
            for ((i, row) in remaining.withIndex()) {
                val c = row.candidate
                if ((c.id in repeatIds) != repeatSlot) continue
                if (topic != null && topicByVideo[c.id].orEmpty() != topic) continue
                // Facts are immutable for this snapshot. Recheck at each selection boundary.
                if (policy.eligible(c) == null) continue
                val penalty = if (variant.diversity) {
                    val factor = 0.8 + 0.4 * explore
                    factor * ((if (home == null) 0.075 * count(channels, c.channel).coerceAtMost(4) else 0.0) +
                        0.036 * count(topics, c.topic).coerceAtMost(5) +
                        0.022 * count(subtopics, c.subtopic).coerceAtMost(4) +
                        0.025 * count(families, c.sourceFamily).coerceAtMost(5) +
                        0.012 * count(formats, c.candidate.item().length()).coerceAtMost(4) +
                        if (home == null && c.channel.isNotBlank() && rows.lastOrNull()?.candidate?.channel == c.channel) 0.06 else 0.0) +
                        (home?.channelPenalty(c.channel) ?: 0.0)
                } else 0.0
                val adjusted = row.score - penalty
                if (adjusted > value) { best = i; value = adjusted }
            }
            if (best < 0) break
            val chosen = remaining.removeAt(best).copy(adjustedScore = value)
            val c = chosen.candidate
            if (policy.eligible(c) == null) continue
            topicSchedule.advance(topicByVideo[c.id].orEmpty())
            home?.advance(c.channel, repeatSlot)
            rows.add(chosen)
            add(channels, c.channel); add(topics, c.topic); add(subtopics, c.subtopic)
            add(families, c.sourceFamily); add(formats, c.candidate.item().length())
            // Compare only against the newly selected item: O(N*K), not O(N^2).
            // Require same known channel and identical substantial title token set;
            // also require very high full metadata similarity. Topic overlap alone is insufficient.
            if (variant.diversity) remaining.removeAll { nearDuplicate(c, it.candidate) }
        }
        return RankingBatch(policy, now, rows.filter { policy.eligible(it.candidate) != null })
    }

    fun nearDuplicate(a: RankingCandidate, b: RankingCandidate): Boolean {
        if (a.channel.isBlank() || a.channel != b.channel) return false
        val x = a.candidate.item(); val y = b.candidate.item()
        return x.titleTokens().size >= 5 && x.titleTokens() == y.titleTokens() &&
            x.length() == y.length() && x.published() > 0 && x.published() == y.published() &&
            RecommendationModel.similarity(x, y) >= 0.96
    }

    /** Same immutable snapshot instance, same owner scope, bounded age; stale means empty. */
    fun emit(batch: RankingBatch, current: RankingPolicySnapshot, now: Long): List<RankedVideo> {
        return batch.emit(current, now)
    }
}

/** A completed, deduplicated local session/action only. Never feed checkpoints or seeks. */
internal enum class RankingFeedbackKind { WATCH, FAVORITE, WATCH_LATER, REJECTION, IMPRESSION, NO_OPPORTUNITY }
internal data class RankingFeedback(
    val kind: RankingFeedbackKind, val activeMs: Long = 0,
    val coveredMs: Long = 0, val durationMs: Long = 0, val repeat: Boolean = false,
    val naturalCompletion: Boolean = false,
)

internal object RankingAdaptation {
    /** Bounded update; no slider mutations; null = no learning evidence. */
    fun update(previous: Double, event: RankingFeedback): Double? {
        val old = if (previous.isFinite()) previous.coerceIn(0.0, 1.0) else 0.0
        val target = when (event.kind) {
            RankingFeedbackKind.IMPRESSION, RankingFeedbackKind.NO_OPPORTUNITY -> return null
            RankingFeedbackKind.REJECTION -> 0.0
            RankingFeedbackKind.FAVORITE, RankingFeedbackKind.WATCH_LATER -> 0.85
            RankingFeedbackKind.WATCH -> {
                val strength = RecommendationModel.watchStrength(event.activeMs, event.coveredMs,
                    event.durationMs, event.repeat)
                if (strength == 0.0) return null
                return old + 0.12 * (strength / 1.20) * (1.0 - old)
            }
        }
        return (old + 0.12 * (target - old)).coerceIn(0.0, 1.0)
    }
}

/**
 * Optional scope-local admission guard. Use stable action/session IDs and strictly
 * increasing local event order; never allocate an ID for a checkpoint or replay.
 * A full guard is replaced only on scope reset/replay with a fresh epoch.
 */
internal class RankingFeedbackGuard {
    private val accepted = LinkedHashSet<String>()
    private var lastOrder = Long.MIN_VALUE
    fun apply(order: Long, actionId: String, completed: Boolean,
              previous: Double, event: RankingFeedback): Double? {
        if (!completed || actionId.isBlank() || actionId.length > 192 ||
            order <= lastOrder || actionId in accepted) return null
        lastOrder = order
        val next = RankingAdaptation.update(previous, event) ?: return null
        accepted.add(actionId)
        if (accepted.size > 1024) accepted.remove(accepted.first())
        return next
    }
}
