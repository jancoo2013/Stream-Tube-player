// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

internal data class HomeSaturationInput(val now: Long, val impressions: List<HomeImpression>)

/** Immutable input for one Home selection. All clocks for impressions are monotonic. */
internal class HomeSaturation(
    input: HomeSaturationInput,
    watches: SessionEvidence = SessionEvidence(),
    private val watchTopics: Map<String, String> = emptyMap(),
) {
    private data class Exposure(val card: HomeImpression, val subject: Model.Item?, val mass: Double)
    private data class SubjectGroup(val anchor: Model.Item, var mass: Double)

    private val exposures = input.impressions.asReversed().distinctBy { it.videoId }.map {
        Exposure(it, NegativeFeedback.item(it.videoId, it.title),
            decay(input.now, it.lastSeenAt, NARROW_HALF_LIFE_MS))
    }
    private val videoMass = exposures.associate {
        it.card.videoId to decay(input.now, it.card.lastSeenAt, VIDEO_HALF_LIFE_MS)
    }
    private val channels = buildMap<String, Double> {
        for ((card) in exposures) {
            val channel = card.channelId ?: continue
            merge(channel, decay(input.now, card.lastSeenAt, CHANNEL_HALF_LIFE_MS), Double::plus)
        }
    }
    private val byTerm = buildMap<String, MutableList<Exposure>> {
        for (exposure in exposures) {
            for (term in exposure.subject?.titleTokens().orEmpty()) getOrPut(term) { mutableListOf() }.add(exposure)
        }
    }
    private val watchedSubjects = watches.topics.mapNotNull { watch ->
        val subject = NegativeFeedback.narrowItem(watch.item()) ?: return@mapNotNull null
        subject to watch.strength()
    }
    private val watchedVideos = watches.topics.groupBy { it.item().id() }
    private val watchedChannels = watches.channelWeights

    val broadMultipliers: Map<String, Double> = exposures
        .filter { it.card.broadTopic != null && it.subject != null }
        .groupBy { checkNotNull(it.card.broadTopic) }
        .mapValues { (topic, seen) ->
            val groups = mutableListOf<SubjectGroup>()
            for (exposure in seen) {
                val subject = checkNotNull(exposure.subject)
                val mass = decay(input.now, exposure.card.lastSeenAt, BROAD_HALF_LIFE_MS)
                val group = groups.firstOrNull { sameSubject(it.anchor, subject) }
                if (group == null) groups += SubjectGroup(subject, mass) else group.mass += mass
            }
            // Discount the dominant subject entirely. Each additional subject needs independent
            // corroboration before it can contribute to pressure on its broader topic.
            val subjectMasses = groups.map { (it.mass - BROAD_SUBJECT_GRACE).coerceIn(0.0, BROAD_SUBJECT_CAP) }
            val diverseMass = subjectMasses.sum() - (subjectMasses.maxOrNull() ?: 0.0)
            val engagement = watches.topics.sumOf {
                if (watchTopics[it.item().id()] == topic) it.strength() else 0.0
            }
            exp(-pressure(diverseMass, engagement, BROAD_GRACE, BROAD_STRENGTH))
        }.filterValues { it < 1.0 }

    fun multiplier(item: Model.Item, title: String, unscheduledBroadTopic: String? = null): Double {
        if (exposures.isEmpty()) return 1.0
        val videoWatch = watchedVideos[item.id()].orEmpty().sumOf { it.strength() }
        val video = pressure(videoMass[item.id()] ?: 0.0, videoWatch, 0.0, VIDEO_STRENGTH)
        val channel = pressure(channels[item.channel()] ?: 0.0, watchedChannels[item.channel()] ?: 0.0,
            CHANNEL_GRACE, CHANNEL_STRENGTH)
        val subject = if (item.titleTokens().count { it in byTerm } >= MIN_SHARED_TERMS)
            NegativeFeedback.item(item.id(), title) else null
        val narrow = if (subject == null) 0.0 else {
            val matches = mutableSetOf<Exposure>()
            for (term in subject.titleTokens()) byTerm[term]?.let(matches::addAll)
            val mass = matches.sumOf {
                if (it.card.videoId != item.id() && sameSubject(subject, checkNotNull(it.subject))) it.mass else 0.0
            }
            val engagement = watchedSubjects.sumOf { (watched, strength) ->
                if (sameSubject(subject, watched)) strength else 0.0
            }
            pressure(mass, engagement, NARROW_GRACE, NARROW_STRENGTH)
        }
        return (exp(-video - channel - narrow) *
            (broadMultipliers[unscheduledBroadTopic] ?: 1.0)).coerceAtLeast(MIN_MULTIPLIER)
    }

    companion object {
        const val MIN_TOPIC_CONFIDENCE = .65
        // Half-lives and grace are in elapsed milliseconds and fresh distinct impressions.
        private const val VIDEO_HALF_LIFE_MS = 3 * 60_000L
        private const val CHANNEL_HALF_LIFE_MS = 5 * 60_000L
        private const val NARROW_HALF_LIFE_MS = 6 * 60_000L
        private const val BROAD_HALF_LIFE_MS = 9 * 60_000L
        private const val CHANNEL_GRACE = 2.0
        private const val NARROW_GRACE = 2.0
        private const val BROAD_GRACE = 1.0
        private const val BROAD_SUBJECT_GRACE = 1.0
        private const val BROAD_SUBJECT_CAP = 3.0
        private const val VIDEO_STRENGTH = 0.32
        private const val CHANNEL_STRENGTH = 0.82
        private const val NARROW_STRENGTH = 0.68
        private const val BROAD_STRENGTH = 0.55
        private const val WATCH_RELIEF = 3.0
        private const val RESPONSE_SCALE = 4.0
        private const val MIN_MULTIPLIER = 0.23
        private const val SCORE_SCALE = 0.32
        private const val SUBJECT_SIMILARITY = 0.45
        private const val MIN_SHARED_TERMS = 3

        private fun decay(now: Long, at: Long, halfLife: Long) =
            0.5.pow((now - at).coerceAtLeast(0).toDouble() / halfLife)

        private fun pressure(mass: Double, engagement: Double, grace: Double, strength: Double): Double {
            val excess = (mass - WATCH_RELIEF * engagement - grace).coerceAtLeast(0.0)
            return strength * -Math.expm1(-excess / RESPONSE_SCALE)
        }

        fun scoreAdjustment(multiplier: Double): Double =
            if (multiplier in MIN_MULTIPLIER..1.0) SCORE_SCALE * ln(multiplier) else 0.0

        private fun sameSubject(a: Model.Item, b: Model.Item) =
            a.titleTokens().count { it in b.titleTokens() } >= MIN_SHARED_TERMS &&
                Model.similarity(a, b) >= SUBJECT_SIMILARITY
    }
}
