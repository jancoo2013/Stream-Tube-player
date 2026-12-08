// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

/** Progressive streams are separate URLs, so switches require a new media source. */
internal object AdaptiveQuality {
    const val COLD_START_BITS = 500_000L

    fun initialHeight(available: List<Int>, cap: Int, bits: Long, speed: Float,
        streamRates: Map<Int, Long> = emptyMap()): Int? {
        val heights = available.filter { it > 0 }.sorted()
        return heights.lastOrNull {
            it <= cap && bits >= (streamRates[it] ?: requiredBits(it)) * speed.toDouble() * 1.3
        } ?: heights.firstOrNull()
    }

    fun requiredBits(height: Int): Long = when {
        height <= 144 -> 180_000L
        height <= 240 -> 350_000L
        height <= 360 -> 650_000L
        height <= 480 -> 1_100_000L
        height <= 720 -> 2_200_000L
        height <= 1080 -> 4_200_000L
        height <= 1440 -> 8_000_000L
        else -> 16_000_000L
    }

    fun target(current: Int, available: List<Int>, cap: Int, measuredBits: Long?,
        bufferingMs: Long, bufferMs: Long, healthyMs: Long, sinceSwitchMs: Long,
        speed: Float, window: BufferWindow.Sample? = null, streamRates: Map<Int, Long> = emptyMap(),
        allowFastFill: Boolean = false, afterUpgrade: Boolean = false): Int {
        fun demand(height: Int) = streamRates[height] ?: requiredBits(height)
        if (current <= 0) return current
        val heights = available.filter { it > 0 }.distinct().sorted()
        val rate = speed.toDouble()
        if (sinceSwitchMs >= 4_000L && current > cap)
            return heights.lastOrNull { it <= cap } ?: heights.firstOrNull() ?: current
        // A loader receiving no payload cannot benefit from reopening another URL.
        // Leave transport retries and the watchdog on the current source.
        if (window?.bits == 0L && bufferingMs > 0) return current
        // In-flight reads see a bandwidth collapse before a long progressive request completes.
        val currentDemand = demand(current) * rate
        val imminentUnderrun = afterUpgrade && sinceSwitchMs < 8_000L && window != null &&
            window.bits > 0 && window.bits < currentDemand * .5 && window.untilEmptyMs < 5_000
        val distressed = window != null && window.bits > 0 && window.bits < currentDemand &&
            (imminentUnderrun || (window.untilEmptyMs < 16_000 && window.previousDrain) || bufferingMs >= 2_000)
        val bits = if (distressed) window!!.bits else measuredBits
        val weak = bits != null && bits < currentDemand * .95
        val mayDrop = imminentUnderrun || sinceSwitchMs >= if (distressed) 4_000L else 8_000L
        if (mayDrop && (distressed || bufferingMs >= 6_000L || (bufferMs < 5_000L && weak))) {
            val lower = heights.filter { it < current }
            if (bits == null) return lower.lastOrNull() ?: current
            val sustainable = lower.lastOrNull { bits >= demand(it) * rate * 1.3 }
            return sustainable ?: lower.firstOrNull() ?: current
        }
        if (window == null || healthyMs <= 0L || bufferingMs > 0L ||
            bufferMs < 8_000L * rate || window.bufferGrowthMs < 0 || window.upgradePressure) return current

        // The first low rendition can fill nearly the whole queue before four samples
        // arrive. Allow this once, with extra bitrate headroom and a large observed fill.
        val fillBits = if (allowFastFill && bufferMs >= 38_000L * rate) when {
            window.bufferGrowthMs >= 20_000L * rate -> window.bits
            window.bufferGrowthMs >= 6_000L * rate && window.fillGrowthMs >= 35_000L * rate -> window.fillBits
            else -> 0L
        } else 0L
        val budget = maxOf(window.upgradeBits / 1.5, fillBits / 1.9)
        return heights.lastOrNull { it > current && it <= cap && budget >= demand(it) * rate } ?: current
    }
}

/** Samples wall-clock goodput across both media requests, including download pauses.
 * Use it to predict starvation only while the forward queue is actually shrinking. */
internal class BufferWindow {
    data class Sample(val bits: Long, val untilEmptyMs: Long, val recentPressure: Boolean,
        val upgradeBits: Long, val previousDrain: Boolean, val bufferGrowthMs: Long, val upgradePressure: Boolean,
        val fillBits: Long, val fillGrowthMs: Long)
    private var time = -1L
    private var bytes = 0L
    private var buffer = 0L
    private var fillElapsed = 0L
    private var fillBytes = 0L
    private var fillGrowth = 0L

    // Four polling windows cover an eight-second bandwidth oscillation. Idle periods
    // carry no evidence to justify a costly progressive source replacement.
    private val recentBits = LongArray(4)
    private var cursor = 0
    private var draining = false
    private var lastPressure = -100_000L

    fun reset() { time = -1L; recentBits.fill(0); cursor = 0; draining = false; fillElapsed = 0L }

    fun newItem() { reset(); lastPressure = -100_000L }

    fun observe(now: Long, totalBytes: Long, bufferMs: Long): Sample? {
        val elapsed = now - time
        val drained = buffer - bufferMs
        val delta = totalBytes - bytes
        val valid = time >= 0 && elapsed in 1_000..4_000 && delta >= 0
        time = now
        bytes = totalBytes
        buffer = bufferMs
        if (!valid) { recentBits.fill(0); draining = false; fillElapsed = 0L; return null }
        val untilEmpty = if (drained > 0) bufferMs * elapsed / drained else Long.MAX_VALUE
        if (untilEmpty < 16_000) lastPressure = now
        val bits = delta * 8_000 / elapsed
        recentBits[cursor] = bits
        cursor = (cursor + 1) % recentBits.size
        val previousDrain = draining
        draining = drained > 0 && bits > 0
        val filling = drained < 0 && delta > 0
        val twoWindows = filling && fillElapsed > 0L
        val combinedBits = if (twoWindows) (delta + fillBytes) * 8_000L / (elapsed + fillElapsed) else 0L
        val combinedGrowth = if (twoWindows) fillGrowth - drained else 0L
        fillElapsed = if (filling) elapsed else 0L
        fillBytes = delta
        fillGrowth = -drained
        return Sample(bits, untilEmpty, now - lastPressure < 60_000, recentBits.min(), previousDrain,
            -drained, now - lastPressure < 8_000, combinedBits, combinedGrowth)
    }
}
