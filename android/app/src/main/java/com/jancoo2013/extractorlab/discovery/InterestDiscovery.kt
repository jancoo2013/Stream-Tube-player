// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery

import kotlin.math.exp
import kotlin.math.ln

/** Input from Stream Tube's live local activity. Imported activity has no adapter to this API. */
internal data class LocalInterestObservation(
    val kind: Kind,
    val occurredAtMs: Long,
    val subjectKey: String,
    val title: String = "",
    val description: String = "",
    val channelMetadata: String = "",
    val localQuery: String = "",
    val activeWatchMs: Long = 0,
    val uniqueCoveredMs: Long = 0,
    val durationMs: Long = 0,
) {
    enum class Kind { WATCH, FAVORITE, WATCH_LATER, SUBSCRIBE, SEARCH }
}

internal data class DiscoveredInterest(
    val id: String,
    val label: String,
    val parentId: String?,
    val canonicalTerms: List<String>,
    val stage: Stage,
    val confidence: Double,
    val relevance: Double,
    val evidenceStrength: Double,
    val sampledSubjects: Int,
    val recentActiveDays: Int,
) {
    enum class Stage { EMERGING, PERSISTENT }
}

/**
 * Call on a single worker with observations in nondecreasing timestamp order. Take read-only
 * snapshots against an explicit clock, and create a new instance on a profile reset.
 */
internal class InterestDiscovery {
    private val candidates = HashMap<String, InterestEvidence>()
    private val dailySignals = HashMap<Long, Int>()
    private var latestTimestamp = -1L
    private var currentDay = -1L

    /** Returns true when the event was admitted and contained usable language features. */
    fun record(observation: LocalInterestObservation): Boolean {
        val time = observation.occurredAtMs
        require(time >= 0 && time >= latestTimestamp) { "Expected chronological local observations" }
        latestTimestamp = time
        val day = time / DISCOVERY_DAY_MS
        if (day != currentDay) {
            currentDay = day
            dailySignals.clear()
        }

        val weight = observationWeight(observation)
        if (weight == 0.0) return false
        val subjectText = when (observation.kind) {
            LocalInterestObservation.Kind.SEARCH -> InterestLanguage.normalizedQuery(observation.localQuery)
            else -> observation.subjectKey.take(192)
        }
        if (subjectText.isBlank()) return false
        val namespace = when (observation.kind) {
            LocalInterestObservation.Kind.SEARCH -> "query"
            LocalInterestObservation.Kind.SUBSCRIBE -> "channel"
            else -> "video"
        }
        val subject = interestHash("$namespace:$subjectText")
        val count = dailySignals[subject] ?: 0
        val kindBit = 1 shl observation.kind.ordinal
        val alreadySeen = count and kindBit != 0
        val repeatBit = 1 shl LocalInterestObservation.Kind.entries.size
        if (alreadySeen && (observation.kind != LocalInterestObservation.Kind.WATCH || count and repeatBit != 0)) {
            return false
        }
        if (count == 0 && dailySignals.size >= MAX_DAILY_SUBJECTS) return false

        val text = InterestLanguage.extract(observation)
        if (text.features.isEmpty()) return false
        dailySignals[subject] = count or kindBit or (if (alreadySeen) repeatBit else 0)
        val repeatMultiplier = if (alreadySeen) 0.35 else 1.0
        for (feature in text.features) {
            val evidence = candidates.getOrPut(feature.key) { InterestEvidence(feature, time) }
            evidence.add(feature, subject, text.context, feature.key == text.primaryKey, time,
                weight * feature.weight * repeatMultiplier)
        }
        if (candidates.size > MAX_CANDIDATES) trim(time)
        return true
    }

    fun snapshot(nowMs: Long): List<DiscoveredInterest> {
        require(nowMs >= 0 && nowMs >= latestTimestamp) { "Snapshot precedes recorded evidence" }
        return InterestGrouping.discover(candidates.values, nowMs)
    }

    private fun trim(time: Long) {
        val weakest = candidates.entries.sortedWith(
            compareBy<Map.Entry<String, InterestEvidence>> { it.value.retentionScore(time) }.thenBy { it.key },
        ).take(candidates.size - TRIM_TO)
        weakest.forEach { candidates.remove(it.key) }
    }

    private fun observationWeight(o: LocalInterestObservation): Double = when (o.kind) {
        LocalInterestObservation.Kind.FAVORITE -> 2.0
        LocalInterestObservation.Kind.WATCH_LATER -> 0.95
        LocalInterestObservation.Kind.SUBSCRIBE -> 0.70
        LocalInterestObservation.Kind.SEARCH -> 1.0
        LocalInterestObservation.Kind.WATCH -> {
            val duration = o.durationMs.coerceAtLeast(0)
            val covered = o.uniqueCoveredMs.coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
            val active = o.activeWatchMs.coerceIn(0, 45 * 60_000L)
            val completion = if (duration > 0) covered.toDouble() / duration else 0.0
            val shortCompletion = duration in 1..30_000 && active >= 3_000 && covered >= 3_000 && completion >= 0.65
            if (!shortCompletion && (active < 15_000 || covered < 10_000)) {
                0.0
            } else {
                val engagedMinutes = minOf(active.toDouble(), 2.0 * covered) / 60_000
                0.75 + 0.24 * ln(1.0 + engagedMinutes) + 1.20 * completion
            }
        }
    }

    private companion object {
        const val MAX_DAILY_SUBJECTS = 2048
        const val MAX_CANDIDATES = 768
        const val TRIM_TO = 704
    }
}

internal const val DISCOVERY_DAY_MS = 86_400_000L

internal fun interestDecay(elapsedMs: Long, halfLifeDays: Double): Double =
    exp(-ln(2.0) * (elapsedMs.toDouble() / DISCOVERY_DAY_MS) / halfLifeDays)

/** Stable mixing for ephemeral subject sketches and namespaced, content-derived topic IDs. */
internal fun interestHash(value: String): Long {
    var hash = -3750763034362895579L
    for (char in value) hash = (hash xor char.code.toLong()) * 1099511628211L
    hash = (hash xor (hash ushr 30)) * -4658895280553007687L
    hash = (hash xor (hash ushr 27)) * -7723592293110705685L
    return (hash xor (hash ushr 31)) and Long.MAX_VALUE
}
