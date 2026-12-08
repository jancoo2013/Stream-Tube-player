// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal data class VideoViewport(
    val videoX: Int, val videoY: Int, val videoWidth: Int, val videoHeight: Int,
    val detailsX: Int, val detailsY: Int, val detailsWidth: Int, val detailsHeight: Int
) {
    companion object {
        fun compute(
            width: Int, height: Int, wideThreshold: Int, padding: Int, expanded: Boolean,
            timelineHeight: Int = 0
        ): VideoViewport {
            if (expanded) return VideoViewport(0, 0, width, height, 0, 0, 0, 0)
            if (width > height && width >= wideThreshold && width > 3 * padding && height > 2 * padding) {
                val available = width - 3 * padding
                val videoWidth = (available * .6).toInt()
                val contentHeight = height - 2 * padding
                val videoHeight = (contentHeight - timelineHeight).coerceAtLeast(0)
                return VideoViewport(padding, padding, videoWidth, videoHeight,
                    videoWidth + 2 * padding, padding, available - videoWidth, contentHeight)
            }
            val timeline = timelineHeight.coerceAtMost(height)
            val videoHeight = (width * 9L / 16L).toInt().coerceAtMost(height - timeline)
            val detailsY = videoHeight + timeline
            return VideoViewport(0, 0, width, videoHeight, 0, detailsY, width, height - detailsY)
        }
    }
}
