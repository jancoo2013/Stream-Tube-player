// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal const val HOME_PREFETCH_DISTANCE = 4
internal const val HOME_PAGE_RETRY_MS = 30_000L
internal const val HOME_PAGE_COOLDOWN_MS = 10_000L

/** Retain admitted rows in order; enforce the repeat budget over the whole prefix. */
internal fun appendHomeRows(prefix: List<RecRow>, candidates: List<RecRow>, maxNew: Int): List<RecRow> {
    require(maxNew >= 0)
    val used = hashSetOf<String>()
    val result = mutableListOf<RecRow>()
    var repeats = 0
    fun add(row: RecRow) {
        result.add(row)
        if (row.repeatWatch) repeats++
    }
    for (row in prefix) {
        if (!used.add(row.hit.id())) continue
        if (!row.repeatWatch || repeats < (result.size + 1) / 20) add(row)
    }
    val unique = candidates.filter { used.add(it.hit.id()) }
    val fresh = ArrayDeque(unique.filterNot { it.repeatWatch })
    val repeated = ArrayDeque(unique.filter { it.repeatWatch })
    repeat(maxNew) {
        val next = if (repeats < (result.size + 1) / 20 && repeated.isNotEmpty()) repeated.removeFirst()
            else fresh.removeFirstOrNull() ?: return result
        add(next)
    }
    return result
}

internal fun homeNearEnd(lastVisible: Int, exposed: Int): Boolean =
    exposed > 0 && lastVisible >= (exposed - HOME_PREFETCH_DISTANCE + 1).coerceAtLeast(1)

// An empty admitted feed can also recover automatically under the same retry budget.
internal fun homeNeedsContinuation(lastVisible: Int, exposed: Int, total: Int): Boolean =
    total == 0 || (exposed >= total && homeNearEnd(lastVisible, total))

/** UI-only, activity-scoped. No persistent provider cursors or disk writes. */
internal data class HomeFeedCapture(
    val feed: FeedSnapshot,
    val policy: LearningPolicy,
    val revision: Long,
    val invalidation: Long,
    val viewing: Long,
    val refresh: Int,
    val seenIds: Set<String>
) {
    fun current(library: Library): Boolean =
        policy == library.recPolicy.value && revision == library.revision.value &&
            invalidation == library.homeInvalidation.value && viewing == library.viewingRevision.value
}

internal class HomeFeedSession {
    var capture by mutableStateOf<HomeFeedCapture?>(null)
}

internal suspend fun readHomeCapture(
    library: Library, refresh: Int, rotationTakeoutRevision: Long,
    previousPage: Set<String>, recentRefreshIds: Set<String>,
    retained: HomeFeedCapture? = null, append: Boolean = false
): HomeFeedCapture = library.read {
    val p = policy()
    val old = retained?.takeIf { it.policy == p && it.refresh == refresh }
    val feed = when {
        old != null -> recommendations(retainedHomeRows = old.feed.rows, homeSeenIds = old.seenIds,
            homeAppendLimit = if (append) HOME_REFRESH_PAGE else 0, homeSeed = refresh.toLong())
        rotationTakeoutRevision == p.takeoutRevision && previousPage.isNotEmpty() ->
            homeRefreshRecommendations(previousPage, recentRefreshIds, seed = refresh.toLong())
        else -> recommendations(homeSeed = refresh.toLong())
    }
    HomeFeedCapture(feed, p, library.revision.value, library.homeInvalidation.value,
        library.viewingRevision.value, refresh, old?.seenIds.orEmpty() + feed.rows.map { it.hit.id() })
}
