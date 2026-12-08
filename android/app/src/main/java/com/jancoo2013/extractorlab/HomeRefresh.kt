// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal const val HOME_REFRESH_PAGE = 10
internal const val HOME_REFRESH_MEMORY = 180

internal fun rememberRefreshedIds(history: List<String>, displayed: List<String>): ArrayList<String> =
    ArrayList((history.filterNot { it in displayed } + displayed).distinct().takeLast(HOME_REFRESH_MEMORY))

/**
 * Explicit user refresh, not a learning signal. Rank a pool without the recently
 * presented IDs. Relax older exclusions only when the first page cannot be filled,
 * and re-use the immediately preceding page only when genuinely necessary.
 * Every tier runs the original admission and ranking pipeline.
 */
internal fun LibraryDb.homeRefreshRecommendations(previous: Set<String>, recent: Set<String>,
        now: Long = System.currentTimeMillis()): FeedSnapshot {
    if (previous.isEmpty() && recent.isEmpty()) return recommendations(now = now)
    val fresh = recommendations(now = now, previousPage = previous,
        refreshExcludedIds = previous + recent)
    if (fresh.rows.size >= HOME_REFRESH_PAGE) return fresh
    val different = if ((recent - previous).isEmpty()) fresh else {
        val relaxed = recommendations(now = now, previousPage = previous,
            refreshExcludedIds = previous)
        relaxed.copy(rows = mergeRepeatLimitedRows(fresh.rows + relaxed.rows))
    }
    if (different.rows.size >= HOME_REFRESH_PAGE) return different
    val fallback = recommendations(now = now, previousPage = previous)
    return fallback.copy(rows = mergeRepeatLimitedRows(different.rows + fallback.rows))
}
