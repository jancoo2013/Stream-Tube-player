// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal data class Segment(val start: Long, val end: Long, val category: String)
internal data class Skip(val start: Long, val end: Long, val from: Long)

internal class SegmentSkipper {
    private var held: Skip? = null
    var last: Skip? = null
        private set

    fun next(segments: List<Segment>, enabled: Set<String>, at: Long, duration: Long): Skip? {
        if (held?.let { at >= it.start && at < it.end } == true) return null
        held = null
        val first = segments.firstOrNull { it.category in enabled && at >= it.start && at < it.end } ?: return null
        var end = first.end
        for (part in segments) {
            if (part.start > end) break
            if (part.category in enabled && part.end > end) end = part.end
        }
        if (duration > 0) end = minOf(end, duration)
        if (end <= at) return null
        return Skip(first.start, end, at).also { held = it; last = it }
    }
    fun undo(): Long? = last?.let { held = it; last = null; it.from }
    fun nextBoundary(segments: List<Segment>, enabled: Set<String>, at: Long): Long? =
        held?.takeIf { at >= it.start && at < it.end }?.end
            ?: segments.firstOrNull { it.category in enabled && it.start > at }?.start
}
