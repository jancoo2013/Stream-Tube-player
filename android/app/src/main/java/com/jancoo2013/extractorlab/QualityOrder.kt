// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal object QualityOrder {
    private val resolution = Regex("^(\\d+)p")
    fun height(label: String): Int = resolution.find(label.trim())?.groupValues?.get(1)?.toIntOrNull() ?: 0

    // Highest reported quality up to 1080p; if unavailable use the lowest
    // higher resolution, then the first unknown label. Never invent a stream.
    fun defaultIndex(labels: List<String>, maxHeight: Int = 1080): Int {
        val known = labels.indices.filter { height(labels[it]) > 0 }
        val capped = known.filter { height(labels[it]) <= maxHeight }
        return capped.maxByOrNull { height(labels[it]) }
            ?: known.minByOrNull { height(labels[it]) }
            ?: if (labels.isEmpty()) -1 else 0
    }
}
