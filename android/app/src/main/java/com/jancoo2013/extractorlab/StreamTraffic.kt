// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal enum class StreamKind { VIDEO, AUDIO, COMBINED }

internal data class TrafficSnapshot(
    val foregroundVideo: Long,
    val foregroundAudio: Long,
    val foregroundCombined: Long,
    val backgroundVideo: Long,
    val backgroundAudio: Long,
    val backgroundCombined: Long
)

/** Network payload bytes, not decoded size or total interface traffic.
 * A transfer spanning a visibility transition is accounted for per read. */
internal class StreamTraffic {
    private val bytes = LongArray(6)
    private var background = true

    @Synchronized fun setBackground(value: Boolean) { background = value }

    @Synchronized fun add(kind: StreamKind, count: Int, network: Boolean) {
        if (!network || count <= 0) return
        val index = kind.ordinal + if (background) 3 else 0
        bytes[index] += count.toLong()
    }

    @Synchronized fun totalBytes(): Long = bytes.sum()

    @Synchronized fun snapshot() = TrafficSnapshot(
        bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5]
    )
}

internal object PlaybackTraffic {
    // In memory, process lifetime; no identifiers, URLs or viewing history retained.
    val totals = StreamTraffic()
    const val VIDEO_LOAD_CHECK_BYTES = 256 * 1024
}
