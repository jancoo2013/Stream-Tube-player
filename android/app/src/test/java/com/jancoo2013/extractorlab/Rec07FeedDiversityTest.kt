// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class Rec07FeedDiversityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val now = 300 * DAY_MS
    // Fixed, predeclared seeds; no search for favorable samples. REC-10 weights
    // are probabilities, so coverage and adaptation are multi-sample properties.
    private val diversitySeeds = 0L until 12L
    private val adaptationSeeds = 0L until 16L
    // Real classifier topics, not preassigned scheduler buckets.
    private val keywords = linkedMapOf(
        "science" to "physics", "philosophy" to "philosophy",
        "technology" to "robotics", "history" to "archaeology",
        "economics" to "inflation", "politics" to "parliament",
        "entertainment" to "comedy", "sports" to "tennis",
        "cooking" to "baking", "travel" to "trekking",
        "gaming" to "minecraft", "motoring" to "motorcycle",
        "crafts" to "woodworking", "nature" to "wildlife",
        "languages" to "vocabulary", "chess" to "chess",
        "mathematics" to "algebra", "medicine" to "cardiology",
        "psychology" to "psychotherapy", "education" to "pedagogy",
        "law" to "jurisprudence", "business" to "marketing",
        "cybersecurity" to "cryptography", "electronics" to "soldering",
        "architecture" to "urbanism", "home_repair" to "plumbing",
        "photography" to "photography", "filmmaking" to "filmmaking",
        "art" to "watercolor", "design" to "typography"
    )
    private val titles = listOf("introductory overview", "practical examples",
        "essential concepts", "advanced techniques", "common mistakes",
        "detailed explanation", "beginner questions", "expert discussion",
        "fundamental principles", "useful exercises", "frequent misconceptions",
        "important discoveries", "helpful demonstrations", "complete summary")
    private val preferences = keywords.keys.mapIndexed { i, id ->
        ManualTopic(id, id, when(i) { 0 -> 95; 1 -> 40; else -> 5 })
    } + ManualTopic("pets", "Pets", 0)

    private fun seed(db: LibraryDb, generation: Int): Map<String, String> {
        val expected = linkedMapOf<String, String>()
        keywords.entries.forEachIndexed { index, (topic, keyword) ->
            val hits = titles.mapIndexed { variant, title ->
                val n = generation * 10000 + index * 100 + variant + 1
                val id = n.toString().padStart(11, '0')
                val channel = "UC" + n.toString().padStart(22, '0')
                expected[id] = topic
                LabProvider.Hit(id, "The $keyword: $title", channel, null,
                    300, -1, null, channel, now)
            }
            db.writeCache("manual:en:$topic:$keyword", hits, now + generation)
        }
        val excluded = LabProvider.Hit("99999999999", "The puppy and kitten", "Pets",
            null, 300, -1, null, "UC" + "p".repeat(22), now)
        db.writeCache("public:overview", listOf(excluded), now + generation)
        return expected
    }

    private fun assertDiverse(snapshot: FeedSnapshot, expected: Map<String, String>,
                              forbidden: Set<String>, engine2: Boolean) {
        assertEquals(engine2, snapshot.engine2Used)
        assertEquals(60, snapshot.rows.size)
        val ids = snapshot.rows.map { it.hit.id() }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.none { it in forbidden })
        assertTrue(ids.all { it in expected })
        for (row in snapshot.rows) {
            assertEquals(expected.getValue(row.hit.id()),
                ManualInterests.diversityTopic(row.score.candidate().item(), preferences, emptySet()))
        }
    }

    private fun assertCoverage(samples: List<FeedSnapshot>, expected: Map<String, String>, stage: String) {
        val counts = samples.flatMap { it.rows }.groupingBy { expected.getValue(it.hit.id()) }.eachCount()
        assertEquals("Missing real topics across $stage", keywords.keys, counts.keys)
        assertTrue("Strong topic should exceed weak topic across $stage: $counts",
            counts.getValue("science") > counts.getValue("design"))
    }

    @Test fun allThirtyTopicsSurviveActualEngine2FeedAndCatalogReplacement() {
        verifyFeed(true)
    }

    @Test fun allThirtyTopicsSurviveLegacyFeedAndCatalogReplacement() {
        verifyFeed(false)
    }

    @Test fun oneWatchReranksCachedCandidatesWithBothEngines() {
        for (engine2 in listOf(false,true)) {
            LibraryDb(context, "rec07b-adaptive-$engine2.db").use { db ->
                db.recSetting("engine2",engine2.toString())
                val saved = ManualInterests.encode(preferences)
                db.recSetting("manualTopics",saved)
                val catalog = seed(db,1)
                val time = now + 1
                val before = adaptationSeeds.map { db.recommendations(now=time, homeSeed=it) }
                val watched = before.asSequence().flatMap { it.rows.asSequence() }
                    .first { catalog[it.hit.id()] == "design" }.hit
                assertCoverage(before, catalog, "before watch, engine=$engine2")
                val epoch = db.policy().epoch
                fun watch(key: String, active: Long, covered: Long, seeks: Int = 0, skips: Int = 0) =
                    ViewingSummary(key,epoch,active,covered,covered,0,seeks,skips,0,false,120_000,
                        foregroundActive = active, foregroundCovered = covered)
                fun designCount(feed: FeedSnapshot) = feed.rows.count { catalog[it.hit.id()] == "design" }
                val meter = ViewingMeter()
                meter.running = true
                meter.anchor(0,0)
                // Seeks and sponsor skips re-anchor without contributing the jumped interval.
                meter.anchor(0,80_000)
                meter.anchor(0,110_000)
                meter.sample(2_000,112_000)
                assertFalse(db.saveViewing(watched,watch("skipped",meter.active,meter.unique,1,1),time))
                assertEquals(before.first().rows.map { it.hit.id() },
                    db.recommendations(now=time, homeSeed=adaptationSeeds.first).rows.map { it.hit.id() })

                db.watched(watched,time)
                val first = watch("first",120_000,120_000)
                assertTrue(db.saveViewing(watched,first,time))
                val after = adaptationSeeds.map { db.recommendations(now=time, homeSeed=it) }
                val beforeCount = before.sumOf(::designCount)
                val afterCount = after.sumOf(::designCount)
                assertTrue("Engine $engine2: $beforeCount → $afterCount across ${after.size} paired seeds",
                    afterCount > beforeCount)
                println("REC-07B engine2=$engine2 design $beforeCount/${before.size * 60} -> $afterCount/${after.size * 60}")
                assertCoverage(after, catalog, "after watch, engine=$engine2")
                after.forEach { assertDiverse(it, catalog, setOf(watched.id()), engine2) }
                assertEquals(saved,db.rows("SELECT value FROM settings WHERE name='rec.manualTopics'") {
                    it.getString(0)
                }.single())

                assertFalse(db.saveViewing(watched,first,time+1))
                val once = db.learned(time+1,true,recentTopicPolicy=db.policy()).recentTopicEvidence
                assertEquals(listOf(time),once.map { it.time() })
                assertTrue(db.saveViewing(watched,first.copy(key="second", visitKey="second"),time+1))
                val repeated = db.learned(time+1,true,recentTopicPolicy=db.policy()).recentTopicEvidence
                val base = mapOf("design" to 5.0)
                fun effective(signals: List<RecommendationModel.Evidence>, at: Long) =
                    RecentTopicPreferences.effective(base,listOf(ManualTopic("design","Design",5)),
                        signals,at) { true }.getValue("design")
                assertTrue(effective(repeated,time+1) > effective(once,time+1))
                assertTrue(effective(repeated,time+1+DAY_MS) < effective(repeated,time+1))
                assertEquals(0,db.learned(time+1+3*DAY_MS,true,recentTopicPolicy=db.policy()).recentTopicEvidence.size)

                db.recSetting("manualTopics",ManualInterests.encode(preferences.map {
                    if (it.id == "design") it.copy(weight=0) else it
                }))
                assertEquals(0,designCount(db.recommendations(now=time+1)))
                db.recSetting("manualTopics",ManualInterests.encode(preferences.map {
                    if (it.id == "science") it.copy(weight=100) else it
                }))
                val exclusive = db.recommendations(now=time+1).rows
                assertTrue(exclusive.isNotEmpty())
                assertTrue(exclusive.all { catalog[it.hit.id()] == "science" })
            }
        }
    }

    @Test fun explicitEngagementCanIntroduceAnUnconfiguredTopicFromCache() {
        LibraryDb(context, "rec07b-emerging.db").use { db ->
            val cooking = LabProvider.Hit("00000010001","The baking recipe","Kitchen",
                null,300,-1,null,"UC" + "1".repeat(22),now)
            val science = LabProvider.Hit("00000010002","The physics lesson","Science",
                null,300,-1,null,"UC" + "2".repeat(22),now)
            db.writeCache("public:overview",listOf(science,cooking),now)
            db.toggle(Shelf.FAVORITES,cooking,now)
            val data = db.learned(now,true,recentTopicPolicy=db.policy())
            assertTrue(RecentTopicPreferences.effective(emptyMap(),emptyList(),data.recentTopicEvidence,now) {
                true
            }.getValue("cooking") > 0)
            assertTrue(db.recommendations(now=now).rows.any { it.hit.id() == cooking.id() })
            db.toggle(Shelf.FAVORITES,cooking,now+1)
            assertTrue(db.learned(now+1,true,recentTopicPolicy=db.policy()).recentTopicEvidence.isEmpty())
        }
    }

    private fun verifyFeed(engine2: Boolean) {
        LibraryDb(context, "rec07-diverse-feed-$engine2.db").use { db ->
            db.recSetting("engine2", engine2.toString())
            db.recSetting("manualTopics", ManualInterests.encode(preferences))
            assertEquals(31, db.policy().manualTopics.size)
            val firstCatalog = seed(db, 1)
            val firstSamples = diversitySeeds.map { db.recommendations(now=now+1, homeSeed=it) }
            firstSamples.forEach { assertDiverse(it, firstCatalog, emptySet(), engine2) }
            assertCoverage(firstSamples, firstCatalog, "first pages, engine=$engine2")
            val firstIds = firstSamples.map { sample -> sample.rows.map { it.hit.id() }.toSet() }

            // Real selection entry point with consumed IDs excluded, not a reused scheduler.
            val secondSamples = diversitySeeds.mapIndexed { index, seed ->
                db.recommendations(now=now+1, excludeIds=firstIds[index],
                    previousPage=firstIds[index], homeSeed=seed).also {
                    assertDiverse(it, firstCatalog, firstIds[index], engine2)
                }
            }
            // Strong buckets may have been exhausted by the first page. Weak
            // buckets have ample stock: they must remain represented across
            // continuation samples, without forcing an exhausted topic back in.
            val weakTopics = preferences.filter { it.weight == 5 }.map { it.id }.toSet()
            val continuationTopics = secondSamples.flatMap { it.rows }
                .map { firstCatalog.getValue(it.hit.id()) }.toSet()
            assertEquals("Missing weak topics across second pages, engine=$engine2",
                weakTopics, continuationTopics.intersect(weakTopics))
            assertCoverage(firstSamples + secondSamples, firstCatalog, "successive pages, engine=$engine2")
            val secondIds = secondSamples.map { sample -> sample.rows.map { it.hit.id() }.toSet() }

            // Replace the underlying sources with fresh candidates, then rank new snapshots.
            val freshCatalog = seed(db, 2)
            val refreshed = diversitySeeds.mapIndexed { index, seed ->
                db.recommendations(now=now+2, previousPage=secondIds[index], homeSeed=seed).also {
                    assertDiverse(it, freshCatalog, firstIds[index] + secondIds[index], engine2)
                }
            }
            assertCoverage(refreshed, freshCatalog, "refreshed pages, engine=$engine2")
        }
    }
}
