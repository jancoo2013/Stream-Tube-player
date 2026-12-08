// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic fake transport and media queues for policy comparisons.
 * The production quality selector is called unchanged. READY is a buffer threshold,
 * with no renderer, codec, TCP, or Android LoadControl involved.
 */
class PoorNetworkProfilesTest {
    private data class Link(val kbps: Int, val openMs: Long = 100, val timesOut: Boolean = false)
    private enum class Profile {
        A_STABLE, B_LOW, C_COLLAPSE, D_LATENCY, E_TIMEOUTS, F_OUTAGE, G_ALTERNATING;

        fun link(ms: Long): Link = when (this) {
            A_STABLE -> Link(12_000)
            B_LOW -> Link(950, 300)
            C_COLLAPSE -> if (ms in 20_000L..<80_000L) Link(925, 300) else Link(12_000)
            D_LATENCY -> Link(listOf(1_400, 3_500, 1_800, 8_000)[(ms / 3_000 % 4).toInt()], 1_100)
            E_TIMEOUTS -> if (ms % 24_000 in 12_000L..<22_000L) Link(0, 450, timesOut = true) else Link(5_500, 450)
            F_OUTAGE -> if (ms in 30_000L..<38_000L) Link(0, 550) else Link(6_000, 250)
            G_ALTERNATING -> if (ms % 8_000 < 4_000) Link(9_000, 100) else Link(950, 500)
        }
    }

    private enum class Mode(val speed: Float, val split: Boolean, val automatic: Boolean) {
        AUTO_MUXED(1f, false, true),
        AUTO_SPLIT(1f, true, true),
        AUTO_SPLIT_FAST(1.5f, true, true),
        MANUAL_SPLIT(1f, true, false)
    }

    private enum class Policy(
        val estimateAgeMs: Long = 20_000,
        val earlyDrop: Boolean = false,
        val startMs: Long = 1_000,
        val resumeMs: Long = 2_000,
        val minMs: Long = 50_000
    ) {
        BASELINE, FIXED_50S,
        ESTIMATE_10S(estimateAgeMs = 10_000),
        DROP_GUARD_4S(earlyDrop = true),
        START_500MS(startMs = 500),
        REBUFFER_1S(resumeMs = 1_000),
        MIN_BUFFER_20S(minMs = 20_000)
    }

    private data class Tick(
        val ms: Long,
        val bufferMs: Long,
        val estimateKbps: Int?,
        val estimateAgeMs: Long?,
        val height: Int,
        val newHeight: Int?,
        val transportRetry: Boolean
    )

    private data class Result(
        val readyMs: Long?,
        val stalls: List<Long>,
        val audioGapMs: Long,
        val firstDownMs: Long?,
        val switches: Int,
        val reversals: Int,
        val reconnects: Int,
        val timeouts: Int,
        val maxPayloadBytes: Long,
        val sustainableAtMs: Long?,
        val playingMsByHeight: Map<Int, Long>,
        val trace: List<Tick>
    )

    @Test fun deterministicPolicyComparison() {
        val modes = Mode.entries
        for (profile in Profile.entries) {
            for (mode in modes) {
                for (policy in Policy.entries) {
                    val runs = List(4) { phase -> runProfile(profile, mode, policy, phase * 250L) }
                    assertTrue(runs.all { it.readyMs != null && it.trace.size == 60 })
                    assertTrue(runs.all { it.maxPayloadBytes > 0 && it.reconnects >= it.switches })
                    if (!mode.automatic) assertTrue(runs.all { it.switches == 0 })
                    if (profile == Profile.A_STABLE && mode.speed == 1f) {
                        assertTrue(runs.all { it.stalls.isEmpty() && it.switches == 0 && it.timeouts == 0 })
                    }
                    if (policy == Policy.BASELINE && mode == Mode.AUTO_SPLIT) {
                        if (profile == Profile.B_LOW) assertTrue(runs.all { it.stalls.isEmpty() && it.switches == 1 })
                        if (profile == Profile.F_OUTAGE) assertTrue(runs.all { it.stalls.isEmpty() && it.switches == 0 })
                    }
                    if (policy == Policy.BASELINE && profile == Profile.C_COLLAPSE && mode == Mode.AUTO_SPLIT) {
                        assertEquals(runs.first(), runProfile(profile, mode, policy, 0))
                        println("COLLAPSE_TRACE " + runs.first().trace.joinToString())
                    }
                    if (policy == Policy.BASELINE) {
                        println("PLAY_TIME_MS,$profile,$mode," + runs.first().playingMsByHeight.keys.joinToString(",") { h ->
                            "$h=" + runs.sumOf { it.playingMsByHeight.getValue(h) }
                        })
                    }
                    println(listOf(
                        profile, mode, policy, runs.size,
                        runs.sumOf { checkNotNull(it.readyMs) }, runs.sumOf { it.stalls.size },
                        runs.sumOf { it.stalls.sum() }, runs.maxOf { it.stalls.maxOrNull() ?: 0L },
                        runs.sumOf { it.audioGapMs }, runs.mapNotNull { it.firstDownMs }.average(),
                        runs.sumOf { it.switches }, runs.sumOf { it.reversals },
                        runs.sumOf { it.reconnects }, runs.sumOf { it.timeouts },
                        runs.maxOf { it.maxPayloadBytes }
                    ).joinToString(",", prefix = "PERF_PROFILE,"))
                }
            }
        }
    }

    @Test fun startupComparisonAgainstBuild36() {
        val heights = listOf(240, 360, 480, 720, 1080)
        val oldHeight = heights[QualityOrder.defaultIndex(heights.map { "${it}p" })]
        val newHeight = checkNotNull(AdaptiveQuality.initialHeight(heights, 1080, AdaptiveQuality.COLD_START_BITS, 1f))
        val profiles = mapOf<String, (Long) -> Link>(
            "cold-fast" to Profile.A_STABLE::link,
            "slow" to Profile.B_LOW::link,
            "early-collapse" to { time -> if (time < 2_000L) Link(8_000) else Link(480, 300) }
        )
        for ((name, link) in profiles) {
            val before = runProfile(Profile.B_LOW, Mode.AUTO_SPLIT, Policy.BASELINE, 0, oldHeight, link)
            val after = runProfile(Profile.B_LOW, Mode.AUTO_SPLIT, Policy.BASELINE, 0, newHeight, link)
            val beforeReady = checkNotNull(before.readyMs)
            val afterReady = checkNotNull(after.readyMs)
            assertTrue(name, afterReady <= beforeReady)
            assertEquals(name, 0L, after.stalls.firstOrNull() ?: 0L)
            val changes = after.trace.filter { it.ms <= 30_000L && it.newHeight != null }
            if (name == "cold-fast") {
                // PLAY-04B allows one direct upgrade on a confirmed fast link.
                assertTrue(name, changes.size <= 1 && changes.all { it.newHeight == 1080 })
            } else {
                assertEquals(name, 0, changes.size)
            }
            println("PLAY04A,$name,build36,$oldHeight,$beforeReady,${before.stalls.firstOrNull() ?: 0}," +
                before.trace.count { it.ms <= 30_000L && it.newHeight != null })
            println("PLAY04A,$name,fast-start,$newHeight,$afterReady,${after.stalls.firstOrNull() ?: 0}," +
                after.trace.count { it.ms <= 30_000L && it.newHeight != null })
        }
    }

    @Test fun recoveryProfilesMeasureTheCostOfProgressiveUpgrades() {
        // All scenarios use the same 240p cold start as PLAY-04A.
        val fast = runRecovery("fast", 1080) { Link(12_000) }
        val medium = runRecovery("medium", 1080) { Link(6_800) }
        val slow = runRecovery("slow", 240) { Link(450, 300) }
        val recovery = runRecovery("sudden-recovery", 1080, afterMs = 12_000L) {
            if (it < 12_000L) Link(450, 300) else Link(12_000)
        }
        val collapse = runRecovery("sudden-collapse", 240, afterMs = 4_000L) {
            if (it < 4_000L) Link(12_000) else Link(480, 300)
        }
        val fluctuating = runRecovery("repeated-fluctuations", 240, afterMs = 4_000L) {
            if (it % 8_000L < 4_000L) Link(7_000) else Link(480, 300)
        }
        assertTrue(checkNotNull(fast.sustainableAtMs) <= 10_000L)
        assertEquals(1, fast.switches)
        assertTrue(checkNotNull(medium.sustainableAtMs) <= 22_000L)
        assertTrue(medium.switches <= 2)
        assertEquals(slow.readyMs, slow.sustainableAtMs)
        assertEquals(0, slow.switches)
        assertTrue(checkNotNull(recovery.sustainableAtMs) <= 22_000L)
        assertEquals(1, recovery.switches)
        assertTrue(checkNotNull(collapse.sustainableAtMs) <= 22_000L)
        assertTrue(collapse.switches <= 2)
        assertTrue(collapse.stalls.isEmpty())
        assertTrue(fluctuating.reversals <= 1 && fluctuating.switches <= 2 && fluctuating.stalls.isEmpty())
    }

    private fun runRecovery(name: String, height: Int, afterMs: Long = 0L, link: (Long) -> Link): Result =
        runProfile(Profile.B_LOW, Mode.AUTO_SPLIT, Policy.BASELINE, 0, 240, link, height, afterMs).also {
            println("PLAY04B,$name,${it.readyMs},${it.stalls.sum()},${it.audioGapMs},${it.sustainableAtMs},${it.switches}")
        }

    private fun runProfile(profile: Profile, mode: Mode, policy: Policy, phase: Long,
        initialHeight: Int = 1080, linkAt: (Long) -> Link = profile::link,
        sustainableHeight: Int? = null, qualityMeasurementAfterMs: Long = 0L): Result {
        val heights = listOf(240, 360, 480, 720, 1080)
        val stalls = mutableListOf<Long>()
        val trace = mutableListOf<Tick>()
        var height = initialHeight
        var videoMs = 0.0
        var audioMs = 0.0
        var openingUntil = linkAt(phase).openMs
        var readyMs: Long? = null
        var bufferingFrom = 0L
        var playing = false
        var refill = true
        var afterUnderrun = false
        var healthyFrom = 0L
        var networkStallFrom: Long? = null
        var audioGapMs = 0L
        var firstDownMs: Long? = null
        var lastSwitch = 0L
        var lastDirection = 0
        var switches = 0
        var reversals = 0
        var timeouts = 0
        var reconnects = 0
        var maxPayloadBytes = 0L
        var sustainableAtMs: Long? = null
        var estimateAt: Long? = null
        var estimateKbps: Int? = null
        var timeoutFrom: Long? = null
        val window = BufferWindow()
        var receivedBytes = 0L
        var reserveUntil = 0L
        val playingMsByHeight = heights.associateWith { 0L }.toMutableMap()
        val step = 250L
        if (sustainableHeight != null) window.observe(0, 0, 0)

        for (now in step..120_000L step step) {
            val link = linkAt(now + phase)
            val videoKbps = AdaptiveQuality.requiredBits(height) / 1000.0 - if (mode.split) 128 else 0
            val audioKbps = 128
            val mediaStep = step * mode.speed
            val bufferMs = if (mode.split) minOf(videoMs, audioMs) else videoMs
            val maxMs = if (policy != Policy.FIXED_50S && mode.automatic && now < reserveUntil) 75_000.0 else 50_000.0
            if (bufferMs < policy.minMs) refill = true
            if (bufferMs >= maxMs) refill = false

            // Approximate long progressive transfers by publishing sparse completed samples.
            // C deliberately holds an older estimate through the first 30 seconds of the collapse.
            val samplePeriod = if (profile == Profile.C_COLLAPSE && now in 20_000L..<50_000L) 50_000L else 4_000L
            if (refill && link.kbps > 0 && now % samplePeriod == 0L) {
                estimateAt = now
                estimateKbps = link.kbps
            }
            var retried = false
            if (refill && link.timesOut) {
                if (timeoutFrom == null) timeoutFrom = now
                if (now - checkNotNull(timeoutFrom) + step == 10_000L) {
                    timeouts++
                    reconnects++
                    retried = true
                    openingUntil = now + link.openMs
                    timeoutFrom = now + step
                }
            } else timeoutFrom = null

            if (refill && now >= openingUntil) {
                receivedBytes += link.kbps * step / 8
                // On split streams reserve a share of the outstanding transfer for audio.
                val audioShare = if (mode.split) maxOf(.10, audioKbps / (audioKbps + videoKbps)) else 0.0
                videoMs = minOf(maxMs, videoMs + link.kbps * (1 - audioShare) * step / videoKbps)
                if (mode.split) audioMs = minOf(maxMs, audioMs + link.kbps * audioShare * step / audioKbps)
            }
            maxPayloadBytes = maxOf(maxPayloadBytes, (videoMs * videoKbps + audioMs * audioKbps).roundToLong() / 8)
            val available = if (mode.split) minOf(videoMs, audioMs) else videoMs
            if (playing && available < mediaStep) {
                playing = false
                afterUnderrun = true
                bufferingFrom = now
                networkStallFrom = now
            }
            val thresholdMs = if (afterUnderrun) policy.resumeMs else policy.startMs
            if (!playing && available >= thresholdMs * mode.speed) {
                playing = true
                healthyFrom = now
                if (readyMs == null) readyMs = now
                networkStallFrom?.let { stalls += now - it }
                networkStallFrom = null
            }
            if (playing) {
                if (sustainableAtMs == null && height == sustainableHeight && now >= qualityMeasurementAfterMs)
                    sustainableAtMs = now
                playingMsByHeight[height] = playingMsByHeight.getValue(height) + step
                videoMs = (videoMs - mediaStep).coerceAtLeast(0.0)
                if (mode.split) audioMs = (audioMs - mediaStep).coerceAtLeast(0.0)
            } else if (readyMs != null) audioGapMs += step

            if (now % 2_000 != 0L) continue
            val occupancy = (if (mode.split) minOf(videoMs, audioMs) else videoMs).roundToLong()
            val age = estimateAt?.let { now - it }
            val estimateBits = estimateKbps?.times(1000L)?.takeIf { age != null && age <= policy.estimateAgeMs }
            val elapsed = now - lastSwitch
            val sample = window.observe(now, receivedBytes, occupancy)
            if (sample != null && sample.untilEmptyMs < 16_000) reserveUntil = now + 60_000
            val target = if (mode.automatic && link.kbps > 0) AdaptiveQuality.target(
                height, heights, 1080, estimateBits, if (playing) 0 else now - bufferingFrom,
                occupancy, if (playing) now - healthyFrom else 0,
                if (policy.earlyDrop && elapsed in 4_000L..<8_000L) 8_000L else elapsed, mode.speed, sample,
                allowFastFill = sustainableHeight != null && switches == 0, afterUpgrade = lastDirection > 0
            ) else height
            trace += Tick(now, occupancy, estimateKbps, age, height, target.takeUnless { it == height }, retried)
            if (target != height) {
                if (target != sustainableHeight) sustainableAtMs = null
                val direction = target.compareTo(height)
                if (lastDirection != 0 && direction != lastDirection) reversals++
                if (direction < 0 && firstDownMs == null) firstDownMs = now
                lastDirection = direction
                height = target
                estimateAt = null
                window.reset()
                lastSwitch = now
                switches++
                reconnects++
                videoMs = 0.0
                audioMs = 0.0
                playing = false
                afterUnderrun = false
                refill = true
                bufferingFrom = now
                openingUntil = now + link.openMs
            }
        }
        networkStallFrom?.let { stalls += 120_000L - it + step }
        return Result(readyMs, stalls, audioGapMs, firstDownMs, switches, reversals, reconnects, timeouts,
            maxPayloadBytes, sustainableAtMs, playingMsByHeight, trace)
    }
}
