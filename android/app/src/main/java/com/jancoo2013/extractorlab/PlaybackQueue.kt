// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.schabi.newpipe.extractor.Page

/** Snapshot of the opening list. Page cursors and played IDs live only in the playback session. */
internal class PlaybackQueue(
    currentId: String,
    source: List<LabProvider.Hit> = emptyList(),
    private val playlist: PlaylistPages? = null,
    val recommendationSource: Boolean = false,
    private val recommendationStamp: RecommendationStamp? = null
) {
    private val pending = ArrayDeque<LabProvider.Hit>()
    private val seen = mutableSetOf(currentId)
    val excludedIds: Set<String> get() = seen.toSet()

    init {
        val index = source.indexOfFirst { it.id() == currentId }
        if (index >= 0) {
            seen += source.take(index).map { it.id() }
            pending.addAll(source.drop(index + 1))
        }
    }

    // Keep played IDs, but discard pending recommendations from an outdated capture.
    // Explicit lists and playlists are never cleared by recommendation policy changes.
    fun discardStaleRecommendations(policy: LearningPolicy?, revision: Long) {
        if (recommendationSource && (recommendationStamp?.current(policy,revision) == false ||
                (recommendationStamp == null && policy?.engine2Active() == true))) pending.clear()
    }

    suspend fun next(admit: (LabProvider.Hit) -> Boolean = { true }): LabProvider.Hit? {
        repeat(MAX_PLAYLIST_PAGES_PER_TRANSITION + 1) { page ->
            while (pending.isNotEmpty() && (pending.first().id() in seen || !admit(pending.first()))) {
                seen += pending.removeFirst().id()
            }
            pending.firstOrNull()?.let { return it }
            if (page == MAX_PLAYLIST_PAGES_PER_TRANSITION) throw ProviderFailure("PLAYLIST_PAGE_LIMIT")
            val results = playlist?.next() ?: return null
            // Skip the prefix of the playlist when a link opens a specific video.
            seen += results.beforeStart
            pending.addAll(results.hits)
        }
        return null
    }

    // Commit only when playback starts or a candidate is known to be unavailable.
    fun consume(id: String) {
        seen += id
        if (pending.firstOrNull()?.id() == id) pending.removeFirst()
    }

    private companion object {
        const val MAX_PLAYLIST_PAGES_PER_TRANSITION = 12
    }
}

internal class PlaylistPages(
    private val startId: String?,
    firstPage: LabProvider.SearchResult? = null,
    private val fetch: suspend (Page?) -> LabProvider.SearchResult
) {
    data class Items(val hits: List<LabProvider.Hit>, val beforeStart: List<String>)

    private var anchor = startId.takeIf { firstPage == null }
    private var cursor = firstPage?.next()
    private var done = firstPage != null && !Page.isValid(cursor)
    private val requestedPages = mutableListOf<Page>()

    suspend fun next(): Items? {
        if (done) return null
        val page = fetch(cursor)
        currentCoroutineContext().ensureActive()
        cursor?.let(requestedPages::add)
        cursor = page.next()
        done = !Page.isValid(cursor) || requestedPages.any {
            it.url == cursor?.url && it.id == cursor?.id && it.ids == cursor?.ids && it.cookies == cursor?.cookies &&
                it.body.contentEquals(cursor?.body)
        }
        val start = anchor ?: return Items(page.hits(), emptyList())
        val index = page.hits().indexOfFirst { it.id() == start }
        if (index == -1) return Items(emptyList(), page.hits().map { it.id() })
        anchor = null
        return Items(page.hits().drop(index + 1), page.hits().take(index + 1).map { it.id() })
    }
}

/** One completion per playthrough, with a revocable ticket for suspended queue work. */
internal class PlaybackAdvanceGate {
    class Ticket

    private var pending: Ticket? = null
    private var started = false
    private var ended = false
    private var failed = false
    private var manualEndSeek = false

    fun newItem() {
        cancel()
        started = false
        ended = false
        failed = false
        manualEndSeek = false
    }

    fun playing() {
        started = true
        ended = false
    }

    fun seek(toEnd: Boolean) {
        cancel()
        manualEndSeek = toEnd
    }

    fun error() {
        cancel()
        failed = true
    }

    fun complete(allowed: Boolean): Ticket? {
        if (ended) return null
        ended = true
        if (!allowed || !started || failed || manualEndSeek) return null
        return Ticket().also { pending = it }
    }

    fun canCommit(ticket: Ticket, allowed: Boolean): Boolean = allowed && pending === ticket

    fun finish(ticket: Ticket) {
        if (pending === ticket) cancel()
    }

    fun cancel() { pending = null }
}

internal fun canAdvanceVideo(
    enabled: Boolean, visible: Boolean, playWhenReady: Boolean, suppressed: Boolean, playbackFailed: Boolean
): Boolean = enabled && visible && playWhenReady && !suppressed && !playbackFailed

internal fun unavailableQueueVideo(code: String): Boolean = code in setOf("NO_STREAM", "HTTP_404", "HTTP_410") ||
    code.contains("NotAvailable") || code.contains("Restricted") || code.contains("Private") ||
    code.contains("ContentNotSupported") || code.contains("YoutubeMusicPremium")

/** Try a bounded number of unavailable entries. Transport failures stop this completion immediately. */
internal suspend fun <T : Any> nextPlayableVideo(
    queue: PlaybackQueue,
    recommend: suspend (Set<String>) -> LabProvider.Hit?,
    admit: (LabProvider.Hit) -> Boolean = { true },
    prepare: suspend (LabProvider.Hit) -> T
): T? {
    repeat(5) {
        currentCoroutineContext().ensureActive()
        val hit = queue.next(admit) ?: recommend(queue.excludedIds)
            ?.takeUnless { it.id() in queue.excludedIds || !admit(it) } ?: return null
        try {
            return prepare(hit)
        } catch (failure: ProviderFailure) {
            if (failure.code != "QUEUE_FILTERED" && !unavailableQueueVideo(failure.code)) throw failure
            currentCoroutineContext().ensureActive()
            queue.consume(hit.id())
        }
    }
    throw ProviderFailure("QUEUE_UNAVAILABLE_LIMIT")
}
