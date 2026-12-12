// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.schabi.newpipe.extractor.Page

internal const val HOME_RESERVE = 24
private const val HOME_PREFETCH_ROWS = 8
private const val HOME_DISCOVERY_INTERVAL_MS = 750L

internal fun shouldAdvanceHome(lastCard: Int?, rendered: Int, viewportPastCards: Boolean = false): Boolean =
    homeNeedsContinuation(if (viewportPastCards) rendered else (lastCard ?: -1) + 1,
        rendered, rendered, prefetchDistance = HOME_PREFETCH_ROWS)

internal data class HomePageReport(
    val state: String = "idle",
    val rendered: Int = 0,
    val prepared: Int = 0,
    val eligibleUnseen: Int = 0,
    val requests: Int = 0,
    val returned: Int = 0,
    val admitted: Int = 0,
    val duplicates: Int = 0,
    val filtered: Int = 0,
    val rejectedByDiscoveryPolicy: Int = 0,
    val exhausted: Int = 0,
    val rankingMs: Long = 0,
    val latencyMs: Long? = null,
    val retryAt: Long? = null,
)

internal class HomePageDiscovery(val isCurrent: () -> Boolean) {
    var returned = 0
    var duplicates = 0
    var filtered = 0
    var exhausted = 0
    var tried = 0
    private val received = hashSetOf<String>()

    fun record(hits: List<LabProvider.Hit>, seen: Set<String>) {
        returned += hits.size
        duplicates += hits.count { it.id() in seen || !received.add(it.id()) }
    }
}

internal enum class HomePageRead { PREPARE, APPEND }

/** One scroll-driven turn, shared by Compose and the integration tests. */
internal class HomePagination(
    private val session: HomeFeedSession,
    private val elapsed: () -> Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var running = false
    private var scope: Pair<LearningPolicy, Int>? = null
    private var wasOnline = true
    private var nextDiscovery = 0L
    private var emptyTurns = 0
    var report = HomePageReport()
        private set

    fun connectivity(online: Boolean) {
        if (online && !wasOnline) {
            nextDiscovery = 0L
            emptyTurns = 0
        }
        wasOnline = online
    }

    suspend fun advance(
        library: Library,
        refresh: () -> Int,
        limit: Int,
        online: Boolean,
        read: suspend (HomeFeedCapture, HomePageRead) -> HomeFeedCapture,
        reveal: (Int) -> Unit,
        onPublished: (HomeFeedCapture, HomeFeedCapture) -> Unit = { _, _ -> },
        fetchPage: suspend (String, Page?) -> LabProvider.SearchResult = ::discover,
    ): Long {
        val initial = session.capture ?: return 0L
        if (running || initial.refresh != refresh() || initial.policy != library.recPolicy.value) return 0L
        running = true
        val turnScope = initial.policy to initial.refresh
        if (scope != turnScope) {
            scope = turnScope
            nextDiscovery = 0L
            emptyTurns = 0
        }
        connectivity(online)
        val start = measureMillis()
        var ranking = 0L
        var exposedLimit = limit
        var capture = initial
        var visible = visibleRows(initial, library)
        val original = visible.take(limit).mapTo(hashSetOf()) { it.hit.id() }
        var latency: Long? = null
        var state = "local"
        var retryAt: Long? = null

        fun valid() = capture === session.capture && capture.refresh == refresh() &&
            capture.policy == library.recPolicy.value

        val stats = HomePageDiscovery(::valid)

        suspend fun update(mode: HomePageRead): Boolean {
            val begin = measureMillis()
            val next = read(capture, mode)
            ranking += measureMillis() - begin
            currentCoroutineContext().ensureActive()
            val previous = capture
            if (!session.publish(previous, next, refresh(), valid() && next.current(library))) return false
            // Compose can keep the original instance when the new capture is equal.
            capture = checkNotNull(session.capture)
            visible = visibleRows(capture, library)
            onPublished(previous, capture)
            return true
        }

        fun expose() {
            // Leave the next batch prepared and keep the UI's last exposed card as its anchor.
            val target = minOf(limit + HOME_REFRESH_PAGE, visible.size)
            if (target > exposedLimit) {
                exposedLimit = target
                reveal(exposedLimit)
            }
            if (latency == null && visible.take(exposedLimit).any { it.hit.id() !in original })
                latency = measureMillis() - start
        }

        fun retryAfter(delayMs: Long): Long {
            retryAt = elapsed() + delayMs
            return delayMs
        }

        fun stale(): Long {
            state = "stale"
            return retryAfter(250L)
        }

        try {
            if (visible.size > limit && !update(HomePageRead.PREPARE)) return stale()
            expose()
            if (!valid()) return stale()
            if (visible.size - exposedLimit >= HOME_RESERVE - HOME_REFRESH_PAGE) return 0L

            val beforeLocal = capture
            if (!update(HomePageRead.APPEND)) return stale()
            expose()
            if (!online || visible.count { it.hit.id() !in beforeLocal.seenIds } >= HOME_REFRESH_PAGE)
                return 0L
            if (!valid()) return stale()
            val wait = nextDiscovery - elapsed()
            if (wait > 0) {
                state = "rate limited"
                return retryAfter(wait)
            }

            val beforeDiscovery = capture.seenIds
            nextDiscovery = elapsed() + HOME_DISCOVERY_INTERVAL_MS
            state = "discovering"
            report = report.copy(state = state, retryAt = null)
            val outcome = refreshRecommendations(library, manual = false, now = now, continuation = true,
                exposedIds = beforeDiscovery, homeDiscovery = stats, fetchPage = fetchPage)
            if (!valid()) return stale()
            if (!update(HomePageRead.APPEND)) return stale()
            expose()

            val admitted = visible.any { it.hit.id() !in beforeDiscovery }
            if (admitted) {
                emptyTurns = 0
                state = "admitted"
                return 0L
            }
            emptyTurns = (emptyTurns + 1).coerceAtMost(5)
            state = when {
                outcome.requests == 0 -> "no source due"
                outcome.requests == outcome.failures -> "provider failure"
                else -> "no eligible new rows"
            }
            return retryAfter(750L shl emptyTurns)
        } catch (cancel: CancellationException) {
            state = "cancelled"
            throw cancel
        } catch (_: Exception) {
            state = "load failure"
            return retryAfter(3_000L)
        } finally {
            if (state == "no source due" || state == "provider failure" || state == "no eligible new rows")
                nextDiscovery = maxOf(nextDiscovery, retryAt ?: 0L)
            val rows = visibleRows(capture, library).take(exposedLimit)
            report = HomePageReport(state, rows.size, capture.feed.rows.size, capture.feed.eligibleUnseen,
                stats.tried, stats.returned, rows.count { it.hit.id() !in original }, stats.duplicates,
                capture.feed.filtered, stats.filtered, stats.exhausted, ranking, latency, retryAt)
            running = false
        }
    }

    private fun measureMillis(): Long = System.nanoTime() / 1_000_000L

    private fun visibleRows(capture: HomeFeedCapture, library: Library): List<RecRow> {
        val exclusions = library.feedback.value.exclusions
        return capture.feed.rows.filter { exclusions.allows(it.hit) }
    }
}
