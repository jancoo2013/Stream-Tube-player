// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import kotlin.math.exp

internal data class SessionEvidence(
    val channelWeights: Map<String, Double> = emptyMap(),
    val topics: List<Model.Evidence> = emptyList(),
    val weakTopics: List<Model.Evidence> = emptyList(),
    val latestMeaningful: Model.Item? = null
)

/** Process-local viewing signals, accessed only by the Library executor. */
internal class SessionPreferences {
    private data class Visit(val hit: LabProvider.Hit, val signal: Model.ViewingSignal, val at: Long, val shortVideo: Boolean) {
        val meaningful get() = signal.level().meaningful()
        fun recent(now: Long) = now - at in 0 until (if (meaningful) WINDOW_MS else WEAK_WINDOW_MS)
    }
    private val visits = linkedMapOf<String, Visit>()
    private var latestMeaningfulKey: String? = null

    /** True means a newly meaningful visit; false means a ranking-only update. */
    fun record(hit: LabProvider.Hit, summary: ViewingSummary, now: Long): Boolean? {
        val signal = summary.viewingSignal()
        if (signal.level() == Model.ViewingLevel.NEUTRAL) return null
        val previous = visits[summary.visitKey]
        if (previous != null) {
            if (signal.level() < previous.signal.level()) return null
            if (signal.level() == previous.signal.level() &&
                signal.strength() - previous.signal.strength() < 0.01) return null
        }
        val update = Visit(hit, signal, now, summary.duration <= 60_000)
        visits.remove(summary.visitKey)
        visits[summary.visitKey] = update
        if (visits.size > MAX_VISITS) {
            val oldestWeak = visits.entries.firstOrNull { !it.value.meaningful }?.key
            visits.remove(oldestWeak ?: visits.keys.first())
        }
        if (summary.visitKey !in visits) return null
        val firstMeaningful = update.meaningful && previous?.meaningful != true
        if (firstMeaningful) latestMeaningfulKey = summary.visitKey
        return firstMeaningful
    }

    fun clear() {
        visits.clear()
        latestMeaningfulKey = null
    }

    fun removeVideo(id: String) {
        visits.entries.removeAll { it.value.hit.id() == id }
    }

    fun evidence(now: Long, item: (LabProvider.Hit, Boolean) -> Model.Item?): SessionEvidence {
        val channels = mutableMapOf<String, Double>()
        val topics = mutableListOf<Model.Evidence>()
        val weakByVideo = mutableMapOf<String, Model.Evidence>()
        var latestMeaningful: Model.Item? = null
        for ((key, visit) in visits) {
            if (!visit.recent(now)) continue
            val observed = item(visit.hit, visit.meaningful) ?: continue
            val strength = visit.signal.strength() * (if (visit.meaningful && !visit.shortVideo) 0.65 else 1.0)
            if (!visit.meaningful) {
                val amount = strength * Model.decay(now, visit.at, WEAK_HALF_LIFE_MS.toDouble() / Model.DAY)
                if (amount > (weakByVideo[observed.id()]?.strength() ?: 0.0)) {
                    weakByVideo[observed.id()] = Model.Evidence(observed, amount, now)
                }
                continue
            }
            if (key == latestMeaningfulKey) latestMeaningful = observed
            if (NetworkPolicy.validChannelId(observed.channel())) {
                val amount = strength * Model.decay(now, visit.at, CHANNEL_HALF_LIFE_MS.toDouble() / Model.DAY)
                channels.merge(observed.channel(), amount, Double::plus)
            }
            val amount = strength * Model.decay(now, visit.at, TOPIC_HALF_LIFE_MS.toDouble() / Model.DAY)
            topics += Model.Evidence(observed, amount, now)
        }
        val meaningfulIds = topics.mapTo(hashSetOf()) { it.item().id() }
        return SessionEvidence(channels, topics, weakByVideo.filterKeys { it !in meaningfulIds }.values.toList(), latestMeaningful)
    }

    fun hasRecentVisit(now: Long): Boolean = visits.values.any { it.recent(now) }

    companion object {
        private const val CHANNEL_HALF_LIFE_MS = 3 * 60_000L
        private const val TOPIC_HALF_LIFE_MS = 5 * 60_000L
        private const val WEAK_HALF_LIFE_MS = 60_000L
        private const val WEAK_WINDOW_MS = 5 * 60_000L
        private const val WINDOW_MS = 24 * 60_000L
        private const val MAX_VISITS = 12
        private const val MAX_WEAK_MASS = 0.12

        fun bonuses(candidates: List<Model.Candidate>, evidence: SessionEvidence, seed: Long,
                    topicByVideo: Map<String, String> = emptyMap()): Map<String, Double> {
            val observations = evidence.topics + evidence.weakTopics
            if (observations.isEmpty()) return emptyMap()
            val topics = evidence.topics.map { it to ManualInterests.importTopicStrengths(it.item()) }
            val weakTopics = evidence.weakTopics.map { it to ManualInterests.importTopicStrengths(it.item()) }
            val watched = observations.mapTo(hashSetOf()) { it.item().id() }
            val random = kotlin.random.Random(seed)
            return candidates.filterNot { it.seen() || it.item().id() in watched }.sortedBy { it.item().id() }.associate { candidate ->
                val item = candidate.item()
                val topic = topicByVideo[item.id()]
                fun mass(signals: List<Pair<Model.Evidence, Map<String, Double>>>) =
                    signals.sumOf { (event, eventTopics) ->
                        val shared = topic?.let(eventTopics::get) ?: 0.0
                        event.strength() * maxOf(0.55 * shared, Model.similarity(event.item(), item))
                    }
                val topicMass = mass(topics) + mass(weakTopics).coerceAtMost(MAX_WEAK_MASS)
                val channelMass = evidence.channelWeights[item.channel()] ?: 0.0
                val bonus = 0.23 * (1 - exp(-channelMass)) + 0.15 * (1 - exp(-topicMass))
                item.id() to bonus * (0.8 + 0.2 * random.nextDouble())
            }
        }
    }
}

internal fun LibraryDb.sessionEvidence(policy: LearningPolicy, now: Long,
    blocked: Set<String>, dismissed: Set<String>): SessionEvidence {
    if (!policy.personal || !policy.learning || !sessionPreferences.hasRecentVisit(now)) return SessionEvidence()
    val languages = audioLanguageEvidence()
    return sessionPreferences.evidence(now) { hit, meaningful ->
        val channel = hit.channelId()
        val audio = languages[hit.id()]
        val title = hit.title()
        val language = if (policy.engine2Active()) AudioChoices.recommendationLanguage(title, audio, policy)
            else AudioChoices.best(audio, policy) ?: ContentLanguages.infer(title, audio, hit.shortDescription())
        val allowedLanguage = if (policy.engine2Active()) policy.admitsRecommendationLanguage(language)
            else ContentLanguages.allowed(language, policy)
        val item = Model.item(hit.id(), channel, title, hit.shortDescription(), language, hit.duration(),
            hit.publishedMs() ?: 0L, hit.channel().takeIf { meaningful })
        item.takeIf { hit.id() !in dismissed && channel !in blocked &&
            (blocked.isEmpty() || !channel.isNullOrBlank()) && allowedLanguage &&
            ManualInterests.allowed(item, policy.manualTopics) }
    }
}
