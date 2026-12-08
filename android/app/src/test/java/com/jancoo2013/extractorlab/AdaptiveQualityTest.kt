package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveQualityTest {
    private val heights = listOf(144, 360, 480, 720, 1080, 1440)
    private fun target(current: Int = 1080, bits: Long? = null, buffering: Long = 0,
        buffer: Long = 0, healthy: Long = 0, elapsed: Long = 10_000,
        cap: Int = 1080, speed: Float = 1f, choices: List<Int> = heights) =
        AdaptiveQuality.target(current, choices, cap, bits, buffering, buffer, healthy, elapsed, speed)

    @Test fun startupFitsBandwidthSpeedAndCap() {
        val available = listOf(144, 240, 360, 720, 1080)
        val cold = AdaptiveQuality.COLD_START_BITS
        assertEquals(240, AdaptiveQuality.initialHeight(available, 1080, cold, 1f))
        assertEquals(144, AdaptiveQuality.initialHeight(available, 1080, cold, 2f))
        assertEquals(360, AdaptiveQuality.initialHeight(available, 360, 5_000_000, 1f))
        assertEquals(144, AdaptiveQuality.initialHeight(available, 1080, 100_000, 1f))
        assertEquals(360, AdaptiveQuality.initialHeight(available, 1080, cold, 1f, mapOf(360 to 300_000L)))
    }

    @Test fun weakConnectionDropsToSustainableRung() {
        assertEquals(360, target(bits = 1_000_000, buffer = 3_000))
        assertEquals(720, target(buffering = 6_000))
        assertEquals(144, target(bits = 150_000, buffering = 6_000))
        assertEquals(1080, target(bits = 500_000, elapsed = 3_000))
        assertEquals(144, target(current = 144, buffering = 10_000))
    }

    @Test fun upgradesRequirePayloadHeadroomAndPlayableBufferAndCanSkipRungs() {
        val window = BufferWindow()
        window.observe(0, 0, 0)
        for (i in 1L..3L) window.observe(2_000L * i, 2_500_000L * i, 5_000L * i)
        val sample = window.observe(8_000L, 10_000_000L, 20_000L)
        fun upgrade(healthy: Long = 7_000, buffer: Long = 20_000, cap: Int = 1080, speed: Float = 1f,
            evidence: BufferWindow.Sample? = sample, rates: Map<Int, Long> = emptyMap()) =
            AdaptiveQuality.target(480, heights, cap, 10_000_000L, 0, buffer, healthy, 8_000L, speed, evidence, rates)
        assertEquals(1080, upgrade())
        assertEquals(480, upgrade(healthy = 0))
        assertEquals(480, upgrade(buffer = 3_000))
        assertEquals(720, upgrade(cap = 720))
        assertEquals(480, upgrade(cap = 480))
        assertEquals(480, upgrade(evidence = null))
        assertEquals(720, upgrade(speed = 2f))
        assertEquals(720, upgrade(rates = mapOf(1080 to 7_000_000L)))
        val draining = window.observe(10_000L, 12_500_000L, 19_000L)
        assertEquals(480, upgrade(evidence = draining))
    }

    @Test fun aLargeFirstFillCanUpgradeBeforeTheLowQualityBufferGoesIdle() {
        val window = BufferWindow()
        window.observe(0, 0, 0)
        val sample = window.observe(2_000L, 2_125_000L, 48_000L)
        fun upgrade(firstSource: Boolean) = AdaptiveQuality.target(240, listOf(240, 360, 480, 720, 1080),
            1080, null, 0, 48_000L, 1_750L, 2_000L, 1f, sample, allowFastFill = firstSource)
        assertEquals(1080, upgrade(true))
        assertEquals(240, upgrade(false))
    }

    @Test fun sparseRungsAndCeiling() {
        assertEquals(360, target(choices = listOf(360, 1080), buffering = 8_000))
        assertEquals(720, target(current = 1080, cap = 720))
        assertEquals(1080, target(choices = listOf(1080), buffering = 8_000))
    }

    @Test fun fallingBufferUsesInflightPayloadDespiteStaleHighEstimate() {
        val window = BufferWindow()
        window.observe(0, 0, 11_500)
        window.observe(2_000, 200_000, 10_000)
        val sample = window.observe(4_000, 400_000, 8_500)
        assertEquals(800_000L, sample!!.bits)
        assertEquals(144, AdaptiveQuality.target(1080, heights, 1080, 12_000_000,
            0, 8_500, 4_000, 4_000, 1.5f, sample))
        window.reset()
        org.junit.Assert.assertNull(window.observe(6_000, 900_000, 0))
    }

    @Test fun severeCollapseCanAbortAnUpgradeBeforeTheBufferRunsOut() {
        val window = BufferWindow()
        window.observe(0, 0, 4_500L)
        val sample = window.observe(2_000L, 100_000L, 1_500L)
        assertEquals(144, AdaptiveQuality.target(1080, heights, 1080, 12_000_000L,
            0, 1_500L, 2_000L, 2_000L, 1f, sample, afterUpgrade = true))
    }

    @Test fun noPayloadDuringAnOutageLeavesTheSourceWithNativeRecovery() {
        val window = BufferWindow()
        window.observe(0, 1_000, 0)
        assertEquals(1080, AdaptiveQuality.target(1080, heights, 1080, 400_000, 10_000,
            0, 0, 12_000, 1f, window.observe(2_000, 1_000, 0)))
    }
}
