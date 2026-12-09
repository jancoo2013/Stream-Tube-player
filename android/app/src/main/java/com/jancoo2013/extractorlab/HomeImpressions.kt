// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal const val HOME_IMPRESSION_SAMPLE_MS = 100L
internal const val HOME_IMPRESSION_DWELL_MS = 750L
private const val MAX_SAMPLE_GAP_MS = 250L
private const val IMPRESSION_WINDOW_MS = 30 * 60_000L
private const val MAX_IMPRESSIONS = 512

/** At least half of the card, or half of the viewport for an oversized card. */
internal fun qualifiesHomeImpression(offset: Int, size: Int, start: Int, end: Int): Boolean {
    if (size <= 0 || end <= start) return false
    val visible = (minOf(offset.toLong() + size, end.toLong()) -
        maxOf(offset.toLong(), start.toLong())).coerceAtLeast(0)
    return visible * 2 >= minOf(size.toLong(), end.toLong() - start)
}

internal data class VisibleHomeCard(val videoId: String, val channelId: String?,
    val title: String? = null, val broadTopic: String? = null)
internal data class HomeImpression(
    val videoId: String, val channelId: String?, val generation: Int,
    val firstSeenAt: Long, val lastSeenAt: Long, val dwellMs: Long,
    val title: String? = null, val broadTopic: String? = null
)

/** Activity-local presentation telemetry, never watch/rejection evidence. Main-thread only.
 * One impression per ID per refresh; revisiting extends the longest continuous dwell.
 * Monotonic timestamps are valid only within this in-memory session.
 */
internal class HomeImpressions {
    private var scope: Any? = null
    private var generation: Int? = null
    private var lastSample: Long? = null
    private val starts = mutableMapOf<String, Long>()
    private val records = linkedMapOf<Pair<Int, String>, HomeImpression>()

    fun setScope(value: Any?): Boolean {
        if (scope == value) return false
        scope = value
        records.clear()
        pause()
        return true
    }

    fun pause() {
        starts.clear()
        lastSample = null
        generation = null
    }

    fun sample(refresh: Int, now: Long, cards: List<VisibleHomeCard>) {
        if (scope == null) return
        val previous = lastSample
        if (generation != refresh || previous == null || now < previous ||
            now - previous > MAX_SAMPLE_GAP_MS) starts.clear()
        generation = refresh
        lastSample = now
        val unique = cards.distinctBy { it.videoId }
        val ids = unique.mapTo(hashSetOf()) { it.videoId }
        starts.keys.retainAll(ids)
        prune(now)
        for (card in unique) {
            val start = starts.getOrPut(card.videoId) { now }
            val dwell = now - start
            if (dwell < HOME_IMPRESSION_DWELL_MS) continue
            val key = refresh to card.videoId
            val old = records.remove(key)
            records[key] = HomeImpression(card.videoId, card.channelId ?: old?.channelId,
                refresh, old?.firstSeenAt ?: start, now, maxOf(old?.dwellMs ?: 0L, dwell),
                card.title, card.broadTopic)
        }
        while (records.size > MAX_IMPRESSIONS) records.remove(records.keys.first())
    }

    private fun prune(now: Long) {
        records.entries.removeAll { now - it.value.lastSeenAt > IMPRESSION_WINDOW_MS }
    }

    fun recent(now: Long): List<HomeImpression> {
        prune(now)
        return records.values.toList()
    }

    fun saturationInput(expectedScope: Any, now: Long): HomeSaturationInput? {
        if (scope != expectedScope) return null
        val impressions = recent(now)
        return impressions.takeIf { it.isNotEmpty() }?.let { HomeSaturationInput(now, it) }
    }

    fun recentIds(expectedScope: Any?, now: Long): Set<String> =
        if (expectedScope == null || scope != expectedScope) emptySet()
        else recent(now).mapTo(linkedSetOf()) { it.videoId }
}
