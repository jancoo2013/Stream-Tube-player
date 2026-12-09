// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal data class Subscription(val id: String, val name: String?, val avatar: String?, val refreshed: Long?, val lastFailure: Long?)
internal fun LibraryDb.subscriptions() = rows("SELECT id,name,avatar,refreshed_ms,last_failure_ms FROM subscriptions ORDER BY name,id") {
    Subscription(it.getString(0), it.getString(1), it.getString(2), if (it.isNull(3)) null else it.getLong(3),
        if (it.isNull(4)) null else it.getLong(4))
}
internal fun LibraryDb.subscribed(id: String) =
    rows("SELECT 1 FROM subscriptions WHERE id=?", id) { true }.isNotEmpty()
internal fun LibraryDb.subscribe(channel: LabProvider.Channel, now: Long = System.currentTimeMillis()) {
    require(NetworkPolicy.validChannelId(channel.id()))
    if (subscribed(channel.id())) return
    observe("sub",term=channel.id(),now=now)
    execute("INSERT OR IGNORE INTO subscriptions(id,name,avatar) VALUES(?,?,?)", channel.id(), channel.name(),
        channel.avatar()?.takeIf(NetworkPolicy::thumbnailUrl))
    markFeedbackChanged()
}
internal fun LibraryDb.unsubscribe(id: String) {
    if (!subscribed(id)) return
    markFeedbackChanged()
    execute("DELETE FROM rec_evidence WHERE key=?", "sub:" + id)
    execute("DELETE FROM settings WHERE name=?", "discovery.subscription." + id)
    execute("DELETE FROM subscriptions WHERE id=?", id)
    pruneUnusedVideos()
}
internal fun LibraryDb.replaceFeed(id: String, hits: List<LabProvider.Hit>, time: Long) {
    if (!subscribed(id)) return
    execute("DELETE FROM feed WHERE channel_id=?", id)
    hits.distinctBy { it.id() }.take(SubscriptionSchedule.CACHE_PER_CHANNEL).forEachIndexed { index, hit ->
        contentMetadata(hit)
        execute("INSERT INTO feed VALUES(?,?,?)", id, hit.id(), index)
    }
    execute("UPDATE subscriptions SET refreshed_ms=?,last_failure_ms=NULL WHERE id=?", time, id)
    pruneUnusedVideos()
}
internal fun LibraryDb.feed() = videos("""JOIN feed f ON f.video_id=v.id GROUP BY v.id
    ORDER BY v.published_ms DESC,min(f.ordinal),v.id""")

internal suspend fun refreshFeed(library: Library, force: Boolean,
    fetch: suspend (String) -> LabProvider.SearchResult = { id -> discover("channel:" + id) },
    now: () -> Long = System::currentTimeMillis): Int =
    refreshSubscriptions(library, force, now, fetch).failures
