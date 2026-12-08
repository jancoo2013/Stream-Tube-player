package com.jancoo2013.extractorlab

import org.schabi.newpipe.extractor.Page

// Cursors may contain request bodies and cookies. Keep only a bounded, short-lived
// in-memory set, tied to the exact recommendation policy. A failed request does
// not immediately consume its cursor; the existing request backoff controls retries.
internal class DiscoveryCursors {
    private data class Entry(val next: Page, val pages: Int, val stamp: Long)
    private val entries = LinkedHashMap<String, Entry>()
    private var scope: LearningPolicy? = null

    fun setScope(policy: LearningPolicy) {
        if (scope != policy) {
            entries.clear()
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

    fun accept(source: String, used: Page?, next: Page?, now: Long) {
        val previous = entries.remove(source)
        val pages = if (used == null) 1 else (previous?.pages ?: 1) + 1
        // At most four pages in a traversal, even if a provider cycles tokens.
        if (next == null || !Page.isValid(next) || pages >= 4 || same(used, next)) return
        entries[source] = Entry(next, pages, now)
        while (entries.size > 64) entries.remove(entries.keys.first())
    }

    private fun same(a: Page?, b: Page): Boolean = a != null &&
        a.url == b.url && a.id == b.id && a.ids == b.ids &&
        a.cookies == b.cookies && a.body.contentEquals(b.body)
}
