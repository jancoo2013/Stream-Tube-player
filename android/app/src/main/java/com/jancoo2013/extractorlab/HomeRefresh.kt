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
        now: Long = System.currentTimeMillis(), seed: Long = 0,
        impressionIds: Set<String> = previous, saturationInput: HomeSaturationInput? = null,
        pinned: List<RecRow> = emptyList(), seen: Set<String> = emptySet()): FeedSnapshot {
    val pinnedIds = pinned.mapTo(hashSetOf()) { it.hit.id() }
    fun rank(excluded: Set<String>) = recommendations(now = now, previousPage = impressionIds, homeSeed = seed,
        refreshExcludedIds = excluded - pinnedIds, saturationInput = saturationInput,
        retainedHomeRows = pinned, homeSeenIds = seen, homeAppendLimit = HOME_REFRESH_PAGE + HOME_RESERVE)
    fun combine(first: FeedSnapshot, next: FeedSnapshot): FeedSnapshot {
        val prefix = next.rows.takeWhile { it.hit.id() in pinnedIds }
        return next.copy(rows = appendHomeRows(prefix, first.rows + next.rows, HOME_REFRESH_PAGE + HOME_RESERVE))
    }
    val fresh = rank(previous + recent)
    if (fresh.rows.size >= HOME_REFRESH_PAGE || previous.isEmpty() && recent.isEmpty()) return fresh
    val different = if ((recent - previous).isEmpty()) fresh else combine(fresh, rank(previous))
    if (different.rows.size >= HOME_REFRESH_PAGE || previous.isEmpty()) return different
    return combine(different, rank(emptySet()))
}

internal data class HomeRefreshNovelty(val replacements: Int, val target: Int)

internal fun homeRefreshNovelty(previous: Set<String>, rows: List<RecRow>): HomeRefreshNovelty =
    HomeRefreshNovelty(rows.take(HOME_REFRESH_PAGE).count { it.hit.id() !in previous }, HOME_REFRESH_PAGE)
