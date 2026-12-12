// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.os.SystemClock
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

internal fun homeNearEnd(lastVisible: Int, exposed: Int, prefetchDistance: Int = HOME_PREFETCH_DISTANCE): Boolean =
    exposed > 0 && lastVisible >= (exposed - prefetchDistance + 1).coerceAtLeast(1)

// An empty admitted feed can also recover automatically under the same retry budget.
internal fun homeNeedsContinuation(lastVisible: Int, exposed: Int, total: Int,
                                   prefetchDistance: Int = HOME_PREFETCH_DISTANCE): Boolean =
    total == 0 || (exposed >= total && homeNearEnd(lastVisible, total, prefetchDistance))

/** UI-only, activity-scoped. No persistent provider cursors or disk writes. */
internal data class HomeFeedCapture(
    val feed: FeedSnapshot,
    val policy: LearningPolicy,
    val revision: Long,
    val invalidation: Long,
    val viewing: Long,
    val refresh: Int,
    val seenIds: Set<String>,
    val sessionRevision: Long = 0,
    val sessionRecheckAt: Long? = null,
    val feedbackRevision: Long = 0,
    val saturationApplied: Boolean = false
) {
    fun needsSessionRerank(revision: Long, now: Long = System.currentTimeMillis()): Boolean =
        sessionRevision != revision || (sessionRecheckAt != null && now >= sessionRecheckAt)

    fun current(library: Library): Boolean =
        policy == library.recPolicy.value && revision == library.revision.value &&
            invalidation == library.homeInvalidation.value && viewing == library.viewingRevision.value &&
            sessionRevision == library.sessionRevision.value && feedbackRevision == library.feedback.value.revision
}

internal data class HomeScrollAnchor(val refresh: Int, val videoId: String, val index: Int, val offset: Int)

internal class HomeFeedSession(
    val fetchPage: suspend (String, org.schabi.newpipe.extractor.Page?) -> LabProvider.SearchResult = ::discover
) {
    fun reusable(library: Library, refresh: Int) = capture?.takeIf {
        it.refresh == refresh && it.current(library) && !it.needsSessionRerank(library.sessionRevision.value)
    }

    var capture by mutableStateOf<HomeFeedCapture?>(null)
    // Structural exposure protects the scroll prefix even for fleeting visibility.
    val exposed = mutableSetOf<String>()
    var scrollAnchor: HomeScrollAnchor? = null
    val impressions = HomeImpressions()
    val discovery = HomeSessionDiscovery()
    val pagination = HomePagination(this, SystemClock::elapsedRealtime)
    var rejectedPublications = 0
        private set

    fun publish(expected: HomeFeedCapture?, result: HomeFeedCapture, refresh: Int, current: Boolean): Boolean {
        if (capture !== expected || result.refresh != refresh || !current) {
            rejectedPublications++
            return false
        }
        capture = result
        return true
    }
}

private fun HomeFeedCapture.exposedPrefix(exposed: Set<String>): Int =
    feed.rows.indexOfLast { it.hit.id() in exposed } + 1

/** Preserve the furthest card seen during ranking, even if it has already scrolled away. */
internal suspend fun readWithHomeExposure(
    retained: HomeFeedCapture?, exposed: () -> Set<String>, rerank: Boolean = false,
    read: suspend (Set<String>) -> HomeFeedCapture
): HomeFeedCapture {
    var known = exposed()
    repeat(2) {
        val result = read(known)
        if (retained == null || retained.refresh != result.refresh ||
            (!rerank && retained.policy == result.policy && retained.feedbackRevision == result.feedbackRevision && !retained.needsSessionRerank(result.sessionRevision))) return result
        val latest = exposed()
        if (retained.exposedPrefix(latest) <= retained.exposedPrefix(known)) return result
        known = latest
    }
    // Continuous scrolling can outpace both reads. Keep the entire admitted old page
    // on this pass so another exposure cannot invalidate it again.
    return read(known + retained?.feed?.rows.orEmpty().map { it.hit.id() })
}

internal sealed interface SessionDiscoveryResult {
    data object Completed : SessionDiscoveryResult
    data object Cancelled : SessionDiscoveryResult
    data class Deferred(val retryAt: Long) : SessionDiscoveryResult
    data class Failed(val retryAt: Long) : SessionDiscoveryResult
}

/** One pending meaningful visit, retained across Home effect cancellation and resumption. */
internal class HomeSessionDiscovery {
    private var visit = 0L
    private var expiresAt = 0L
    private var readyAt = 0L
    private var failures = 0
    private var deferrals = 0
    private var finished = false

    fun readyAt(revision: Long, now: Long): Long? {
        if (revision < visit || revision <= 0) return null
        if (revision > visit) {
            visit = revision
            expiresAt = now + 24 * 60_000L
            readyAt = now
            failures = 0
            deferrals = 0
            finished = false
        }
        return maxOf(readyAt, now).takeIf { !finished && it < expiresAt }
    }

    fun record(revision: Long, result: SessionDiscoveryResult, now: Long) {
        if (revision != visit || finished) return
        when (result) {
            SessionDiscoveryResult.Completed -> finished = true
            SessionDiscoveryResult.Cancelled -> Unit
            is SessionDiscoveryResult.Deferred -> {
                finished = ++deferrals >= 4
                readyAt = maxOf(now + HOME_PAGE_COOLDOWN_MS, result.retryAt)
            }
            is SessionDiscoveryResult.Failed -> {
                finished = ++failures >= 2
                readyAt = maxOf(now + HOME_PAGE_RETRY_MS, result.retryAt)
            }
        }
    }
}

internal suspend fun readHomeCapture(
    library: Library, refresh: Int, rotationTakeoutRevision: Long,
    previousPage: Set<String>, recentRefreshIds: Set<String>,
    retained: HomeFeedCapture? = null, append: Boolean = false,
    exposed: Set<String>? = null, rerank: Boolean = false,
    saturationScope: Pair<LearningPolicy, Long>? = null,
    saturationInput: HomeSaturationInput? = null,
    now: Long = System.currentTimeMillis(),
    refreshTail: Boolean = false,
): HomeFeedCapture = library.read {
    val p = policy()
    val scopeMatches = saturationScope == (p to library.homeImpressionRevision.value)
    val saturation = saturationInput.takeIf { p.personal && p.learning && scopeMatches }
    val refreshImpressions = if (saturationScope == null || scopeMatches) recentRefreshIds else emptySet()
    val old = retained?.takeIf { it.refresh == refresh }
    val sessionRevision = library.sessionRevision.value
    val feedbackRevision = library.feedback.value.revision
    val reorder = old != null && exposed != null && (rerank || old.policy != p || old.feedbackRevision != feedbackRevision || old.needsSessionRerank(sessionRevision, now))
    val prefix = if (reorder) {
        old.feed.rows.take(old.exposedPrefix(exposed.orEmpty()))
    } else old?.feed?.rows.orEmpty()
    val discardedTail = if (reorder) old?.feed?.rows.orEmpty().drop(prefix.size).map { it.hit.id() } else emptyList()
    val seen = old?.seenIds.orEmpty() - discardedTail.toSet()
    val feed = when {
        (old == null || refreshTail) && rotationTakeoutRevision == p.takeoutRevision && previousPage.isNotEmpty() ->
            homeRefreshRecommendations(previousPage, refreshImpressions, now = now, seed = refresh.toLong(),
                impressionIds = refreshImpressions, saturationInput = saturation, pinned = prefix, seen = seen)
        old != null -> recommendations(now = now, retainedHomeRows = prefix, homeSeenIds = seen,
            homeAppendLimit = if (append || reorder) HOME_REFRESH_PAGE + HOME_RESERVE else 0, homeSeed = refresh.toLong(),
            saturationInput = saturation)
        else -> recommendations(now = now, homeSeed = refresh.toLong(), saturationInput = saturation,
            homeAppendLimit = HOME_REFRESH_PAGE + HOME_RESERVE)
    }
    val recheckAt = when {
        old != null && !reorder -> old.sessionRecheckAt
        p.personal && p.learning && sessionPreferences.hasRecentVisit(now) -> now + 2 * 60_000
        else -> null
    }
    HomeFeedCapture(feed, p, library.revision.value, library.homeInvalidation.value,
        library.viewingRevision.value, refresh, seen + feed.rows.map { it.hit.id() }, sessionRevision, recheckAt, feedbackRevision,
        saturationApplied = if (old != null && !append && !reorder) old.saturationApplied else saturation != null)
}
