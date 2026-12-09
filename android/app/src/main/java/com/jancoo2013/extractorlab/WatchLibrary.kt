// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal fun LabProvider.Hit.enrich(details: LabProvider.Hit): LabProvider.Hit {
    require(id() == details.id())
    return LabProvider.Hit(id(), details.title()?.takeIf(String::isNotBlank) ?: title(),
        details.channel()?.takeIf(String::isNotBlank) ?: channel(), details.thumbnail() ?: thumbnail(),
        details.duration().takeIf { it > 0 } ?: duration(), details.views().takeIf { it >= 0 } ?: views(),
        details.date() ?: date(), details.channelId() ?: channelId(), details.publishedMs() ?: publishedMs())
}

internal fun LibraryDb.watched(hit: LabProvider.Hit, now: Long) {
    metadata(hit)
    execute("INSERT INTO history(video_id,watched_ms) VALUES(?,?) ON CONFLICT(video_id) DO UPDATE SET watched_ms=excluded.watched_ms", hit.id(), now)
}

internal fun LibraryDb.position(id: String): Long =
    rows("SELECT position_ms FROM positions WHERE video_id=?", id) { it.getLong(0) }.firstOrNull() ?: 0

internal fun LibraryDb.savePosition(id: String, position: Long) {
    // An outstanding checkpoint must not recreate a history entry removed by the user.
    execute("""INSERT OR REPLACE INTO positions(video_id,position_ms)
        SELECT video_id,? FROM history WHERE video_id=?""", position.coerceAtLeast(0), id)
}

internal fun LibraryDb.shelf(shelf: Shelf): List<LabProvider.Hit> =
    if (shelf == Shelf.HISTORY) videos("JOIN history h ON h.video_id=v.id ORDER BY h.watched_ms DESC,v.id")
    else videos("JOIN collections c ON c.video_id=v.id WHERE c.kind=? ORDER BY c.added_ms DESC,v.id", shelf.key)

internal fun LibraryDb.marked(id: String): Set<String> =
    rows("SELECT kind FROM collections WHERE video_id=?", id) { it.getString(0) }.toSet()

internal fun LibraryDb.toggle(shelf: Shelf, hit: LabProvider.Hit, now: Long = System.currentTimeMillis()) =
    setSaved(shelf, hit, shelf.key !in marked(hit.id()), now)

internal fun LibraryDb.setSaved(shelf: Shelf, hit: LabProvider.Hit, saved: Boolean, now: Long = System.currentTimeMillis()) {
    require(shelf != Shelf.HISTORY)
    if (saved == (shelf.key in marked(hit.id()))) return
    if (!saved) remove(shelf, hit.id())
    else {
        observe(shelf.key,hit,now=now)
        metadata(hit)
        execute("INSERT OR IGNORE INTO collections VALUES(?,?,?)", shelf.key, hit.id(), now)
        markFeedbackChanged()
    }
}

internal fun LibraryDb.remove(shelf: Shelf, id: String) {
    markFeedbackChanged()
    if (shelf == Shelf.HISTORY) {
        sessionPreferences.removeVideo(id)
        execute("DELETE FROM history WHERE video_id=?", id)
        execute("DELETE FROM positions WHERE video_id=?", id)
    } else {
        execute("DELETE FROM collections WHERE kind=? AND video_id=?", shelf.key, id)
        execute("DELETE FROM rec_evidence WHERE key=?", shelf.key + ":" + id)
    }
    pruneUnusedVideos()
}

internal fun LibraryDb.clearHistory() {
    // Invalidate in-flight viewing checkpoints and REC-15A/B impression scopes.
    // Keep long-term learned evidence, saved items, explicit exclusions and user settings.
    advanceEpoch()
    clearNegativeFeedback()
    execute("DELETE FROM history")
    execute("DELETE FROM positions")
    pruneUnusedVideos()
}

internal object ResumePosition {
    fun clamp(position: Long, duration: Long, completed: Boolean): Long = when {
        completed || position < 0 || (duration > 0 && position >= duration) -> 0L
        else -> position
    }
}

internal fun LabProvider.Hit.durationMs(): Long = duration().takeIf { it > 0 }?.times(1000) ?: -1L

/** A watch visit can start once, after the stream and saved position are ready in the foreground. */
internal class WatchPlaybackOpening(val autoplay: Boolean) {
    var pending = true
        private set

    fun takeStart(ready: Boolean, savedPositionMs: Long, durationMs: Long): Long? {
        if (!ready || !pending) return null
        pending = false
        return ResumePosition.clamp(savedPositionMs, durationMs, completed = false)
    }
}
