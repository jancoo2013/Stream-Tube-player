// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionFeedIntegrationTest {
    private val now = System.currentTimeMillis()
    private val context get() = RuntimeEnvironment.getApplication()
    private val observed = hit(70, 'a', "Quantum physics resonance experiments")

    private fun hit(n: Int, channel: Char, title: String) = LabProvider.Hit(
        n.toString().padStart(11, '0'), title, "Studio", null, 30, -1, null,
        "UC" + channel.toString().repeat(22), now
    )

    private fun summary(p: LearningPolicy, key: String = "view", covered: Long = 12_000) =
        ViewingSummary(key, p.epoch, covered, covered, covered, 0, 0, 0, 0, false, 30_000,
            foregroundActive = covered, foregroundCovered = covered)

    private suspend fun watch(library: Library, hit: LabProvider.Hit = observed, key: String = "view") {
        library.change { watched(hit, now) }
        library.recordViewing(hit, library.read { summary(policy(), key) }, now)
        library.read { Unit } // The playback checkpoint runs on the same FIFO executor.
    }

    @Test fun liveCheckpointReachesBothHomeEnginesWithoutCompletion() = runBlocking {
        for (engine2 in listOf(false, true)) {
            val library = Library(context, "session-home-$engine2.db")
            library.change {
                recSetting("engine2", engine2.toString())
                writeCache("public:overview", listOf(hit(1, 'a', "Practical demonstrations"),
                    hit(2, 'b', "Quantum physics resonance"), hit(3, 'c', "Sourdough baking")), now)
            }
            watch(library)
            val feed = library.read { recommendations(now = now) }
            assertEquals(engine2, feed.engine2Used)
            assertTrue(feed.rows.first { it.hit.id() == hit(1, 'a', "").id() }.score.parts().getValue("session") > 0.0)
            assertFalse(feed.rows.any { it.hit.id() == observed.id() })
            assertEquals(1L, library.sessionVisitRevision.value)
            assertEquals(0L, library.read { rows("SELECT ended FROM rec_evidence WHERE key='view'") { it.getLong(0) }.single() })
        }
    }

    @Test fun weakCheckpointsChangeOnlyThematicRankingInBothEngines() = runBlocking {
        for (engine2 in listOf(false, true)) {
            val library = Library(context, "weak-session-home-$engine2.db")
            val sameChannel = hit(1, 'a', "Practical demonstrations")
            val related = hit(2, 'b', "Quantum physics resonance")
            library.change {
                recSetting("engine2", engine2.toString())
                writeCache("public:overview", listOf(sameChannel, related), now)
                watched(observed, now)
            }
            val weak = library.read { summary(policy(), covered = 8_000) }
            repeat(6) { library.recordViewing(observed, weak.copy(visitKey = "opening$it"), now) }
            library.read {
                val data = learned(now, true, recentTopicPolicy = policy())
                assertTrue(data.profile.recent.isEmpty())
                assertTrue(data.recentTopicEvidence.isEmpty())
                assertTrue(confirmedWatchCounts().isEmpty())
                val feed = recommendations(now = now)
                fun bonus(video: LabProvider.Hit) = feed.rows.single { it.hit.id() == video.id() }.score.parts()["session"] ?: 0.0
                assertTrue(bonus(related) > 0.0)
                assertEquals(0.0, bonus(sameChannel), 0.0)
            }
            assertEquals(0L, library.sessionVisitRevision.value)
            assertTrue(library.sessionRevision.value > 0L)
        }
    }

    @Test fun sessionDoesNotRewriteThePersistedProfileOrManualWeights() = runBlocking {
        val library = Library(context, "session-profile.db")
        val manual = listOf(ManualTopic("cooking", "Cooking", 35))
        library.change {
            recSetting("manualTopics", ManualInterests.encode(manual))
            observe("favorite", hit(11, 'b', "Baking recipes"), now = now - DAY_MS)
        }
        library.read {
            val before = learned(now, true).profile.longTerm.toMap()
            val beforeSliders = policy().manualTopics
            sessionPreferences.record(observed, summary(policy()), now)
            recommendations(now = now)
            assertEquals(before, learned(now, true).profile.longTerm)
            assertEquals(beforeSliders, policy().manualTopics)
        }
    }

    @Test fun absoluteSlidersKeepPriorityOverSessionSignals() = runBlocking {
        val library = Library(context, "session-sliders.db")
        for (weights in listOf(listOf(0, 50), listOf(60, 100))) {
            library.change {
                recSetting("manualTopics", ManualInterests.encode(listOf(
                    ManualTopic("science", "Science", weights[0]), ManualTopic("cooking", "Cooking", weights[1])
                )))
                writeCache("public:overview", listOf(hit(1, 'a', "Quantum physics documentary"),
                    hit(2, 'b', "Bread baking recipes")), now)
                sessionPreferences.record(observed, summary(policy()), now)
            }
            val feed = library.read { recommendations(now = now) }
            assertEquals(listOf(hit(2, 'b', "").id()), feed.rows.map { it.hit.id() })
            assertEquals(0.0, feed.rows.single().score.parts()["session"] ?: 0.0, 0.0)
        }
    }

    @Test fun exclusiveTopicAdmitsSessionReinforcementOnlyWithinItsBoundaries() = runBlocking {
        for (engine in listOf(false, true)) {
            val library = Library(context, "exclusive-session-$engine.db")
            val scienceVisit = hit(70, 'a', "The science of quantum physics resonance")
            val sameChannel = hit(1, 'a', "The science of telescope optics")
            val similarlyTitled = hit(2, 'b', "The science of quantum physics resonance tutorial")
            val unrelated = hit(3, 'a', "The bread baking guide")
            val otherLanguage = hit(4, 'a', "Квантовая физика и эксперименты")
            val manual = listOf(ManualTopic("science", "Science", 100), ManualTopic("cooking", "Cooking", 0))
            library.change {
                recSetting("engine2", engine.toString())
                recSetting("languages", "en")
                recSetting("manualTopics", ManualInterests.encode(manual))
                writeCache("public:overview", listOf(scienceVisit, sameChannel, similarlyTitled, unrelated, otherLanguage), now)
                watched(scienceVisit, now)
            }
            val snapshot = library.read { summary(policy(), covered = 8_000) }
            library.recordViewing(scienceVisit, snapshot, now)
            library.read {
                val evidence = sessionEvidence(policy(), now, emptySet(), emptySet())
                assertTrue(evidence.channelWeights.isEmpty())
                assertEquals(1, evidence.weakTopics.size)
                val rows = recommendations(now = now).rows
                val related = rows.single { it.hit.id() == similarlyTitled.id() }
                assertTrue(related.score.parts().getValue("session") > 0.0)
                assertFalse(rows.any { it.hit.id() in setOf(unrelated.id(), otherLanguage.id()) })
            }
            library.recordViewing(scienceVisit, library.read { summary(policy(), covered = 12_000) }, now + 1)
            library.read {
                val evidence = sessionEvidence(policy(), now + 1, emptySet(), emptySet())
                assertTrue(evidence.channelWeights.getValue(scienceVisit.channelId()) > 0.0)
                val cards = recommendations(now = now + 1).rows
                assertTrue(cards.single { it.hit.id() == sameChannel.id() }.score.parts().getValue("session") > 0.0)
                assertFalse(cards.any { it.hit.id() in setOf(unrelated.id(), otherLanguage.id()) })
                assertEquals(ManualInterests.encode(manual), rows("SELECT value FROM settings WHERE name='rec.manualTopics'") {
                    it.getString(0)
                }.single())
            }
        }
    }

    @Test fun turningOffLearningOrPersonalizationClearsTheSessionAndRejectsLateCheckpoints() = runBlocking {
        for (setting in listOf("learning", "personal")) {
            val library = Library(context, "session-$setting.db")
            watch(library)
            val old = library.read { summary(policy(), "old") }
            library.change { recSetting(setting, "false") }
            library.recordViewing(observed, old, now)
            library.change { recSetting(setting, "true") }
            library.read {
                assertTrue(sessionEvidence(policy(), now, emptySet(), emptySet()).topics.isEmpty())
            }
            assertEquals(1L, library.sessionVisitRevision.value)
        }
    }

    @Test fun hiddenVideoAndBlockedChannelCannotInfluenceTheSessionOrLeakIntoHome() = runBlocking {
        val library = Library(context, "session-blocked.db")
        val related = hit(1, 'a', "Quantum physics experiments")
        library.change {
            writeCache("public:overview", listOf(observed, related, hit(2, 'b', "Quantum physics simulation")), now)
        }
        watch(library)
        for ((kind, id) in listOf("video" to observed.id(), "channel" to observed.channelId())) {
            library.change { exclude(kind, id, "Excluded") }
            library.read {
                val excluded = exclusions()
                val source = sessionEvidence(policy(), now, excluded.filter { it.first == "channel" }.map { it.second }.toSet(),
                    excluded.filter { it.first == "video" }.map { it.second }.toSet())
                assertTrue(source.topics.isEmpty())
                val feed = recommendations(now = now)
                assertFalse(feed.rows.any { it.hit.id() == observed.id() })
                if (kind == "channel") assertFalse(feed.rows.any { it.hit.id() == related.id() })
            }
        }
    }

    @Test fun rerankingKeepsExposedCardsAndContinuationNeverRepeatsThem() = runBlocking {
        val library = Library(context, "session-paging.db")
        library.change {
            for ((source, ids) in listOf("public:overview" to (1..35), "public:other" to (36..65))) {
                val ordinary = ids.map { hit(it, 'b' + it % 15, "Bakery lesson batch${it.toString(36)}") }
                val related = (80..85).map { hit(it, 'a', "Quantum physics resonance file${it.toString(36)}") }
                writeCache(source, related + ordinary, now)
            }
        }
        val initial = readHomeCapture(library, 0, 0, emptySet(), emptySet())
        val exposed = initial.feed.rows.take(5).map { it.hit.id() }
        watch(library)
        val updated = readHomeCapture(library, 0, 0, emptySet(), emptySet(), initial, exposed = exposed.toSet())
        assertEquals(exposed, updated.feed.rows.take(5).map { it.hit.id() })
        assertNotEquals(initial.feed.rows.drop(5).take(10).map { it.hit.id() }, updated.feed.rows.drop(5).map { it.hit.id() })
        val next = readHomeCapture(library, 0, 0, emptySet(), emptySet(), updated, append = true)
        val nextIds = next.feed.rows.map { it.hit.id() }
        assertEquals(updated.feed.rows.map { it.hit.id() }, nextIds.take(updated.feed.rows.size))
        assertTrue(nextIds.size > updated.feed.rows.size)
        assertEquals(nextIds.size, nextIds.toSet().size)
    }

    @Test fun sessionRankingKeepsTheRepeatWatchBudgetAndRequiresTwoVisits() = runBlocking {
        val library = Library(context, "session-repeats.db")
        val once = hit(1, 'a', "Quantum physics experiments")
        val twice = hit(2, 'a', "Quantum physics simulations")
        library.change {
            for (hit in listOf(once, twice)) {
                watched(hit, now)
                saveViewing(hit, summary(policy(), hit.id()), now)
            }
            saveViewing(twice, summary(policy(), "second"), now)
            writeCache("public:overview", listOf(once, twice) + (3..55).map {
                hit(it, 'b' + it % 14, "Quantum physics tutorial file${it.toString(36)}")
            }, now)
        }
        watch(library)
        val rows = library.read { recommendations(now = now).rows }
        assertFalse(rows.any { it.hit.id() == once.id() })
        assertTrue(rows.any { it.hit.id() == twice.id() && it.repeatWatch })
        for (size in rows.indices) assertTrue(rows.take(size + 1).count { it.repeatWatch } * 20 <= size + 1)
    }

    @Test fun meaningfulDiscoveryStaysPendingThroughGlobalAndSourceCooldowns() = runBlocking {
        val library = Library(context, "deferred-session.db")
        val visitHit = hit(70, 'a', "The documentary about port logistics")
        watch(library, visitHit)
        val visit = library.sessionVisitRevision.value
        val target = "channel:" + visitHit.channelId()
        var time = now
        library.lastSessionDiscoveryAt = now
        library.change { execute("INSERT INTO rec_requests VALUES(?,?,?,?)", target, now, 0, 1) }
        val coordinator = HomeSessionDiscovery()
        fun exhausted() = LabProvider.SearchResult(emptyList(), 0, 0, 0, null, null)
        suspend fun discover() = refreshRecommendations(library, false, { time }, sessionVisit = visit,
            fetch = { exhausted() })
        coordinator.readyAt(visit, time)
        val global = discover()
        assertEquals(RefreshOutcome(0, 0, SessionDiscoveryResult.Deferred(now + HOME_PAGE_RETRY_MS)), global)
        coordinator.record(visit, checkNotNull(global.session), time)
        time = checkNotNull(coordinator.readyAt(visit, time))
        val source = discover()
        assertEquals(RefreshOutcome(0, 0, SessionDiscoveryResult.Deferred(now + 5 * 60_000L)), source)
        coordinator.record(visit, checkNotNull(source.session), time)
        time = checkNotNull(coordinator.readyAt(visit, time))
        val completed = discover()
        assertEquals(SessionDiscoveryResult.Completed, completed.session)
        assertTrue(completed.requests in 1..2)
        assertEquals(0, completed.failures)
        coordinator.record(visit, checkNotNull(completed.session), time)
        assertNull(coordinator.readyAt(visit, time + HOME_PAGE_RETRY_MS))
    }

    @Test fun failedDiscoveryBacksOffAndStopsAfterTwoFailedBatches() = runBlocking {
        val library = Library(context, "failed-session.db")
        watch(library, hit(70, 'a', "The documentary about port logistics"))
        val visit = library.sessionVisitRevision.value
        val pending = HomeSessionDiscovery()
        var time = now
        repeat(2) { index ->
            time = checkNotNull(pending.readyAt(visit, time))
            val result = refreshRecommendations(library, false, { time }, sessionVisit = visit,
                fetch = { throw ProviderFailure("NETWORK_IO") })
            assertTrue(result.requests in 1..2)
            assertEquals(result.requests, result.failures)
            val failed = result.session as SessionDiscoveryResult.Failed
            if (index == 0) assertEquals(time + 5 * 60_000L, failed.retryAt)
            assertTrue(failed.retryAt > time)
            pending.record(visit, failed, time)
        }
        assertNull(pending.readyAt(visit, time + 15 * 60_000L))
    }

    @Test fun cancelledDiscoveryReleasesItsSourceClaimAndNewVisitTakesPriority() = runBlocking {
        withTimeout(10_000) {
            val library = Library(context, "cancelled-session.db")
            watch(library)
            val oldVisit = library.sessionVisitRevision.value
            val started = CompletableDeferred<String>()
            val old = async {
                refreshRecommendations(library, false, { now }, sessionVisit = oldVisit, fetch = {
                    started.complete(it)
                    awaitCancellation()
                })
            }
            val abandoned = started.await()
            val newest = hit(71, 'b', "Bread baking recipes")
            watch(library, newest, key = "newest")
            old.cancelAndJoin()
            assertTrue(library.read { rows("SELECT source FROM rec_requests WHERE source=?", abandoned) { true }.isEmpty() })
            val requests = mutableListOf<String>()
            val updated = refreshRecommendations(library, false, { now + HOME_PAGE_RETRY_MS },
                sessionVisit = library.sessionVisitRevision.value, fetch = {
                    requests += it
                    LabProvider.SearchResult(emptyList(), 0, 0, 0, null, null)
                })
            assertEquals(SessionDiscoveryResult.Completed, updated.session)
            assertEquals("channel:" + newest.channelId(), requests.first())
            assertTrue(requests.size <= 2)
        }
    }

    @Test fun staleSessionDiscoveryDropsInFlightResultsAndDoesNotRequestAnotherPage() = runBlocking {
        withTimeout(10_000) {
            val library = Library(context, "session-discovery.db")
            watch(library)
            val visit = library.sessionVisitRevision.value
            val request = CompletableDeferred<String>()
            val response = CompletableDeferred<LabProvider.SearchResult>()
            val pending = async {
                refreshRecommendations(library, manual = false, now = { now }, sessionVisit = visit, fetch = {
                    assertTrue(request.complete(it))
                    response.await()
                })
            }
            assertEquals("channel:" + observed.channelId(), request.await())
            watch(library, hit(71, 'b', "Bread baking recipes"), key = "new")
            val stale = hit(9, 'a', "Quantum physics experiments")
            response.complete(LabProvider.SearchResult(listOf(stale), 1, 1, 0, null, null))
            assertEquals(RefreshOutcome(1, 0, SessionDiscoveryResult.Cancelled), pending.await())
            assertFalse(library.read { recommendations(now = now).rows.any { it.hit.id() == stale.id() } })
        }
    }
}
