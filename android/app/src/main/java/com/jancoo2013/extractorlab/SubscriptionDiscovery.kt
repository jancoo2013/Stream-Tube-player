// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import com.jancoo2013.extractorlab.SubscriptionSchedule.State
import com.jancoo2013.extractorlab.SubscriptionSchedule.Window

private const val PREFIX = "discovery.subscription."
private const val WINDOW = "discovery.window"
private const val CIRCUIT = "discovery.circuit"
private fun LibraryDb.value(key: String) = rows("SELECT value FROM settings WHERE name=?", key) { it.getString(0) }.firstOrNull()
private fun LibraryDb.put(key: String, value: String) = execute("INSERT OR REPLACE INTO settings VALUES(?,?)", key, value)
private fun State.encode() = listOf(attempt(), success(), due(), failures(), quiet(), turns(), latency()).joinToString(",")
internal fun LibraryDb.subscriptionState(sub: Subscription): State {
    val numbers = value(PREFIX + sub.id)?.split(',')?.mapNotNull { it.toLongOrNull() }
    if (numbers?.size == 7 && numbers[3] in 0..8 && numbers[4] in 0..4 && numbers[5] >= 0)
        return State(sub.id, numbers[0], numbers[1], numbers[2], numbers[3].toInt(), numbers[4].toInt(), numbers[5], numbers[6])
    val last = sub.lastFailure ?: sub.refreshed ?: return State.fresh(sub.id)
    return State(sub.id, last, sub.refreshed ?: -1, last + if (sub.lastFailure != null) 300_000 else 1_800_000,
        if (sub.lastFailure != null) 1 else 0, 0, 0, 0)
}
private fun LibraryDb.window(now: Long): Window {
    val parts = value(WINDOW)?.split(',')?.mapNotNull { it.toLongOrNull() }
    return if (parts?.size == 2) Window(parts[0], parts[1].coerceIn(0, SubscriptionSchedule.HOURLY.toLong()).toInt()).current(now)
        else Window(now, 0)
}
private fun LibraryDb.circuit(): Pair<Long, Int> {
    val parts = value(CIRCUIT)?.split(',')?.mapNotNull { it.toLongOrNull() }
    return if (parts?.size == 2) parts[0] to parts[1].coerceIn(0, 5).toInt() else 0L to 0
}
private fun LibraryDb.preferencesForSubscriptions(now: Long, p: LearningPolicy): Map<String, Double> {
    val data = learned(now, p.personal, p.takeoutRevision)
    val topicAffinity = feed().groupBy { it.channelId() }.mapValues { (_, hits) ->
        hits.take(SubscriptionSchedule.CACHE_PER_CHANNEL).maxOfOrNull {
            val item = RecommendationModel.item(it.id(), it.channelId(), it.title(), null, null, it.duration(), it.publishedMs() ?: 0)
            ManualInterests.match(item, p.manualTopics).adjustment.coerceIn(0.0, 1.0)
        } ?: 0.0
    }
    return subscriptions().associate { it.id to
        (data.profile.affinity("c:" + it.id) + (topicAffinity[it.id] ?: 0.0)).coerceIn(0.0, 1.0) }
}

/** Caller owns recommendationRefresh. Claims, budget and cache commits use Library's SQLite FIFO. */
internal suspend fun discoverSubscriptionsLocked(library: Library, manual: Boolean, budget: Int,
    now: () -> Long, fetch: suspend (String) -> LabProvider.SearchResult,
    personalOnly: Boolean = true,
    elapsed: () -> Long = { System.nanoTime() / 1_000_000 }): RefreshOutcome {
    val start = elapsed()
    val (planned, capturedRevision) = library.read {
        val p = policy()
        // Clean state left by any external subscription writer, including future imports.
        execute("DELETE FROM settings WHERE name GLOB 'discovery.subscription.*' AND substr(name,24) NOT IN (SELECT id FROM subscriptions)")
        val blocked = exclusions().filter { it.first == "channel" }.map { it.second }.toSet()
        val remaining = if (now() < circuit().first) 0 else window(now()).remaining(now())
        val preferences = if (remaining > 0) preferencesForSubscriptions(now(), p) else emptyMap()
        Triple(p, if ((personalOnly && !p.personal) || remaining == 0) emptyList() else SubscriptionSchedule.plan(
            subscriptions().filter { it.id !in blocked }.map { subscriptionState(it) },
            preferences, now(), manual, minOf(budget, remaining)), preferences) to library.revision.value
    }
    val (plannedPolicy, plan, preferences) = planned
    var plannedRevision = capturedRevision
    var requests = 0
    var failures = 0
    for (state in plan) {
        currentCoroutineContext().ensureActive()
        if (elapsed() - start >= SubscriptionSchedule.CYCLE_TIMEOUT) break
        val claimed = library.read { transaction {
            val p = policy()
            val sub = subscriptions().firstOrNull { it.id == state.id() }
            if (sub == null || p != plannedPolicy || subscriptionState(sub) != state ||
                (personalOnly && !recommendationScopeCurrent(plannedPolicy,p,plannedRevision,library.revision.value)) ||
                exclusions().any { it.first == "channel" && it.second == state.id() } ||
                now() < circuit().first || window(now()).remaining(now()) == 0) return@transaction null
            val next = state.claim(now())
            val w = window(now()).consume(now())
            put(WINDOW, "${w.start()},${w.used()}")
            put(PREFIX + state.id(), next.encode())
            next
        } } ?: continue
        requests++
        val requestStart = elapsed()
        val page = try {
            withTimeoutOrNull(minOf(SubscriptionSchedule.REQUEST_TIMEOUT,
                (SubscriptionSchedule.CYCLE_TIMEOUT - (elapsed() - start)).coerceAtLeast(1))) { fetch(state.id()) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
        currentCoroutineContext().ensureActive()
        val ok = page != null && page.errors() == 0
        if (!ok) failures++
        library.catalogChange {
            val sub = subscriptions().firstOrNull { it.id == state.id() }
            // Reject late results after unsubscribe/resubscribe or policy changes.
            val p = policy()
            if (sub == null || value(PREFIX + sub.id) != claimed.encode() || p != plannedPolicy ||
                exclusions().any { it.first == "channel" && it.second == state.id() } ||
                (personalOnly && !recommendationScopeCurrent(plannedPolicy,p,plannedRevision,library.revision.value))) return@catalogChange
            val oldIds = rows("SELECT video_id FROM feed WHERE channel_id=?", sub.id) { it.getString(0) }.toSet()
            val hits = page?.hits().orEmpty().filter { NetworkPolicy.validId(it.id()) &&
                (it.channelId() == null || it.channelId() == sub.id) }.distinctBy { it.id() }.take(SubscriptionSchedule.CACHE_PER_CHANNEL)
            val fresh = hits.any { it.id() !in oldIds }
            // Even successful empty pages retain old uploads; a temporary empty response isn't deletion.
            if (ok && hits.isNotEmpty()) replaceFeed(sub.id, hits, now())
            val preference = preferences[sub.id] ?: 0.0
            val completed = claimed.complete(now(), ok, fresh, elapsed() - requestStart, preference)
            put(PREFIX + sub.id, completed.encode())
            if (ok) {
                execute("UPDATE subscriptions SET refreshed_ms=?,last_failure_ms=NULL WHERE id=?", now(), sub.id)
                put(CIRCUIT, "0,0")
            } else {
                execute("UPDATE subscriptions SET last_failure_ms=? WHERE id=?", now(), sub.id)
                val streak = (circuit().second + 1).coerceAtMost(5)
                put(CIRCUIT, "${now() + minOf(300_000L, 15_000L * (1L shl (streak - 1)))},$streak")
            }
            plannedRevision = library.revision.value + 1
        }
        if (!ok) break // Shared outage: stop this batch and let the persisted circuit cool down.
    }
    return RefreshOutcome(requests, failures)
}

internal suspend fun refreshSubscriptions(library: Library, manual: Boolean, now: () -> Long,
    fetch: suspend (String) -> LabProvider.SearchResult): RefreshOutcome = library.recommendationRefresh.withLock {
    discoverSubscriptionsLocked(library, manual, SubscriptionSchedule.BATCH, now, fetch, personalOnly = false)
}
