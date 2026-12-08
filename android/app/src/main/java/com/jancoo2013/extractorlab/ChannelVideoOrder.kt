// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

/**
 * The YouTube Videos tab normally returns newest uploads first. Reorder only when every
 * entry has a trustworthy absolute publication date; approximate or missing dates
 * must not move a potentially newer video behind an older one.
 *
 * Kotlin's stable sorting preserves source order for equal timestamps.
 * VideoPages continues to own pagination and deduplication.
 */
internal object ChannelVideoOrder {
    private val exactDate = Regex("""\d{2}\.\d{2}\.\d{4}""")

    fun newestFirst(videos: List<LabProvider.Hit>): List<LabProvider.Hit> {
        if (videos.any { hit ->
            hit.publishedMs()?.let { it > 0L } != true ||
                !exactDate.matches(hit.date().orEmpty())
        }) return videos
        return videos.sortedWith(compareByDescending<LabProvider.Hit> { it.publishedMs() })
    }
}
