// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class Rec06ProductionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val now = 300 * DAY_MS
    private val channel = "UC" + "c".repeat(22)
    private val other = "UC" + "d".repeat(22)
    private fun hit(n: Int, title: String, uploader: String? = channel) =
        LabProvider.Hit(n.toString().padStart(11,'0'), title, uploader, null, 300, -1, null, uploader, now)
    private fun page(vararg hits: LabProvider.Hit) = LabProvider.SearchResult(hits.toList(),hits.size,hits.size,0,null,null)

    @Test fun productionFeedActuallyInvokesAdaptiveRankerAndRollbackPreservesLibrary() {
        LibraryDb(context,"rec06-production-feed.db").use { db ->
            val a = hit(1,"Quantum gravity lecture")
            val b = hit(2,"Cooking recipes")
            db.toggle(Shelf.FAVORITES,a,now-DAY_MS)
            db.writeCache("public:overview",listOf(a,b),now)
            assertFalse(db.recommendations(now=now).engine2Used)
            db.recSetting("engine2","true")
            val result = db.recommendations(now=now)
            assertTrue(result.engine2Used)
            assertEquals(setOf(a.id(),b.id()),result.rows.map { it.hit.id() }.toSet())
            assertTrue(result.rows.all { "interest" in it.score.parts() && "exposure" in it.score.parts() })
            val refreshed = db.recommendations(now=now,previousPage=setOf(a.id()))
            assertEquals(-.045,refreshed.rows.first { it.hit.id()==a.id() }.score.parts().getValue("exposure"),.00001)
            db.recSetting("engine2","false")
            assertFalse(db.recommendations(now=now).engine2Used)
            assertEquals(listOf(a.id()),db.shelf(Shelf.FAVORITES).map { it.id() })
        }
    }

    @Test fun audioLanguagesOverrideTitlesWithoutRelaxingExclusionsInFeedAndNextVideo() {
        LibraryDb(context,"rec06-production-language.db").use { db ->
            val a = hit(3,"English science lecture",other)
            val b = hit(4,"English science documentary",channel)
            val c = hit(5,"12345",other)
            val d = hit(6,"English science talk",other)
            val e = hit(7,"English science interview",null)
            val current = hit(8,"The current video",other)
            val dual = hit(81,"История космической техники",other)
            db.writeCache("public:overview",listOf(a,b,c,d,e,current,dual),now)
            // A known nonpreferred audio language vetoes an otherwise matching title.
            db.execute("UPDATE videos SET rec_language='audio:ru' WHERE id=?",a.id())
            for (item in listOf(b,c,d,e)) db.execute("UPDATE videos SET rec_language='audio:en' WHERE id=?",item.id())
            db.execute("UPDATE videos SET rec_language='audio:ru,en' WHERE id=?",dual.id())
            db.recSetting("engine2","true")
            db.recSetting("languages","en")
            db.recSetting("unknownLanguage","true")
            db.exclude("channel",channel,"Blocked")
            db.exclude("video",d.id(),"Hidden")
            val feed = db.recommendations(now=now).rows
            assertEquals(setOf(c.id(),current.id(),dual.id()),feed.map { it.hit.id() }.toSet())
            assertTrue(feed.first { it.hit.id() == dual.id() }.reason.contains("Озвучка: English"))
            assertTrue(feed.first { it.hit.id() == current.id() }.reason.contains("Язык названия: English"))
            assertEquals(setOf(c.id(),dual.id()),db.recommendations(current,listOf(a,b,c,d,e,dual),now).rows.map { it.hit.id() }.toSet())
        }
    }

    @Test fun absoluteSlidersFilterIndividualVideosWithoutStoppingDiscovery() = runBlocking {
        val lib = Library(context,"rec06-production-strict.db")
        val a = hit(9,"The quantum physics lecture")
        val b = hit(10,"The cooking recipe")
        val c = hit(13,"The quantum physics cooking recipe")
        val d = hit(14,"The history documentary")
        val science = ManualTopic("science","Science",100)
        val cooking = ManualTopic("cooking","Cooking",0)
        lib.change {
            recSetting("engine2","true")
            recSetting("manualTopics",ManualInterests.encode(listOf(science,cooking)))
            writeCache("public:overview",listOf(a,b,c,d),now)
        }
        val result = lib.read { recommendations(now=now) }
        assertTrue(result.engine2Used)
        assertEquals(setOf(a.id()),result.rows.map { it.hit.id() }.toSet())
        val requested = mutableListOf<String>()
        val fetched = hit(15,"The astronomy and quantum physics lecture")
        val refresh = refreshRecommendations(lib,true,{now},fetch = { source ->
            requested += source
            page(fetched,b,c,d)
        })
        assertTrue(refresh.requests > 0)
        assertTrue(requested.all { it.startsWith("manual:") && ManualInterests.sourceTopic(it) == "science" })
        assertTrue(lib.read { recommendations(a,listOf(fetched,b,c,d),now).rows.any { it.hit.id()==fetched.id() } })
        assertTrue(lib.read { recommendations(a,listOf(fetched,b,c,d),now).rows.none { it.hit.id() in setOf(b.id(),c.id(),d.id()) } })
        lib.change { recSetting("manualTopics",ManualInterests.encode(listOf(cooking))) }
        val zeroOnly = lib.read { recommendations(now=now).rows.map { it.hit.id() }.toSet() }
        assertTrue(a.id() in zeroOnly && d.id() in zeroOnly)
        assertFalse(b.id() in zeroOnly || c.id() in zeroOnly)
    }

    @Test fun weakManualTopicCanBeDiscoveredAndSurvivesHomeRanking() = runBlocking {
        val lib = Library(context,"rec07a-production-weak.db")
        val candidate = hit(31,"The history documentary")
        lib.change {
            recSetting("engine2","true")
            recSetting("manualTopics",ManualInterests.encode(listOf(ManualTopic("history","History",15))))
        }
        val requested = mutableListOf<String>()
        refreshRecommendations(lib,true,{now},fetch = { source ->
            requested += source
            if (ManualInterests.sourceTopic(source) == "history") page(candidate) else page()
        })
        assertTrue(requested.any { ManualInterests.sourceTopic(it) == "history" })
        assertEquals(listOf(candidate.id()),lib.read { recommendations(now=now).rows.map { it.hit.id() } })
    }

    @Test fun coldStartAndPrivateSearchNeverInventPublicDynamicSources() = runBlocking {
        val lib = Library(context,"rec06-production-private.db")
        lib.change {
            recSetting("engine2","true")
            observe("query",term="private emerald workshop",now=now-DAY_MS)
            observe("query",term="private emerald workshop again",now=now)
        }
        val requests = mutableListOf<String>()
        refreshRecommendations(lib,true,{now},{ source -> requests += source; page(hit(11,"Public video")) })
        assertTrue(requests.isNotEmpty())
        assertTrue(requests.all { it.startsWith("public:") })
        assertFalse(requests.any { it.contains("private") || it.contains("emerald") })
        assertTrue(requests.size <= REFRESH_BUDGET)
        lib.change { resetProfile() }
        assertTrue(lib.read { rec06Replay(policy(),now,emptySet(),emptySet()).queries().isEmpty() })
    }

    @Test fun dynamicPublicWordingFlowsThroughActualRefreshAndUsesOpaqueCacheKeys() = runBlocking {
        val lib = Library(context,"rec06-production-semantic.db")
        lib.change {
            recSetting("engine2","true")
            val observations = SemanticFixtures.development.first().observations()
            observations.forEachIndexed { i, o ->
                val video = hit(100+i,"the " + o.title,if(i%2==0) channel else other)
                toggle(Shelf.FAVORITES,video,now-32*DAY_MS+o.occurredAtMs)
                execute("UPDATE videos SET rec_language='en' WHERE id=?",video.id())
            }
            observe("query",term="private emerald workshop",now=now)
        }
        val allowed = lib.read { rec06Replay(policy(),now,emptySet(),emptySet()).queries() }
        assertTrue("Expected supported public phrase",allowed.isNotEmpty())
        val requests = mutableListOf<String>()
        val found = hit(200,"verge escapement")
        refreshRecommendations(lib,true,{now},{ source -> requests += source; page(found) })
        val sent = requests.filter { it.startsWith("semantic:") }
        assertTrue(sent.isNotEmpty())
        assertTrue(sent.all { it in allowed && !it.contains("private emerald") })
        assertTrue(requests.size<=REFRESH_BUDGET)
        val stored = lib.read { rows("SELECT source FROM rec_requests") { it.getString(0) } }
        assertTrue(sent.all { semanticCacheKey(it) in stored })
        assertTrue(stored.none { it.startsWith("semantic:") })
        lib.change { resetProfile() }
        assertTrue(lib.read { rows("SELECT source FROM rec_cache WHERE source LIKE 'semantic-cache:%'") { it.getString(0) }.isEmpty() })
    }

    @Test fun fullMetadataCacheIsBoundToTitleEpochAndFreshness() {
        LibraryDb(context,"rec06-topic-metadata.db").use { db ->
            val a = hit(20,"Quantum gravity")
            val b = hit(21,"The science lecture")
            val description = "details ".repeat(180) + "general relativity"
            val original = requireNotNull(Rec06FullMetadata.capture(a.id(),a.id(),a.title(),description,true))
            db.writeCache("public:overview",listOf(a),now)
            db.metadata(b)
            db.storeTopicMetadata(a.id(),original,db.policy().epoch,now)
            assertNull(db.topicMetadata(a.id(),a.title(),now))
            db.recSetting("engine2","true")
            val epoch = db.policy().epoch
            db.storeTopicMetadata(a.id(),original,epoch,now)
            assertEquals(description,db.topicMetadata(a.id(),a.title(),now)?.description())
            assertNull(db.topicMetadata(a.id(),"Different title",now))
            assertNull(db.topicMetadata(a.id(),a.title(),now-1))
            assertNull(db.topicMetadata(a.id(),a.title(),now+REC_TOPIC_METADATA_TTL+1))
            db.storeTopicMetadata(b.id(),original,epoch,now)
            assertNull(db.topicMetadata(b.id(),b.title(),now))
            db.storeTopicMetadata(a.id(),null,epoch,now+1)
            assertNull(db.topicMetadata(a.id(),a.title(),now+1))
            db.storeTopicMetadata(a.id(),original,epoch,now+2)
            db.metadata(hit(20,"Changed title"))
            db.metadata(a)
            assertNull(db.topicMetadata(a.id(),a.title(),now+2))
            db.storeTopicMetadata(a.id(),original,epoch,now+3)
            db.resetProfile()
            assertNull(db.topicMetadata(a.id(),a.title(),now+3))
            db.storeTopicMetadata(a.id(),original,epoch,now+4)
            assertNull(db.topicMetadata(a.id(),a.title(),now+4))
            assertEquals(listOf(a.id()),db.rows("SELECT id FROM videos WHERE id=?",a.id()) { it.getString(0) })
        }
    }

    @Test fun diagnosticsUseFullCachedMetadataWithoutChangingProductionFiltering() {
        LibraryDb(context,"rec06-topic-shadow.db").use { db ->
            val a = hit(30,"The science of quantum gravity")
            val b = hit(31,"The science of black holes")
            db.recSetting("engine2","true")
            db.recSetting("languages","en")
            db.recSetting("manualTopics",ManualInterests.encode(listOf(ManualTopic("science","Science",100))))
            db.writeCache("public:overview",listOf(a,b),now)
            val description = "General relativity. " + "details ".repeat(180)
            db.storeTopicMetadata(a.id(),Rec06FullMetadata.capture(a.id(),a.id(),a.title(),description,true),
                db.policy().epoch,now)
            val ordinary = db.recommendations(now=now)
            assertNull(ordinary.topicAudit)
            assertEquals(setOf(a.id(),b.id()),ordinary.rows.map { it.hit.id() }.toSet())
            val audited = db.recommendations(now=now,includeTopicAudit=true)
            val report = requireNotNull(audited.topicAudit)
            assertEquals(2,report.sampled)
            assertEquals(1,report.completeMetadata)
            assertEquals(1,report.hypotheticalPass)
            assertEquals(1,report.uncertain)
            assertEquals(ordinary.rows,audited.rows)
            val expired = requireNotNull(db.recommendations(now=now+REC_TOPIC_METADATA_TTL+1,includeTopicAudit=true).topicAudit)
            assertEquals(0,expired.completeMetadata)
            assertEquals(0,expired.hypotheticalPass)
        }
    }

    @Test fun blockedSubscriptionResponseCannotReplaceFeedAfterExclusion() = runBlocking {
        val lib = Library(context,"rec06-stale-subscription.db")
        val old = hit(40,"The existing upload",channel)
        val late = hit(41,"The late upload",channel)
        lib.change {
            recSetting("engine2","true")
            execute("INSERT INTO subscriptions(id,name) VALUES(?,?)",channel,"Channel")
            replaceFeed(channel,listOf(old),now-DAY_MS)
        }
        var calls = 0
        val result = lib.recommendationRefresh.withLock {
            discoverSubscriptionsLocked(lib,true,1,{now},fetch = {
                calls++
                lib.change { exclude("channel",channel,"Blocked") }
                page(late)
            })
        }
        assertEquals(1,calls)
        assertEquals(1,result.requests)
        assertEquals(listOf(old.id()),lib.read { feed().map { it.id() } })
        assertTrue(lib.read { recommendations(now=now).rows.isEmpty() })
    }

    @Test fun recommendationRefreshRejectsResultsAfterNonPolicyRevisionChange() = runBlocking {
        val lib = Library(context,"rec06-stale-exclusion.db")
        val late = hit(42,"The late public video",channel)
        lib.change { recSetting("engine2","true") }
        var calls = 0
        refreshRecommendations(lib,true,{now},fetch = {
            calls++
            lib.change { exclude("video",late.id(),"Hidden") }
            page(late)
        })
        assertEquals(1,calls)
        assertTrue(lib.read { rows("SELECT video_id FROM rec_cache") { it.getString(0) }.isEmpty() })
    }

    @Test fun changedPolicyRejectsInFlightRefreshAndDisablesLearnedPath() = runBlocking {
        val lib = Library(context,"rec06-production-stale.db")
        lib.change { recSetting("engine2","true") }
        val a = hit(12,"Stale public video")
        refreshRecommendations(lib,true,{now},{
            lib.change { recSetting("engine2","false") }
            page(a)
        })
        assertFalse(lib.read { recommendations(now=now).engine2Used })
        assertTrue(lib.read { rows("SELECT video_id FROM rec_cache") { it.getString(0) }.isEmpty() })
    }
}
