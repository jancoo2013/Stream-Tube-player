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
@Config(sdk=[34])
class RecommendationIntegrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val now = 300*DAY_MS
    private val channel = "UC"+"c".repeat(22)
    private fun hit(n: Int, topic: String="орбита", uploader: String?=channel) =
        LabProvider.Hit(n.toString().padStart(11,'0'),topic+" "+('a'+n%26),uploader,null,300,-1,null,uploader,now)
    private fun page(vararg hits: LabProvider.Hit) = LabProvider.SearchResult(hits.toList(),hits.size,hits.size,0,null,null)
    private fun view(key: String, epoch: Long=0) =
        ViewingSummary(key,epoch,120000,240000,180000,60000,1,1,1,false,300000,
            foregroundActive = 120_000, foregroundCovered = 180_000)

    @Test fun freshInstallHasNoTopicsAndPublicDiscovery() = runBlocking {
        val library = Library(context, "clean-install.db")
        library.read {
            val p = policy()
            assertTrue(p.manualTopics.isEmpty())
            assertTrue(ManualInterests.sources(p).isEmpty())
            assertTrue(p.languages.isEmpty())
            assertTrue(rows("SELECT name FROM settings") { it.getString(0) }.isEmpty())
            assertTrue(Shelf.entries.all { shelf(it).isEmpty() })
            assertTrue(rows("SELECT id FROM subscriptions") { it.getString(0) }.isEmpty())
            assertTrue(exclusions().isEmpty())
            val data = learned(now, true)
            assertEquals(0, data.count)
            assertTrue(data.profile.recent.isEmpty())
            assertTrue(data.profile.longTerm.isEmpty())
            assertTrue(data.seen.isEmpty())
            assertTrue(data.seeds.isEmpty())
            assertFalse(data.hasInterests)
        }
        val requests = mutableListOf<String>()
        val publicHit = hit(80, "Travel documentary", null)
        assertEquals(RefreshOutcome(1, 0), refreshRecommendations(library, false, { now }, {
            requests += it
            page(publicHit)
        }))
        assertEquals(listOf("public:overview"), requests)
        val snapshot = library.read { recommendations(now = now) }
        assertEquals(publicHit.id(), snapshot.rows.single().hit.id())
        assertFalse(snapshot.personalized)
        assertEquals(0, snapshot.observations)
        assertTrue(snapshot.topics.isEmpty())
        assertTrue(snapshot.channels.isEmpty())
    }

    @Test fun accidentalOpeningsDoNotCreateProfileOrPromoteCachedPersonalSources() {
        LibraryDb(context, "accidental-openings.db").use { db ->
            val h = hit(81, "Политические интервью")
            val publicHit = hit(82, "Travel documentary", null)
            db.observe("preview", h, now = now)
            db.watched(h, now)
            db.savePosition(h.id(), 1_500)
            val opening = view("opening").copy(active = 0, media = 0, covered = 0, background = 0, foregroundActive = 0, foregroundCovered = 0)
            db.saveViewing(h, opening, now)
            db.saveViewing(h, opening.copy(active = 1_500, media = 1_500, covered = 1_500), now)
            // A short row already persisted by the previous version must also be ignored.
            db.execute("""INSERT INTO rec_evidence(key,kind,video_id,stamp,active,media,covered,duration)
                VALUES('old-short','watch',?,?,1500,1500,1500,300000)""", h.id(), now)
            db.writeCache("topic:политические", listOf(hit(83, "Политические новости")), now)
            db.writeCache("related:" + h.id(), listOf(hit(84, "Политические дебаты")), now)
            db.writeCache("public:overview", listOf(publicHit), now)
            assertEquals(listOf("old-short"), db.rows("SELECT key FROM rec_evidence WHERE kind='watch'") { it.getString(0) })
            val data = db.learned(now, true)
            assertEquals(0, data.count)
            assertTrue(data.profile.recent.isEmpty())
            assertTrue(data.seen.isEmpty())
            assertTrue(data.seeds.isEmpty())
            val snapshot = db.recommendations(now = now)
            assertFalse(snapshot.personalized)
            assertEquals(listOf(publicHit.id()), snapshot.rows.map { it.hit.id() })
            assertEquals(listOf(h.id()), snapshot.resume.map { it.id() })
            assertEquals(1_500L, db.position(h.id()))
        }
    }

    @Test fun measuredViewingLearnsGraduallyFromTheFirstSession() {
        LibraryDb(context, "progressive-learning.db").use { db ->
            val h = hit(85)
            val related = hit(86, "орбита наблюдения", null)
            db.writeCache("public:overview", listOf(related), now)
            db.saveViewing(h, view("first").copy(active = 100_000, media = 100_000, covered = 100_000,
                background = 0, foregroundActive = 100_000, foregroundCovered = 100_000), now)
            val first = db.learned(now, true)
            assertEquals(1, first.count)
            val small = first.profile.affinity("t:орбита")
            assertTrue(small > 0)
            assertTrue(db.recommendations(now = now).personalized)
            db.saveViewing(h, view("first"), now)
            val longer = db.learned(now, true)
            assertEquals(1, longer.count)
            assertTrue(longer.profile.affinity("t:орбита") > small)
            db.saveViewing(h, view("second"), now + 1)
            val repeated = db.learned(now + 1, true)
            assertEquals(2, repeated.count)
            assertTrue(repeated.profile.affinity("t:орбита") > longer.profile.affinity("t:орбита"))
            assertTrue(db.recommendations(now = now + 1).rows.single().score.parts().getValue("recent") > 0)
            assertTrue(db.policy().manualTopics.all { it.weight == 50 })
        }
    }

    @Test fun repeatedOrStaleCheckpointsCannotRefreshOrReduceEvidence() {
        LibraryDb(context, "checkpoint-replay.db").use { db ->
            val h = hit(87)
            val summary = view("session")
            val later = now + DAY_MS
            db.saveViewing(h, summary, now)
            val original = db.learned(later, true)
            db.saveViewing(h, summary, later)
            db.saveViewing(h, summary.copy(foregroundActive = 15_000, foregroundCovered = 15_000), later)
            db.saveViewing(h, summary.copy(duration = 180_000), later)
            val replayed = db.learned(later, true)
            assertEquals(1, replayed.count)
            assertEquals(original.profile.recent, replayed.profile.recent)
            assertEquals(original.profile.longTerm, replayed.profile.longTerm)
            assertEquals(listOf(now), db.rows("SELECT stamp FROM rec_evidence WHERE key='session'") { it.getLong(0) })
            db.saveViewing(h, summary.copy(media = 260_000, foregroundActive = 140_000, foregroundCovered = 200_000), later)
            assertEquals(listOf(later), db.rows("SELECT stamp FROM rec_evidence WHERE key='session'") { it.getLong(0) })
            assertEquals(1, db.learned(later, true).count)
            assertTrue(db.learned(later, true).profile.affinity("t:орбита") > original.profile.affinity("t:орбита"))
        }
    }

    @Test fun seeksAndSponsorSkipsDoNotInflatePersistedViewing() {
        val meter = ViewingMeter()
        meter.anchor(0, 0)
        meter.running = true
        meter.sample(20_000, 20_000)
        meter.anchor(20_000, 120_000)
        meter.seeks++
        meter.sample(40_000, 140_000)
        meter.anchor(40_000, 230_000)
        meter.skips++
        meter.sample(110_000, 300_000)
        meter.ended = true
        LibraryDb(context, "measured-coverage.db").use { db ->
            db.saveViewing(hit(88), ViewingSummary("transport", 0, meter.active, meter.media, meter.unique,
                meter.background, meter.seeks, meter.skips, meter.pauses, meter.ended, 300_000,
                foregroundActive = meter.foregroundActive, foregroundCovered = meter.foregroundUnique), now)
            val sample = db.rows("SELECT active,media,covered,seeks,skips,ended FROM rec_evidence WHERE key='transport'") { c ->
                (0..5).map { c.getLong(it) }
            }.single()
            assertEquals(listOf(110_000L, 110_000L, 110_000L, 1L, 1L, 1L), sample)
        }
    }

    @Test fun persistReopenResetAndHistoryAreIndependent() {
        val file="adaptive-reopen.db"
        val h=hit(1)
        LibraryDb(context,file).use { db ->
            db.transaction {
                db.watched(h,now)
                db.savePosition(h.id(),299000)
                db.observe("preview",h,now=now)
                assertFalse(db.learned(now,true).hasInterests)
                db.saveViewing(h,view("session"),now)
                db.saveViewing(h,view("session"),now+1)
                db.toggle(Shelf.FAVORITES,h,now)
                db.toggle(Shelf.LATER,h,now)
                db.subscribe(LabProvider.Channel(channel,"Channel",null,null,null,-1,null,false),now)
                db.exclude("channel",channel,"Channel")
                db.recSetting("explore","0.3")
                db.recSetting("languages","ru,en")
                db.writeCache("public:overview",listOf(hit(10, uploader = "UC" + "d".repeat(22))),now)
                db.writeCache("topic:орбита",listOf(hit(11, uploader = "UC" + "d".repeat(22))),now)
                db.execute("INSERT INTO rec_requests VALUES('public:overview',?,?,0)",now,now)
                db.execute("INSERT INTO rec_requests VALUES('topic:орбита',?,?,0)",now,now)
            }
        }
        LibraryDb(context,file).use { db ->
            assertEquals(.30,db.policy().exploration,.0001)
            assertEquals(299000L,db.position(h.id()))
            assertEquals(listOf(120000L),db.rows("SELECT active FROM rec_evidence WHERE kind='watch'") { it.getLong(0) })
            assertTrue(db.learned(now,true).profile.affinity("t:орбита")>0)
            db.clearHistory()
            assertTrue(db.learned(now,true).seen.contains(h.id()))
            db.watched(h,now)
            db.savePosition(h.id(),1000)
            db.resetProfile()
            assertFalse(db.learned(now,true).hasInterests)
            assertEquals(listOf(h.id()),db.shelf(Shelf.HISTORY).map { it.id() })
            assertEquals(1000L,db.position(h.id()))
            assertEquals(listOf("ru","en"),db.policy().languages)
            assertEquals(listOf("public:overview"),db.rows("SELECT source FROM rec_cache") { it.getString(0) })
            assertEquals(listOf("public:overview"),db.rows("SELECT source FROM rec_requests") { it.getString(0) })
            assertTrue(db.subscribed(channel))
            assertEquals(2,db.marked(h.id()).size)
            assertEquals(1,db.exclusions().size)
            db.saveViewing(h,view("delayed",0),now)
            assertEquals(0,db.learned(now,true).count)
        }
    }

    @Test fun enforcementAndPausedLearningAtWriteBoundary() {
        LibraryDb(context,"adaptive-controls.db").use { db ->
            val seed=hit(1)
            val a=hit(2); val b=hit(3,"cello","UC" + "d".repeat(22)); val c=hit(4,"garden",null)
            db.recSetting("learning","false")
            db.observe("query",term="sensitive",now=now)
            db.observe("preview",seed,now=now)
            db.toggle(Shelf.LATER,seed,now)
            db.saveViewing(seed,view("watch",db.policy().epoch),now)
            assertEquals(0,db.learned(now,true).count)
            db.recSetting("learning","true")
            db.observe("favorite",seed,now=now)
            db.writeCache("topic:orbit",listOf(c),now)
            db.writeCache("public:overview",listOf(a,b),now)
            db.watched(a,now); db.savePosition(a.id(),1000)
            val home=db.recommendations(now=now)
            assertTrue(home.personalized)
            assertEquals(listOf(a.id()),home.resume.map { it.id() })
            assertTrue(home.rows.any { it.hit.id()==c.id() })
            val learnedBeforePause = db.learned(now,true)
            db.recSetting("learning","false")
            db.saveViewing(seed,view("paused",db.policy().epoch),now)
            assertEquals(learnedBeforePause.profile.recent,db.learned(now,true).profile.recent)
            assertTrue(db.recommendations(now=now).personalized)
            db.exclude("channel",channel,"Blocked"); db.exclude("video",b.id(),"Hidden")
            db.recSetting("personal","false")
            val generic=db.recommendations(now=now)
            assertTrue(generic.resume.isEmpty())
            assertTrue(generic.rows.isEmpty())
            assertTrue(db.recommendations(seed,listOf(a,b),now).rows.isEmpty())
            assertEquals(1,db.shelf(Shelf.HISTORY).size)
            db.execute("DELETE FROM rec_exclusions WHERE kind='video'")
            assertEquals(listOf(b.id()),db.recommendations(now=now).rows.map { it.hit.id() })
            assertFalse(db.recommendations(now=now).personalized)
            assertTrue(db.recommendations(now=now+15*DAY_MS).rows.isEmpty())
        }
    }

    @Test fun partialPagesOfflineCacheAndBackoff() = runBlocking {
        val lib=Library(context,"partial-page.db")
        lib.change { observe("query",term="orchid",now=now) }
        val first=refreshRecommendations(lib,false,{now},{ key ->
            if(key.startsWith("topic:")) throw ProviderFailure("NETWORK_IO")
            page(hit(8))
        })
        assertEquals(RefreshOutcome(2,1),first)
        val cached=lib.read { recommendations(now=now) }
        assertEquals(1,cached.rows.size)
        assertTrue(cached.recentFailure)
        assertEquals(RefreshOutcome(0,0),refreshRecommendations(lib,true,{now+1000},{ error("cooldown") }))
        val offline=refreshRecommendations(lib,true,{now+70_000},{ throw ProviderFailure("TIMEOUT") })
        assertEquals(RefreshOutcome(1,1),offline)
        assertEquals(hit(8).id(),lib.read { recommendations(now=now+70001).rows.single().hit.id() })
    }

    @Test fun requestsBoundedAndStaleResultsDiscarded() = runBlocking {
        val lib=Library(context,"request-budget.db")
        val entered=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        val old=launch {
            refreshRecommendations(lib,false,{now},{ entered.complete(Unit); release.await(); page(hit(1)) })
        }
        entered.await()
        lib.change { recSetting("personal","false") }
        release.complete(Unit); old.join()
        assertTrue(lib.read { recommendations(now=now).rows.isEmpty() })
        lib.change { recSetting("personal","true"); observe("query",term="planet orbit astronomy",now=now) }
        var calls=0
        for(i in 1..15) {
            val observed=refreshRecommendations(lib,true,{now+i*61000L},{ calls++; page(hit(10)) })
            assertTrue(observed.requests<=REFRESH_BUDGET)
        }
        assertTrue("Manual refresh must not stop at a hidden 12-per-hour quota", calls > 12)
        lib.read {
            assertTrue(rows("SELECT name FROM settings WHERE name IN ('rec.used','rec.window')") {
                it.getString(0)
            }.isEmpty())
        }
        val next=refreshRecommendations(lib,false,{now+2*3_600_000L},{ page(hit(11)) })
        assertTrue(next.requests in 1..3)
    }

    @Test fun explicitLanguagePreferencesPersistAndRank() {
        val file="language-preferences.db"
        LibraryDb(context,file).use { db ->
            db.recSetting("languages","ru,en,ru,invalid")
            db.recSetting("unknownLanguage","false")
            val p=db.policy()
            assertEquals(listOf("ru","en"),p.languages)
            assertEquals("ru",ContentLanguages.infer("Новости науки",null))
            assertEquals("en",ContentLanguages.infer("The future of science",null))
            assertEquals("en",ContentLanguages.infer("Новости науки","en-US"))
            assertEquals("uk",ContentLanguages.infer("Українські новини",null))
            assertTrue(ContentLanguages.allowed("ru",p))
            assertFalse(ContentLanguages.allowed("he",p))
            assertFalse(ContentLanguages.allowed(null,p))
            assertTrue(ContentLanguages.priority("ru",p)>ContentLanguages.priority("en",p))
            db.writeCache("public:overview",listOf(hit(1,"Новости науки",null),hit(2,"The future of science",null),hit(3,"שלום עולם",null)),now)
            val rows=db.recommendations(now=now).rows
            assertEquals(listOf(hit(1).id(),hit(2).id()),rows.map { it.hit.id() })
            db.recSetting("languages","en,ru")
            assertEquals(hit(2).id(),db.recommendations(now=now).rows.first().hit.id())
        }
        LibraryDb(context,file).use { db -> assertEquals(listOf("en","ru"),db.policy().languages) }
    }

    @Test fun selectedLanguagesDriveDiscoveryAndActualFeed() = runBlocking {
        val lib=Library(context,"language-discovery-v2.db")
        lib.change { recSetting("languages","ru,en"); recSetting("languagePolicyVersion","2"); recSetting("unknownLanguage","false") }
        val calls=mutableListOf<String>()
        val outcome=refreshRecommendations(lib,false,{now},{ source ->
            calls+=source
            if(source.startsWith("public:ru:")) page(hit(10,"Новости космоса",null),hit(11,"История станков",null),hit(12,"שלום עולם",null))
            else page(hit(13,"The science of flight",null),hit(14,"The history of music",null))
        })
        assertEquals(3,outcome.requests)
        assertTrue(calls[0].startsWith("public:ru:"))
        assertTrue(calls[1].startsWith("public:en:"))
        val result=lib.read { recommendations(now=now).rows.map { it.hit.id() } }
        assertEquals(4,result.size)
        assertFalse(hit(12).id() in result)
        assertTrue(result.first() in listOf(hit(10).id(),hit(11).id()))
        assertTrue(result[1] in listOf(hit(10).id(),hit(11).id()))
        assertTrue(result[2] in listOf(hit(13).id(),hit(14).id()))
        val next=refreshRecommendations(lib,true,{now+1000},{ page(hit(20,"Научные открытия",null)) })
        assertTrue(next.requests>0) // fresh, not-yet-queried sources remain available
        lib.change { recSetting("languages","en,ru") }
        assertTrue(lib.read { recommendations(now=now+1001).rows.first().hit.id() } in listOf(hit(13).id(),hit(14).id()))
    }

    @Test fun partialRefreshRetainsCachedRecommendationsAndBacksOff() = runBlocking {
        val lib = Library(context, "partial-refresh-cache.db")
        refreshRecommendations(lib, false, { now }, { page(hit(1, "орбита"), hit(2, "музыка", null)) })
        val result = refreshRecommendations(lib, true, { now + 11_000 }, {
            LabProvider.SearchResult(listOf(hit(3)), 2, 2, 1, "PARSING", null)
        })
        assertEquals(RefreshOutcome(1, 1), result)
        val feed = lib.read { recommendations(now = now + 11_001) }
        assertEquals(setOf(hit(1).id(), hit(2).id()), feed.rows.map { it.hit.id() }.toSet())
        assertTrue(feed.recentFailure)
        assertEquals(RefreshOutcome(0, 0), refreshRecommendations(lib, true, { now + 22_000 }, { error("backoff") }))
    }

    @Test fun emptyDiscoveryIsFailureNotSuccess() = runBlocking {
        val lib=Library(context,"empty-discovery-v2.db")
        val result=refreshRecommendations(lib,false,{now},{ page() })
        assertEquals(RefreshOutcome(1,1),result)
        assertTrue(lib.read { recommendations(now=now).recentFailure })
        assertEquals(RefreshOutcome(0,0),refreshRecommendations(lib,true,{now+1000},{error("backoff")}))
    }

    @Test fun manualWeightsOverrideLearnedAffinityAndSurviveRestart() {
        val file="manual-topics.db"
        val science=hit(31,"Квантовая физика",null)
        val philosophy=hit(32,"Философия сознания",null)
        LibraryDb(context,file).use { db ->
            db.writeCache("public:overview",listOf(science,philosophy),now)
            db.observe("favorite",philosophy,now=now)
            val topics=ManualInterests.defaults.map { when(it.id) {
                "science" -> it.copy(weight=100)
                "philosophy" -> it.copy(weight=0)
                else -> it
            } } + ManualInterests.custom("Деревообработка","woodworking")
            db.recSetting("manualTopics",ManualInterests.encode(topics))
            val rows=db.recommendations(now=now).rows
            assertEquals(science.id(),rows.first().hit.id())
            assertTrue(rows.first().score.parts()["manualPriority"]!! > 1.0)
            assertEquals(listOf(science.id()), rows.map { it.hit.id() })
            assertTrue(ManualInterests.match(
                RecommendationModel.item("p","","Философия сознания",null,null,0,now),topics
            ).adjustment < -1.0)
            assertTrue(rows.first().reason.contains("Наука и физика"))
            assertTrue(ManualInterests.match(RecommendationModel.item("x","","Woodworking workshop",null,null,0,now),topics).adjustment>0)
            db.resetProfile()
            assertEquals(topics,db.policy().manualTopics)
            db.recSetting("personal","false")
            assertTrue(db.recommendations(now=now).rows.none { it.score.parts().containsKey("manualPriority") })
        }
        LibraryDb(context,file).use { db ->
            assertEquals(100,db.policy().manualTopics.first { it.id=="science" }.weight)
            assertEquals("Деревообработка",db.policy().manualTopics.single { it.custom }.label)
        }
    }

    @Test fun manualTopicsDriveBoundedDiscoveryAndIgnoreLateResults() = runBlocking {
        val lib=Library(context,"manual-discovery.db")
        val topics=ManualInterests.defaults.map { if(it.id=="science") it.copy(weight=95) else if(it.id=="philosophy") it.copy(weight=80) else it }
        lib.change { recSetting("languages","ru,en"); recSetting("manualTopics",ManualInterests.encode(topics)) }
        val calls=mutableListOf<String>()
        val outcome=refreshRecommendations(lib,false,{now},{ key -> calls+=key; page(hit(40,"Квантовая физика",null)) })
        assertEquals(3,outcome.requests)
        assertTrue(calls[0].startsWith("manual:ru:science:"))
        assertTrue(calls[1].startsWith("manual:ru:philosophy:"))
        assertFalse(calls[2].startsWith("manual:"))
        val entered=CompletableDeferred<Unit>(); val release=CompletableDeferred<Unit>()
        val old=launch { refreshRecommendations(lib,true,{now+60_000},{ key ->
            if(key.startsWith("manual:")) { entered.complete(Unit); release.await() }
            page(hit(41,"Философия сознания",null))
        }) }
        entered.await()
        lib.change { recSetting("manualTopics",ManualInterests.encode(ManualInterests.defaults)) }
        release.complete(Unit); old.join()
        assertFalse(lib.read { recommendations(now=now+60_001).rows.any { it.hit.id()==hit(41).id() } })
        val resetSources = ManualInterests.sources(lib.read { policy() })
        assertEquals(ManualInterests.defaults.map { it.id }.toSet(),
            resetSources.mapNotNull(ManualInterests::sourceTopic).toSet())
    }


    @Test fun extremePreferencesFilterCachedFeedImmediatelyAndSurviveReopen() {
        val file="strict-topics-reopen.db"
        val science=hit(61,"Квантовая физика",null)
        val philosophy=hit(62,"Философия сознания",null)
        val mixed=hit(63,"Философия квантовой физики",null)
        val unknown=hit(64,"Случайное видео",null)
        val onlyScience=ManualInterests.defaults.map {
            it.copy(weight=if(it.id=="science") 100 else 0)
        }
        LibraryDb(context,file).use { db ->
            db.writeCache("public:overview",listOf(philosophy,unknown,science,mixed),now)
            val baseline=db.recommendations(now=now).rows.map { it.hit.id() }
            assertEquals(4,baseline.size)
            db.recSetting("learning","false")
            db.recSetting("manualTopics",ManualInterests.encode(onlyScience))
            // No network fetch: rerank and filter already cached candidates.
            val strict=db.recommendations(now=now)
            assertEquals(listOf(science.id()),strict.rows.map { it.hit.id() })
            assertTrue(strict.personalized)
            assertEquals(0,strict.observations)
            assertTrue(db.shelf(Shelf.HISTORY).isEmpty())
            assertTrue(strict.filtered>=3)
            assertEquals(100,db.policy().manualTopics.first { it.id=="science" }.weight)
        }
        LibraryDb(context,file).use { db ->
            assertEquals(listOf(science.id()), db.recommendations(now=now).rows.map { it.hit.id() })
            // Returning all topics to neutral restores original cached supply.
            db.recSetting("manualTopics",ManualInterests.encode(ManualInterests.defaults))
            assertEquals(4,db.recommendations(now=now).rows.size)
        }
    }

    @Test fun exhaustedQueueRecommendationAppliesLanguageTopicsAndExclusions() {
        val current = hit(51, "Квантовая физика", null)
        val allowedChannel = "UC" + "d".repeat(22)
        val previous = hit(52, "Новая физика и квантовая теория", allowedChannel)
        val next = hit(53, "Наука и квантовая физика", allowedChannel)
        val blockedVideo = hit(54, "Введение в квантовую физику", allowedChannel)
        val blockedChannel = hit(55, "Квантовая физика сегодня")
        val foreign = hit(56, "Quantum physics explained", allowedChannel)
        val forbiddenTopic = hit(57, "Философия квантовой физики", allowedChannel)
        val unknownChannel = hit(58, "Наука и квантовая физика", null)
        LibraryDb(context, "queue-recommendations.db").use { db ->
            db.recSetting("languages", "ru")
            db.recSetting("manualTopics", ManualInterests.encode(ManualInterests.defaults.map {
                when (it.id) {
                    "science" -> it.copy(weight = 100)
                    "philosophy" -> it.copy(weight = 0)
                    else -> it
                }
            }))
            db.exclude("video", blockedVideo.id(), blockedVideo.title())
            db.exclude("channel", channel, "Blocked")
            val candidates = listOf(previous, blockedVideo, blockedChannel, foreign, forbiddenTopic, unknownChannel, next)
            val rows = db.recommendations(current, candidates, now, excludeIds = setOf(previous.id())).rows
            assertEquals(listOf(next.id()), rows.map { it.hit.id() })
        }
    }

    @Test fun zeroExcludesEvenWithoutAnyHundredPercentTopic() {
        val science=hit(65,"Квантовая физика",null)
        val politics=hit(66,"Политические новости",null)
        val unknown=hit(67,"Случайное видео",null)
        LibraryDb(context,"zero-topic-filter.db").use { db ->
            db.writeCache("public:overview",listOf(science,politics,unknown),now)
            db.recSetting("manualTopics",ManualInterests.encode(
                ManualInterests.defaults.map { if(it.id=="politics") it.copy(weight=0) else it }
            ))
            val ids=db.recommendations(now=now).rows.map { it.hit.id() }
            assertTrue(science.id() in ids)
            assertTrue(unknown.id() in ids)
            assertFalse(politics.id() in ids)
        }
    }

    @Test fun strictPreferenceUsesEntireDiscoveryBudgetForSelectedTopic() = runBlocking {
        val lib=Library(context,"strict-discovery-budget.db")
        val topics=ManualInterests.defaults.map {
            it.copy(weight=if(it.id=="science") 100 else 0)
        }
        lib.change { recSetting("manualTopics",ManualInterests.encode(topics)) }
        val keys=mutableListOf<String>()
        val result=refreshRecommendations(lib,true,{now},{ source ->
            keys+=source
            page(hit(68,"Квантовая физика",null),hit(69,"Политические новости",null))
        })
        assertEquals(REFRESH_BUDGET,result.requests)
        assertEquals(REFRESH_BUDGET,keys.size)
        assertTrue(keys.all { it.startsWith("manual:") && it.contains(":science:") })
        val ids=lib.read { recommendations(now=now).rows.map { it.hit.id() } }
        assertEquals(listOf(hit(68).id()),ids)
    }

    @Test fun legacyExclusivePriorityFiltersUntilReleasedAndIsPersistedOnlyOnSave() {
        val science=hit(70,"Квантовая физика",null)
        val history=hit(71,"История цивилизаций",null)
        val politics=hit(72,"Политические новости",null)
        val mixed=hit(73,"Квантовая физика политических выборов",null)
        val technology=hit(74,"Искусственный интеллект и робототехника",null)
        val legacy = """
            [
                {"id":"history","weight":100},
                {"id":"science","weight":100},
                {"id":"technology","weight":70},
                {"id":"politics","weight":0}
            ]
        """.trimIndent()
        val file = "multiple-strict-topics.db"
        LibraryDb(context,file).use { db ->
            db.writeCache("public:overview",listOf(science,history,politics,mixed,technology),now)
            db.recSetting("manualTopics",legacy)
            val policy = db.policy()
            assertTrue(policy.hadMultipleExclusiveTopics)
            assertEquals(95, policy.manualTopics.first { it.id == "history" }.weight)
            assertEquals(setOf("science"), ManualInterests.sources(policy, onlyStrict = true)
                .map(ManualInterests::sourceTopic).toSet())
            assertEquals(listOf(science.id()), db.recommendations(now=now).rows.map { it.hit.id() })
            assertEquals(legacy, db.rows("SELECT value FROM settings WHERE name='rec.manualTopics'") { it.getString(0) }.single())
        }
        LibraryDb(context,file).use { db ->
            assertTrue(db.policy().hadMultipleExclusiveTopics)
            db.recSetting("manualTopics", ManualInterests.encode(db.policy().manualTopics))
        }
        LibraryDb(context,file).use { db ->
            val saved = db.policy()
            assertFalse(saved.hadMultipleExclusiveTopics)
            assertEquals("science", ManualInterests.exclusiveTopic(saved.manualTopics)?.id)
            assertEquals(listOf(science.id()), db.recommendations(now=now).rows.map { it.hit.id() })

            val released = ManualInterests.withWeight(saved.manualTopics, "science", 95)
            db.recSetting("manualTopics", ManualInterests.encode(released))
            val ordinary = db.recommendations(now=now).rows.associateBy { it.hit.id() }
            assertEquals(setOf(science.id(),history.id(),technology.id()), ordinary.keys)
            assertTrue(ordinary.getValue(history.id()).score.parts().getValue("manualPriority") > 0)
            assertTrue(ordinary.getValue(technology.id()).score.parts().getValue("manualPriority") > 0)
            assertEquals(setOf("science", "history", "technology"), ManualInterests.sources(db.policy())
                .map(ManualInterests::sourceTopic).toSet())
        }
    }

    @Test fun manualRefreshRotatesCacheWithoutDuplicatesOrChangingOriginalRanking() {
        val original = (0 until 25).toList()
        assertEquals(original, rotateRecommendationRows(original, 0))
        val first = rotateRecommendationRows(original, 1)
        val second = rotateRecommendationRows(original, 2)
        assertEquals((10 until 20).toList(), first.take(10))
        assertEquals((20 until 25).toList() + (0 until 5).toList(), second.take(10))
        assertEquals(25, first.distinct().size)
        assertEquals(original, rotateRecommendationRows(original, 25))
        assertEquals((1 until 8).toList() + 0, rotateRecommendationRows(original.take(8), 1))
        assertEquals(original, rotateRecommendationRows(original, -1))
    }

    @Test fun manualRefreshDoesNotReplayWhenFeedReturnsFromVideoOrSearch() {
        // The saveable generation and completed policy signature outlive the feed subtree.
        val policy = LearningPolicy(personal = true, learning = true, exploration = .2, epoch = 0)
        val signature = policy.hashCode()
        assertTrue(shouldRunFeedRefresh(0, -1, signature, Int.MIN_VALUE, true))
        assertFalse(shouldRunFeedRefresh(0, 0, signature, signature, true))
        assertTrue(shouldRunFeedRefresh(1, 0, signature, signature, true))
        // Opening/closing a video or search recreates the composable but must not fetch again.
        assertFalse(shouldRunFeedRefresh(1, 1, signature, signature, true))
        assertFalse(shouldRunFeedRefresh(1, 1, signature, signature, false))
        // Refresh while offline waits until an online attempt is possible.
        assertFalse(shouldRunFeedRefresh(2, 1, signature, signature, false))
        assertTrue(shouldRunFeedRefresh(2, 1, signature, signature, true))
        // Changed preferences still need discovery even if no button press happened.
        val updated = policy.copy(languages = listOf("ru"))
        assertTrue(shouldRunFeedRefresh(1, 1, updated.hashCode(), signature, true))
    }

    @Test fun UIStatesCoverFirstLoadPartialEmptyAndCachedRetry() {
        assertEquals(FeedStatus.LOADING,feedStatus(false,0,true,false))
        assertEquals(FeedStatus.EMPTY,feedStatus(true,0,false,false))
        assertEquals(FeedStatus.OFFLINE_EMPTY,feedStatus(true,0,false,true))
        assertEquals(FeedStatus.PARTIAL,feedStatus(true,3,false,true))
        assertEquals(FeedStatus.READY,feedStatus(true,3,false,false))
    }
}
