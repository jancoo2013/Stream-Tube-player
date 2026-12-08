// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlin.math.abs
import kotlin.math.roundToLong

internal object SwipeSeek {
    // A full-width gesture moves up to two minutes, or the whole shorter video.
    private const val MAX_SPAN_MS = 120_000L
    enum class Direction { UNDECIDED, HORIZONTAL, OTHER }

    fun direction(dx: Float, dy: Float, threshold: Float): Direction {
        if (maxOf(abs(dx), abs(dy)) < threshold) return Direction.UNDECIDED
        return if (abs(dx) >= threshold && abs(dx) > abs(dy) * 1.35f)
            Direction.HORIZONTAL else Direction.OTHER
    }

    fun target(start: Long, duration: Long, dx: Float, width: Int): Long {
        if (duration <= 0 || width <= 0 || !dx.isFinite()) return start
        val origin = start.coerceIn(0L, duration)
        val fraction = (dx.toDouble() / width).coerceIn(-1.0, 1.0)
        val delta = (fraction * minOf(duration, MAX_SPAN_MS)).roundToLong()
        return if (delta >= 0) origin + minOf(delta, duration - origin)
            else origin - minOf(-delta, origin)
    }
}
