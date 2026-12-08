// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery

import kotlin.math.ln

internal class InterestEvidence(feature: InterestFeature, time: Long) {
    val key = feature.key
    val tokens = key.split(' ')
    var label = feature.label
        private set
    val subjects = SubjectSample()
    var lastTime = time
        private set
    private var lastDay = time / DISCOVERY_DAY_MS
    private var days = 0L
    private var recent = 0.0
    private var longTerm = 0.0
    private var foreground = 0.0
    private var content = 0.0
    private var standalone = 0.0
    private var labelQuality = 0.0
    private var primaryEvidence = 0.0
    private var firstContext = -1L
    private var hasSecondContext = false

    fun add(
        feature: InterestFeature,
        subject: Long,
        context: Long,
        primary: Boolean,
        time: Long,
        amount: Double,
    ) {
        val day = time / DISCOVERY_DAY_MS
        val elapsed = time - lastTime
        val shift = day - lastDay
        days = if (shift >= ACTIVE_WINDOW_DAYS) 1L else ((days shl shift.toInt()) or 1L) and ACTIVE_MASK
        if (elapsed > MAX_SILENCE_MS) {
            subjects.clear()
            firstContext = -1L
            hasSecondContext = false
        }
        if (firstContext < 0) firstContext = context
        if (context != firstContext) hasSecondContext = true
        subjects.add(subject)
        lastDay = day
        lastTime = time
        recent = (recent * interestDecay(elapsed, RECENT_HALF_LIFE) + amount).coerceAtMost(MAX_WEIGHT)
        val longDecay = interestDecay(elapsed, LONG_HALF_LIFE)
        longTerm = (longTerm * longDecay + amount).coerceAtMost(MAX_WEIGHT)
        foreground = (foreground * longDecay + if (feature.foreground) amount else 0.0).coerceAtMost(MAX_WEIGHT)
        content = (content * longDecay + if (feature.content) amount else 0.0).coerceAtMost(MAX_WEIGHT)
        standalone = (standalone * longDecay + if (feature.standalone) amount else 0.0).coerceAtMost(MAX_WEIGHT)

        // A better source can replace a description fragment. Keep the first label at equal quality.
        primaryEvidence = (primaryEvidence * longDecay + if (primary) amount else 0.0).coerceAtMost(MAX_WEIGHT)
        val quality = feature.weight + if (feature.standalone) 0.2 else 0.0
        if (quality > labelQuality) {
            label = feature.label
            labelQuality = quality
        }
    }

    fun retentionScore(now: Long): Double {
        val elapsed = now - lastTime
        return recent * interestDecay(elapsed, RECENT_HALF_LIFE) +
            (0.20 * foreground + 0.10 * standalone + 0.12 * longTerm) * interestDecay(elapsed, LONG_HALF_LIFE)
    }

    fun evaluate(now: Long): RankedInterest? {
        val elapsed = now - lastTime
        if (elapsed > MAX_SILENCE_MS || subjects.size < 2) return null
        val dayShift = now / DISCOVERY_DAY_MS - lastDay
        if (dayShift >= ACTIVE_WINDOW_DAYS) return null
        val active = (days shl dayShift.toInt()) and ACTIVE_MASK
        val activeDays = active.countOneBits()
        if (activeDays < 2) return null
        val fresh = recent * interestDecay(elapsed, RECENT_HALF_LIFE)
        val slowDecay = interestDecay(elapsed, LONG_HALF_LIFE)
        val durable = longTerm * slowDecay
        val titleShare = foreground / longTerm
        val standaloneShare = standalone / longTerm
        if (fresh < 1.3 || (!hasSecondContext && primaryEvidence / longTerm < 0.25) ||
            content / longTerm < 0.55 || (titleShare < 0.20 &&
                (activeDays < 4 || subjects.size < 4 || fresh < 2.2 || standaloneShare < 0.55))
        ) return null
        val span = (Long.SIZE_BITS - active.countLeadingZeroBits() - 1) - active.countTrailingZeroBits()
        val stage = if (subjects.size >= 3 && activeDays >= 3 && span >= 4 && durable >= 3.6) {
            DiscoveredInterest.Stage.PERSISTENT
        } else {
            DiscoveredInterest.Stage.EMERGING
        }
        val evidenceStrength = 0.65 * ln(1.0 + durable) + 0.35 * ln(1.0 + fresh)
        val freshness = (fresh / durable).coerceIn(0.0, 1.0)
        val confidence = ((0.18 * ln(1.0 + subjects.size) + 0.09 * activeDays.coerceAtMost(5) +
            0.11 * titleShare + 0.04 * span.coerceAtMost(5)) * (0.6 + 0.4 * freshness)).coerceIn(0.0, 1.0)
        // Evidence can accumulate for months. Rank primarily by engagement with an explicit decay penalty.
        val boundedRelevance = (fresh / (fresh + 4.5)) * (0.48 + 0.52 * freshness)
        val quality = boundedRelevance * (0.68 + 0.31 * confidence) *
            (0.72 + 0.19 * titleShare + 0.19 * standaloneShare)
        return RankedInterest(this, stage, confidence, boundedRelevance, evidenceStrength, activeDays, quality,
            standaloneShare, titleShare)
    }

    private companion object {
        const val RECENT_HALF_LIFE = 18.0
        const val LONG_HALF_LIFE = 105.0
        const val ACTIVE_WINDOW_DAYS = 56
        const val ACTIVE_MASK = (1L shl ACTIVE_WINDOW_DAYS) - 1
        const val MAX_SILENCE_MS = 180 * DISCOVERY_DAY_MS
        const val MAX_WEIGHT = 96.0
    }
}

internal data class RankedInterest(
    val evidence: InterestEvidence,
    val stage: DiscoveredInterest.Stage,
    val confidence: Double,
    val relevance: Double,
    val strength: Double,
    val activeDays: Int,
    val quality: Double,
    val standaloneShare: Double,
    val titleShare: Double,
) {
    val key get() = evidence.key
    val tokens get() = evidence.tokens
    val subjects get() = evidence.subjects
    val id get() = "dynamic:v1:" + interestHash(key).toString(16)
    val specificity get() = (tokens.size - 1) * 0.045
}

/** Bottom-k sample for overlap and a lower bound on distinct observed subjects. */
internal class SubjectSample {
    private val values = LongArray(24)
    var size: Int = 0
        private set

    fun clear() {
        size = 0
    }

    fun add(value: Long) {
        val found = values.binarySearch(value, fromIndex = 0, toIndex = size)
        if (found >= 0) return
        val index = -found - 1
        if (index == values.size) return
        val targetSize = minOf(values.size, size + 1)
        values.copyInto(values, index + 1, index, targetSize - 1)
        values[index] = value
        size = targetSize
    }

    fun compare(other: SubjectSample): Overlap {
        val cutoff = minOf(samplingCutoff(), other.samplingCutoff())
        var left = 0
        var right = 0
        var shared = 0
        while (left < size && right < other.size && values[left] <= cutoff && other.values[right] <= cutoff) {
            when {
                values[left] < other.values[right] -> left++
                values[left] > other.values[right] -> right++
                else -> {
                    shared++
                    left++
                    right++
                }
            }
        }
        while (left < size && values[left] <= cutoff) left++
        while (right < other.size && other.values[right] <= cutoff) right++
        return Overlap(shared, left, right)
    }

    fun samplingCutoff(): Long = if (size == values.size) values[size - 1] else Long.MAX_VALUE

    data class Overlap(val shared: Int, val left: Int, val right: Int) {
        fun leftCoverage(): Double = if (left > 0) shared.toDouble() / left else 0.0
        fun rightCoverage(): Double = if (right > 0) shared.toDouble() / right else 0.0
    }
}
