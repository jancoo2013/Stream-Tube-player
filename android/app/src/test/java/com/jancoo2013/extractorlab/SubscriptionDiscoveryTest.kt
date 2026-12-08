// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionDiscoveryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val time = 500 * DAY_MS
    private fun channel(n: Int) = "UC" + n.toString().padStart(22, '0')
    private fun video(n: Int, ch: String, title: String = "Quantum physics science") =
        LabProvider.Hit(n.toString().padStart(11, '0'), title, "Channel", null, 300, 0, null, ch, time)
    private fun page(vararg hits: LabProvider.Hit) = LabProvider.SearchResult(hits.toList(), hits.size, hits.size, 0, null, null)
    private suspend fun setup(file: String, size: Int): Library = Library(context, file).also { lib ->
        lib.change { repeat(size) { n ->
            // Direct local rows deliberately have no learned or imported subscription evidence.
            execute("INSERT INTO subscriptions(id,name) VALUES(?,?)", channel(n), "Channel $n")
        } }
    }
    @Test fun allLibrarySizesReachEveryChannelWithoutStarvation() = runBlocking {
        for (size in listOf(10, 50, 100, 500)) {
            val lib = setup("rec02b-size-$size.db", size)
            val seen = mutableSetOf<String>()
            var now = time
            repeat((size + 2) / 3) {
                // New hourly window per cycle avoids conflating fairness with the request quota.
                now += 3_600_000L
                val result = refreshSubscriptions(lib, true, { now }) { id ->
                    seen += id
                    page(video(id.takeLast(6).toInt(), id))
                }
                assertTrue(result.requests in 1..3)
                assertEquals(0, result.failures)
            }
            assertEquals(size, seen.size)
            assertEquals(size, lib.read { feed().size })
            LibraryDb(context, "rec02b-size-$size.db").use { db ->
                assertEquals(size, db.rows("SELECT name FROM settings WHERE name GLOB 'discovery.subscription.*'") { it.getString(0) }.size)
                assertTrue(db.subscriptions().all { db.subscriptionState(it).turns() >= 1 })
            }
        }
    }
    @Test fun repeatedManualRefreshUsesNewSourcesAndPersistsQuota() = runBlocking {
        val file = "rec02b-budget.db"
        val lib = setup(file, 100)
        val seen = mutableSetOf<String>()
        repeat(30) {
            refreshSubscriptions(lib, true, { time }) { id ->
                assertTrue("No repeated channel in the first round", seen.add(id))
                page(video(id.takeLast(6).toInt(), id))
            }
        }
        assertEquals(48, seen.size)
        val reopened = Library(context, file)
        assertEquals(RefreshOutcome(0, 0), refreshSubscriptions(reopened, true, { time + 1 }) { error("quota lost") })
        refreshSubscriptions(reopened, true, { time + 3_600_000 }) { id ->
            assertTrue(seen.add(id)); page(video(id.takeLast(6).toInt(), id))
        }
        assertEquals(51, seen.size)
    }
    @Test fun failuresOfflineAndRestartPreserveCacheAndRecover() = runBlocking {
        val file = "rec02b-offline.db"
        val lib = setup(file, 1)
        val v = video(1, channel(0))
        assertEquals(RefreshOutcome(1,0), refreshSubscriptions(lib, false, { time }) { page(v) })
        assertEquals(RefreshOutcome(1,1), refreshSubscriptions(lib, true, { time + 31_000 }) { throw java.io.IOException() })
        val reopened = Library(context, file)
        assertEquals(RefreshOutcome(0,0), refreshSubscriptions(reopened, true, { time + 32_000 }) { error("backoff bypass") })
        assertEquals(listOf(v.id()), reopened.read { feed().map { it.id() } })
        assertEquals(listOf(v.id()), reopened.read { recommendations(now = time + 32_000).rows.map { it.hit.id() } })
        assertEquals(RefreshOutcome(1,0), refreshSubscriptions(reopened, false, { time + 332_000 }) { page(v, video(2, channel(0))) })
        assertEquals(0, reopened.read { subscriptionState(subscriptions().single()).failures() })
        assertEquals(2, reopened.read { feed().size })
    }
    @Test fun cancellationPersistsClaimAndUnsubscribeRejectsLateResult() = runBlocking {
        val lib = setup("rec02b-unsubscribe.db", 1)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val work = launch {
            refreshSubscriptions(lib, true, { time }) { entered.complete(Unit); release.await(); page(video(1, channel(0))) }
        }
        entered.await()
        lib.change { unsubscribe(channel(0)); execute("INSERT INTO subscriptions(id) VALUES(?)", channel(0)) }
        release.complete(Unit); work.join()
        assertTrue(lib.read { feed().isEmpty() })
        assertEquals(-1L, lib.read { subscriptionState(subscriptions().single()).attempt() })
        val enteredAgain = CompletableDeferred<Unit>()
        val cancelled = launch { refreshSubscriptions(lib, true, { time }) {
            enteredAgain.complete(Unit); awaitCancellation()
        } }
        enteredAgain.await(); cancelled.cancelAndJoin()
        assertEquals(RefreshOutcome(0,0), refreshSubscriptions(lib, true, { time + 1 }) { error("cancelled claim lost") })
    }
    @Test fun overlappingRefreshesAreSerializedAndDebounced() = runBlocking {
        val lib = setup("rec02b-concurrent.db", 1)
        var calls = 0
        coroutineScope { repeat(6) { launch {
            refreshSubscriptions(lib, true, { time }) { id -> calls++; delay(5); page(video(1,id)) }
        } } }
        assertEquals(1, calls)
        assertEquals(1, lib.read { feed().size })
    }
    @Test fun newUploadsAndInactiveChannelsAdaptIntervalsAndKeepEmptyCache() = runBlocking {
        val lib = setup("rec02b-empty.db", 1)
        refreshSubscriptions(lib, false, { time }) { page(video(1,channel(0))) }
        val initial = lib.read { subscriptionState(subscriptions().single()) }
        refreshSubscriptions(lib, true, { time + 31_000 }) { page() }
        val quiet = lib.read { subscriptionState(subscriptions().single()) }
        assertTrue(quiet.due() - quiet.success() > initial.due() - initial.success())
        assertEquals(1, lib.read { feed().size })
        refreshSubscriptions(lib, true, { time + 62_000 }) { page(video(2,channel(0)),video(2,channel(0))) }
        val fresh = lib.read { subscriptionState(subscriptions().single()) }
        assertEquals(0, fresh.quiet())
        assertEquals(1, lib.read { feed().size })
    }
    @Test fun slowRequestsReduceFrequencyAndCycleDeadlineStopsNextRequest() = runBlocking {
        val lib = setup("rec02b-slow.db", 10)
        var elapsed = 0L
        val outcome = lib.recommendationRefresh.withLockForTest {
            discoverSubscriptionsLocked(lib, false, 3, { time }, { id ->
                elapsed += 12_001; page(video(1,id))
            }, elapsed = { elapsed })
        }
        assertEquals(1, outcome.requests)
        val saved = lib.read { subscriptions().map { subscriptionState(it) }.first { it.attempt() >= 0 } }
        assertEquals(12_001L, saved.latency())
        assertTrue(saved.due() - saved.success() >= 4 * SubscriptionSchedule.HOUR)
    }
    @Test fun subscriptionCandidatesPreserveLanguageBlocksExclusionsAndAbsoluteInterests() = runBlocking {
        val lib = setup("rec02b-filters.db", 2)
        val allowed = video(1,channel(0),"Квантовая физика")
        val excluded = video(2,channel(0),"Философия сознания")
        val hidden = video(3,channel(0),"Квантовая физика")
        val language = video(4,channel(0),"Quantum physics science")
        lib.change {
            recSetting("languages", "ru")
            recSetting("manualTopics", ManualInterests.encode(ManualInterests.defaults.map {
                it.copy(weight = if (it.id == "science") 100 else if (it.id == "philosophy") 0 else 50)
            }))
            exclude("video",hidden.id(),"Hidden")
            exclude("channel",channel(1),"Blocked")
        }
        val descriptionExcluded = LabProvider.Hit("00000000005", "Квантовая физика", "Channel", null,
            300,0,null,channel(0),time,"Философия сознания")
        val calls = mutableListOf<String>()
        val result = refreshRecommendations(lib, true, { time }, { source ->
            calls += source
            if (source.startsWith("channel:")) page(allowed,excluded,hidden,language,allowed,descriptionExcluded)
            else page()
        })
        assertTrue(result.requests <= 3)
        assertEquals(listOf("channel:" + channel(0)), calls.filter { it.startsWith("channel:") })
        val rows = lib.read { recommendations(now = time).rows }
        assertEquals(listOf(allowed.id()), rows.map { it.hit.id() })
        assertTrue(rows.single().score.candidate().subscription())
        lib.change { recSetting("manualTopics", ManualInterests.encode(ManualInterests.defaults.map { it.copy(weight = if (it.id == "science") 0 else 50) })) }
        assertTrue(lib.read { recommendations(now = time).rows.none { it.hit.id() == allowed.id() } })
    }
    @Test fun libraryRefreshStillWorksWhenPersonalizationIsDisabled() = runBlocking {
        val lib = setup("rec02b-disabled.db", 1)
        lib.change { recSetting("personal","false") }
        assertEquals(RefreshOutcome(1,0), refreshSubscriptions(lib, true, { time }) { page(video(1,channel(0))) })
        assertTrue(lib.read { recommendations(now=time).rows.isEmpty() })
        assertEquals(1,lib.read { feed().size })
    }
    @Test fun timeoutBecomesFailureWithoutDeletingCachedUploads() = runBlocking {
        val lib = setup("rec02b-timeout.db", 1)
        refreshSubscriptions(lib, false, { time }) { page(video(1,channel(0))) }
        val result = withTimeout(8_000) {
            refreshSubscriptions(lib, true, { time + 31_000 }) { awaitCancellation() }
        }
        assertEquals(RefreshOutcome(1,1),result)
        assertEquals(1,lib.read { feed().size })
        assertEquals(1,lib.read { subscriptionState(subscriptions().single()).failures() })
    }
    @Test fun sharedOutageStopsBatchAndRepeatedRefreshesUntilCooldown() = runBlocking {
        val lib = setup("rec02b-circuit.db", 50)
        var calls = 0
        val fail = refreshSubscriptions(lib,true,{time}) { calls++; throw java.io.IOException() }
        assertEquals(RefreshOutcome(1,1),fail)
        repeat(20) { assertEquals(RefreshOutcome(0,0),refreshSubscriptions(lib,true,{time + 1}) { error("outage spam") }) }
        assertEquals(1,calls)
        val recovered = refreshSubscriptions(lib,true,{time + 15_000}) { id ->
            assertNotEquals(channel(0),id) // failed source remains in backoff; another eligible channel progresses.
            page(video(id.takeLast(6).toInt(),id))
        }
        assertEquals(RefreshOutcome(3,0),recovered)
    }
    @Test fun cacheIsBoundedPerChannelAndDeduplicatedAcrossSources() = runBlocking {
        val lib = setup("rec02b-cache-bound.db", 2)
        val shared = LabProvider.Hit("99999999999","Shared",null,null,300,0,null,null,time)
        refreshSubscriptions(lib,true,{time}) { id ->
            val hits = listOf(shared,shared) + (0..29).map { video(id.takeLast(6).toInt()*100 + it,id) }
            page(*hits.toTypedArray())
        }
        assertEquals(15,lib.read { feed().size }) // two bounded pages share one ID
        assertEquals(listOf(8,8),lib.read { rows("SELECT count(*) FROM feed GROUP BY channel_id ORDER BY channel_id") { it.getInt(0) } })
        assertEquals(15,lib.read { rows("SELECT count(*) FROM videos") { it.getInt(0) }.single() })
    }
    @Test fun partialResponseKeepsPreviousCacheAndPolicyChangeDiscardsResult() = runBlocking {
        val lib = setup("rec02b-partial.db", 1)
        refreshSubscriptions(lib, false, { time }) { page(video(1,channel(0))) }
        val failed = refreshSubscriptions(lib, true, { time + 31_000 }) {
            LabProvider.SearchResult(listOf(video(2,channel(0))),2,2,1,"PARSING",null)
        }
        assertEquals(RefreshOutcome(1,1),failed)
        assertEquals(listOf(video(1,channel(0)).id()),lib.read { feed().map { it.id() } })
        refreshSubscriptions(lib, true, { time + 332_000 }) {
            lib.change { recSetting("languages", "ru") }
            page(video(3,channel(0)))
        }
        assertEquals(listOf(video(1,channel(0)).id()),lib.read { feed().map { it.id() } })
    }
}

private suspend fun <T> kotlinx.coroutines.sync.Mutex.withLockForTest(block: suspend () -> T): T {
    lock()
    try { return block() } finally { unlock() }
}
