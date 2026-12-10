package com.jancoo2013.extractorlab

import org.schabi.newpipe.extractor.Page

// Cursors may contain request bodies and cookies. Keep only a bounded, short-lived
// in-memory set, tied to the exact recommendation policy. A failed request does
// not immediately consume its cursor; the existing request backoff controls retries.
internal class DiscoveryCursors {
    private data class Entry(val next: Page, val pages: Int, val stamp: Long, val recentTokens: List<Int>)
    private val homeRequests = LinkedHashMap<String, RequestState>()
    private val entries = LinkedHashMap<String, Entry>()
    private var scope: LearningPolicy? = null

    fun setScope(policy: LearningPolicy) {
        if (scope != policy) {
            entries.clear()
            homeRequests.clear()
            scope = policy
        }
    }

    fun cursor(source: String, now: Long): Page? {
        val entry = entries[source] ?: return null
        if (now < entry.stamp || now - entry.stamp > 2 * 3_600_000L) {
            entries.remove(source)
            return null
        }
        return entry.next
    }

    fun discard(source: String) { entries.remove(source) }

    fun homeRequestStates(): Map<String, RequestState> = homeRequests.toMap()

    fun recordHomeRequest(key: String, now: Long, failed: Boolean): RequestState {
        val old = homeRequests.remove(key)
        val state = if (failed) RequestState(now, old?.success ?: 0L, ((old?.failures ?: 0) + 1).coerceAtMost(5))
            else RequestState(now, now, 0)
        homeRequests[key] = state
        while (homeRequests.size > 128) homeRequests.remove(homeRequests.keys.first())
        return state
    }

    fun accept(source: String, used: Page?, next: Page?, now: Long, homePaging: Boolean = false): Boolean {
        val previous = entries.remove(source)
        val pages = if (used == null) 1 else (previous?.pages ?: 1) + 1
        if (next == null || !Page.isValid(next) || (!homePaging && pages >= 4) || same(used, next)) return false
        val recent = if (used == null) emptyList() else previous?.recentTokens.orEmpty()
        val fingerprint = listOf(next.url, next.id, next.ids, next.cookies, next.body.contentHashCode()).hashCode()
        if (homePaging && fingerprint in recent) return false
        entries[source] = Entry(next, pages, now, (recent + fingerprint).takeLast(16))
        while (entries.size > 64) entries.remove(entries.keys.first())
        return true
    }

    private fun same(a: Page?, b: Page): Boolean = a != null &&
        a.url == b.url && a.id == b.id && a.ids == b.ids &&
        a.cookies == b.cookies && a.body.contentEquals(b.body)
}
