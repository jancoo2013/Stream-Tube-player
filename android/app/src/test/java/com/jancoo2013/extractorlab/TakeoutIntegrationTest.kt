// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.jancoo2013.extractorlab.RecommendationModel as Model

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TakeoutIntegrationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli()
    private val channel = "UC" + "a".repeat(22)
    private val other = "UC" + "b".repeat(22)
    private val watched = "watched0001"
    private val manual = listOf(ManualInterests.defaults.first { it.id == "politics" }.copy(weight = 0))
    private fun topics(text: String) = ManualInterests.importTopicMask(Model.item("", "", text, null, null, 0, 0))
    private fun watch(video: String, time: Long, title: String, uploader: String? = channel) =
        TakeoutEvent("watch:$video:$time", TakeoutKind.WATCH, video, uploader, time, topics(title))
    private fun subscription(id: String = channel, title: String = "Chess Club") =
        TakeoutEvent("sub:$id", TakeoutKind.SUBSCRIPTION, null, id, null, topics(title))
    private fun preview(vararg events: TakeoutEvent): TakeoutPreview {
        val accumulator = ImportSignalAccumulator(now)
        events.forEach(accumulator::add)
        return TakeoutPreview(events.groupingBy { it.kind }.eachCount(), 0, 0, accumulator.build().topics)
    }
    private fun hit(id: String, title: String, uploader: String = channel) =
        LabProvider.Hit(id, title, "Synthetic channel", null, 900, -1, null, uploader, now - DAY_MS)
    private fun page(vararg hits: LabProvider.Hit) =
        LabProvider.SearchResult(hits.toList(), hits.size, hits.size, 0, null, null)

    @Test fun recencyAndRepeatStrengthsOutrankIsolatedAccidentalHistory() {
        val accumulator = ImportSignalAccumulator(now)
        accumulator.add(watch(watched, now - DAY_MS, "Astronomy physics"))
        accumulator.add(watch(watched, now - 2 * DAY_MS, "Astronomy physics"))
        accumulator.add(watch("ancient0001", now - 366 * DAY_MS, "Medieval archaeology", other))
        accumulator.add(watch("ancient0002", now - 367 * DAY_MS, "Medieval archaeology", other))
        accumulator.add(watch("isolated001", now - DAY_MS, "Cooking recipes", null))
        accumulator.add(TakeoutEvent("query:one", TakeoutKind.SEARCH, null, null, now, topics("Football")))
        val model = accumulator.build()
        assertTrue(model.topics.getValue("science").relevance > model.topics.getValue("history").relevance)
        assertFalse("cooking" in model.topics)
        assertFalse("sports" in model.topics)
    }

    @Test fun mergeIsIdempotentAndDatabaseContainsNoOriginalActivityOrChannelIds() = runBlocking {
        val library = Library(context, "takeout-private-merge.db")
        val sample = preview(subscription(), watch(watched, now - DAY_MS, "Astronomy physics"))
        library.change {
            recSetting("manualTopics", ManualInterests.encode(manual))
            exclude("channel", other, "blocked")
            observe("query", term = "woodworking", now = now)
            applyTakeout(sample, TakeoutMode.MERGE)
        }
        val original = library.read { learned(now, true) }
        val revision = library.read { policy().takeoutRevision }
        library.change { applyTakeout(sample, TakeoutMode.MERGE) }
        library.read {
            val after = learned(now, true)
            assertEquals(revision, policy().takeoutRevision)
            assertEquals(original.imported, after.imported)
            assertEquals(original.profile.longTerm, after.profile.longTerm)
            assertEquals(manual, policy().manualTopics)
            assertEquals(setOf("chess"), after.imported.topics.keys)
            assertTrue(after.subscribed.isEmpty())
            assertTrue(after.seen.isEmpty())
            assertTrue(after.seeds.isEmpty())
            assertTrue(rows("SELECT id FROM videos WHERE id=?", watched) { true }.isEmpty())
            assertTrue(rows("SELECT 1 FROM rec_evidence WHERE term=?", channel) { true }.isEmpty())
            assertEquals(listOf(Triple("channel", other, "blocked")), exclusions())
            assertTrue(rows("SELECT name FROM sqlite_master WHERE name='rec_takeout'") { it.getString(0) }.isEmpty())
            val stored = rows("SELECT topic,recent,long_term FROM rec_import_topics") {
                Triple(it.getString(0), it.getDouble(1), it.getDouble(2))
            }
            assertEquals(1, stored.size)
            assertEquals("chess", stored.single().first)
            assertTrue(stored.single().second >= 0.0)
        }
        // Extra archive adds a new category, not an event-level record.
        library.change { applyTakeout(preview(subscription().copy(topics = topics("Quantum physics"))), TakeoutMode.MERGE) }
        assertEquals(setOf("chess", "science"), library.read { learned(now, true).imported.topics.keys })
    }

    @Test fun replacementAndRemovalKeepManualRulesAndLocalLibrary() = runBlocking {
        val localFavorite = hit("favorite001", "Woodworking")
        val library = Library(context, "takeout-private-replace.db")
        library.change {
            recSetting("manualTopics", ManualInterests.encode(manual))
            exclude("channel", other, "blocked")
            watched(localFavorite, now)
            toggle(Shelf.FAVORITES, localFavorite, now)
            observe("query", term = "old searches", now = now)
            applyTakeout(preview(subscription(other, "Medieval history")), TakeoutMode.MERGE)
            applyTakeout(preview(subscription()), TakeoutMode.REPLACE_LEARNED)
        }
        library.read {
            val imported = learned(now, true).imported
            assertEquals(setOf("chess"), imported.topics.keys)
            assertEquals(manual, policy().manualTopics)
            assertEquals(localFavorite.id(), shelf(Shelf.HISTORY).single().id())
            assertEquals(localFavorite.id(), shelf(Shelf.FAVORITES).single().id())
            assertEquals(listOf(Triple("channel", other, "blocked")), exclusions())
        }
        library.change {
            writeCache("import-topic:en:chess", listOf(hit("imported001", "Chess")), now)
            removeTakeout()
        }
        library.read {
            assertFalse(hasTakeout())
            assertEquals(0, learned(now, true).imported.records)
            assertEquals(manual, policy().manualTopics)
            assertTrue(rows("SELECT 1 FROM rec_cache WHERE source GLOB 'import-*'") { true }.isEmpty())
        }
    }

    @Test fun failedUpdateRollsBackAndKeepsPreviousAggregate() {
        LibraryDb(context, "takeout-private-atomic.db").use { db ->
            db.transaction { db.applyTakeout(preview(subscription()), TakeoutMode.MERGE) }
            try {
                db.transaction {
                    db.applyTakeout(preview(subscription(other, "Medieval history")), TakeoutMode.REPLACE_LEARNED)
                    error("simulated write failure")
                }
                fail("Expected rollback")
            } catch (_: IllegalStateException) {
                assertEquals(setOf("chess"), db.learned(now, true).imported.topics.keys)
            }
        }
    }

    @Test fun refreshUsesOnlyBroadTopicQueriesAndRespectsZeroPercent() = runBlocking {
        val library = Library(context, "takeout-private-refresh.db")
        library.change {
            recSetting("manualTopics", ManualInterests.encode(manual))
            applyTakeout(preview(subscription(), watch(watched, now - DAY_MS, "Quantum physics"),
                watch("another0001", now - 2 * DAY_MS, "Quantum physics"),
                TakeoutEvent("search:private", TakeoutKind.SEARCH, null, null, now, topics("cooking"))),
                TakeoutMode.MERGE)
        }
        val sources = mutableListOf<String>()
        val relevant = hit("relevant001", "Physics lecture")
        val excluded = hit("politics001", "Political elections")
        refreshRecommendations(library, false, { now }, fetch = { source ->
            sources += source
            if (source.startsWith("import-")) page(relevant, excluded)
            else page(hit("public00001", "Cooking tutorial", other))
        })
        assertTrue(sources.any { it.startsWith("import-topic:") && it.endsWith(":science") })
        assertTrue(sources.none { it.contains(channel) || it.contains(watched) || it.contains("private") })
        val feed = library.read { recommendations(now = now) }
        assertTrue(feed.personalized)
        assertTrue(feed.rows.any { it.hit.id() == relevant.id() })
        assertFalse(feed.rows.any { it.hit.id() == excluded.id() })
    }

    @Test fun exclusiveManualTopicOverridesImportedEvidence() = runBlocking {
        val library = Library(context, "takeout-private-exclusive.db")
        val science = ManualInterests.defaults.first { it.id == "science" }.copy(weight = 100)
        library.change {
            recSetting("manualTopics", ManualInterests.encode(listOf(science) + manual))
            applyTakeout(preview(subscription(), subscription(other)), TakeoutMode.REPLACE_LEARNED)
        }
        val relevant = hit("science0001", "Physics of black holes")
        val both = hit("overlap0001", "Political elections and physics")
        val wrong = hit("noscience01", "Travel video", other)
        val requests = mutableListOf<String>()
        refreshRecommendations(library, false, { now }, {
            requests += it
            page(relevant, both, wrong)
        })
        assertTrue(requests.isNotEmpty() && requests.all { ManualInterests.sourceTopic(it) == "science" })
        assertEquals(listOf(relevant.id()), library.read { recommendations(now = now).rows.map { it.hit.id() } })
    }

    @Test fun removalInvalidatesInFlightImportDiscovery() = runBlocking {
        val library = Library(context, "takeout-private-inflight.db")
        library.change { applyTakeout(preview(subscription()), TakeoutMode.MERGE) }
        val requested = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val request = async {
            refreshRecommendations(library, false, { now }, { source ->
                assertTrue(source.startsWith("import-topic:"))
                requested.complete(Unit)
                resume.await()
                page(hit("relevant001", "Chess game analysis"))
            })
        }
        requested.await()
        library.change { removeTakeout() }
        resume.complete(Unit)
        request.await()
        assertTrue(library.read { rows("SELECT source FROM rec_cache") { it.getString(0) } }.isEmpty())
    }

    @Test fun unclassifiableImportDoesNotWriteAnyProfile() {
        LibraryDb(context, "takeout-private-empty.db").use { db ->
            assertEquals(TakeoutIssue.EMPTY, assertThrows(TakeoutException::class.java) {
                db.transaction {
                    db.applyTakeout(preview(TakeoutEvent("sub:$channel",
                        TakeoutKind.SUBSCRIPTION, null, channel, null, 0)), TakeoutMode.MERGE)
                }
            }.issue)
            assertFalse(db.hasTakeout())
        }
    }

    @Test fun importedSlidersControlRealFeedAndKeepUntouchedImportEvidence() = runBlocking {
        val library = Library(context, "takeout-private-sliders.db")
        val aggregate = mapOf("chess" to ImportedWeight(4.0, 0.0),
            "aviation" to ImportedWeight(2.0, 0.0), "military" to ImportedWeight(1.0, 0.0))
        val aircraft = hit("aircraft001", "Aircraft aerodynamics explained")
        val chess = hit("chess000001", "Chess game analysis explained")
        val unknown = hit("unknown0001", "Chess game analysis")
        // Language eligibility is independent of imported interest strength.
        assertEquals("Aircraft fixture language", "en", ContentLanguages.infer(aircraft.title(), null))
        assertEquals("Chess fixture language", "en", ContentLanguages.infer(chess.title(), null))
        assertNull("Ambiguous title must remain unknown", ContentLanguages.infer(unknown.title(), null))
        library.change {
            recSetting("languages", "en")
            applyTakeout(TakeoutPreview(emptyMap(), 0, 0, aggregate), TakeoutMode.MERGE)
            writeCache("public:overview", listOf(aircraft, chess, unknown), now)
        }
        val sliders = library.read { ManualInterests.importedSliders(importedSignals(policy().takeoutRevision)) }
        assertEquals("Relative 50% threshold", listOf("chess", "aviation"), sliders.map { it.id })
        assertEquals("Both English fixtures and no ambiguous-language video before editing", setOf(aircraft.id(), chess.id()), library.read { recommendations(now = now).rows.map { it.hit.id() }.toSet() })
        library.change {
            val edited = ManualInterests.withWeight(sliders, "aviation", 0)
            recSetting("manualTopics", ManualInterests.encode(
                ManualInterests.editorOverrides(edited, sliders, emptyList(), setOf("aviation"))))
        }
        library.read {
            assertEquals("Manual exclusion saved", 0, policy().manualTopics.single().weight)
            assertEquals("Raw aggregate remains unchanged", aggregate, importedSignals(policy().takeoutRevision).topics)
            assertFalse("Manual override suppresses imported aviation weight", learned(now, true).profile.importedRecent.containsKey("aviation"))
            assertTrue("Untouched chess prior remains", learned(now, true).profile.importedRecent.containsKey("chess"))
            assertEquals("Only the eligible chess video remains after aviation exclusion", listOf(chess.id()), recommendations(now = now).rows.map { it.hit.id() })
        }
        LibraryDb(context, "takeout-private-sliders.db").use { reopened ->
            assertEquals("aviation", reopened.policy().manualTopics.single().id)
            assertEquals(0, reopened.policy().manualTopics.single().weight)
        }
    }

    @Test fun optionalSkipLeavesFreshPersonalizationEmpty() = runBlocking {
        val library = Library(context, "takeout-private-skip.db")
        assertEquals(OnboardingExit.SKIPPED, OnboardingProgress().skip().outcome)
        assertFalse(library.read { hasTakeout() })
        assertFalse(library.read { learned(now, true).hasInterests })
        assertTrue(library.read { policy().manualTopics.isEmpty() })
    }
}
