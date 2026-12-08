// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.BandwidthMeter

/** Feed the same segment selector that handles native retries. A transient ceiling
 * only lowers its estimate and expires when no fresh starvation signal arrives. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class InFlightBandwidthMeter(private val delegate: BandwidthMeter) : BandwidthMeter by delegate {
    private data class Limit(val bits: Long, val expires: Long)
    @Volatile private var limit: Limit? = null
    @Volatile private var startupBits: Long? = null

    fun limit(bits: Long, now: Long) { limit = Limit(bits, now + 8_000) }
    fun reset(initialBits: Long?) {
        startupBits = initialBits
        limit = null
    }
    fun finishStartup() { startupBits = null }

    override fun getBitrateEstimate(): Long {
        val normal = minOf(delegate.bitrateEstimate, startupBits ?: Long.MAX_VALUE)
        val current = limit ?: return normal
        return if (SystemClock.elapsedRealtime() < current.expires) minOf(normal, current.bits) else normal
    }
}
