// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class RepeatRecommendationsTest {
    private val now = 300 * DAY_MS
    private fun hit(n: Int): LabProvider.Hit {
        val code = "${'a' + n / 26}${'a' + n % 26}"
        return LabProvider.Hit(n.toString().padStart(11,'0'),
            "Guide ${code}topic ${code}detail ${code}record", "Channel", null, 300, -1,
            null, "UC" + "a".repeat(22), now)
    }
    private fun view(key: String, epoch: Long, visit: String = key, coverage: Long = 100_000) =
        ViewingSummary(key,epoch,coverage,coverage,coverage,0,0,0,0,false,300_000,visit,coverage,coverage)

    @Test fun distinctVisitsPersistAndHistoryDeletionCascades() {
        val context = RuntimeEnvironment.getApplication()
        val h = hit(1)
        val name = "repeat-durable.db"
        LibraryDb(context,name).use { db ->
            val p = db.policy()
            db.watched(h,now)
            db.saveViewing(h,view("short", p.epoch, coverage = 1_000),now)
            assertTrue(db.confirmedWatchCounts().isEmpty())
            db.saveViewing(h,view("first",p.epoch,"visit-a"),now)
            db.saveViewing(h,view("first",p.epoch,"visit-a"),now+1)
            db.saveViewing(h,view("new-meter",p.epoch,"visit-a"),now+2)
            assertEquals(1,db.confirmedWatchCounts()[h.id()])
            db.watched(h,now+3)
            db.saveViewing(h,view("second",p.epoch,"visit-b"),now+3)
            db.saveViewing(h,view("third",p.epoch,"visit-c"),now+4)
            assertEquals(2,db.confirmedWatchCounts()[h.id()])
            db.execute("DELETE FROM rec_evidence")
        }
        LibraryDb(context,name).use { db ->
            assertEquals(2,db.confirmedWatchCounts()[h.id()])
            db.clearHistory()
            assertTrue(db.confirmedWatchCounts().isEmpty())
            db.saveViewing(h,view("late",db.policy().epoch),now+5)
            assertTrue(db.confirmedWatchCounts().isEmpty())
        }
    }

    @Test fun upgradePreservesLegacyDataButRequiresTwoNewMeaningfulVisits() {
        val context = RuntimeEnvironment.getApplication()
        val name = "repeat-calibration-upgrade.db"
        context.deleteDatabase(name)
        val h = hit(1)
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { old ->
            LibraryDb(context, name).use { helper -> helper.onUpgrade(old, 0, 9) }
            old.version = 9
            old.execSQL("INSERT INTO videos(id,title) VALUES(?,?)", arrayOf(h.id(), h.title()))
            old.execSQL("INSERT INTO history VALUES(?,?)", arrayOf(h.id(), now))
            old.execSQL("INSERT INTO settings VALUES('rec.languages','en')")
            old.execSQL("INSERT INTO rec_watch_sessions VALUES(?, 'old-a'), (?, 'old-b')", arrayOf(h.id(), h.id()))
            old.execSQL("""INSERT INTO rec_evidence(key,kind,video_id,stamp,active,covered,duration,ended)
                VALUES('old-a','watch',?,?,150000,150000,300000,1)""", arrayOf(h.id(), now))
        }
        LibraryDb(context, name).use { db ->
            assertEquals(listOf(h.id()), db.shelf(Shelf.HISTORY).map { it.id() })
            assertEquals(listOf("en"), db.policy().languages)
            assertEquals(setOf(h.id()), db.legacyWatchedIds())
            assertTrue(db.confirmedWatchCounts().isEmpty())
            assertTrue(db.learned(now, true).profile.recent.isEmpty())
            val epoch = db.policy().epoch
            repeat(6) { assertFalse(db.saveViewing(h, view("weak-$it", epoch, coverage = 20_000), now)) }
            assertTrue(db.confirmedWatchCounts().isEmpty())
            assertTrue(db.saveViewing(h, view("first", epoch, "first-visit"), now))
            assertFalse(db.saveViewing(h, view("checkpoint", epoch, "first-visit"), now + 1))
            assertEquals(1, db.confirmedWatchCounts()[h.id()])
            assertEquals(1, db.learned(now + 1, true).count)
            assertTrue(db.saveViewing(h, view("second", epoch, "second-visit"), now + 2))
            assertEquals(2, db.confirmedWatchCounts()[h.id()])
            assertEquals(4, db.rows("SELECT visit_key FROM rec_watch_sessions") { it.getString(0) }.size)
        }
    }

    @Test fun mergedRefreshTiersKeepRepeatShareBoundedForEveryPrefix() {
        val rows = (1..70).map { n ->
            val h = hit(n)
            val candidate = RecommendationModel.Candidate(
                RecommendationModel.item(h.id(),h.channelId(),h.title(),null,null,300,now),
                false,n<=8,false)
            RecRow(h,"",RecommendationModel.Score(candidate,emptyMap(),0.0,""),repeatWatch=n<=8)
        }
        val merged = mergeRepeatLimitedRows(rows.take(40) + rows.drop(35))
        assertEquals(60,merged.size)
        assertEquals(60,merged.map { it.hit.id() }.distinct().size)
        assertEquals(listOf(19,39,59),merged.mapIndexedNotNull { i,r -> i.takeIf { r.repeatWatch } })
        for (n in 1..merged.size) assertTrue(merged.take(n).count { it.repeatWatch } * 20 <= n)
        assertTrue(mergeRepeatLimitedRows(rows.take(8)).isEmpty())
    }

    @Test fun pageExtensionRetainsOrderAndRevalidatesExcludedIds() {
        val context = RuntimeEnvironment.getApplication()
        for (engine in listOf(false, true)) {
            val name = "rec09-prefix-$engine.db"
            context.deleteDatabase(name)
            LibraryDb(context, name).use { db ->
                db.recSetting("languages", "en")
                db.recSetting("engine2", engine.toString())
                (1..90).map(::hit).chunked(30).forEachIndexed { i, batch ->
                    db.writeCache("public:page$i", batch, now)
                }
                val first = db.recommendations(now = now + 1)
                assertEquals(60, first.rows.size)
                val ids = first.rows.map { it.hit.id() }
                val next = db.recommendations(now = now + 2, retainedHomeRows = first.rows,
                    homeSeenIds = ids.toSet(), homeAppendLimit = 10)
                assertEquals(ids, next.rows.take(60).map { it.hit.id() })
                assertEquals(70, next.rows.size)
                assertEquals(70, next.rows.map { it.hit.id() }.toSet().size)
                db.exclude("video", ids[5], "Hidden")
                val checked = db.recommendations(now = now + 3, retainedHomeRows = next.rows,
                    homeSeenIds = next.rows.map { it.hit.id() }.toSet(), homeAppendLimit = 0)
                assertEquals(next.rows.map { it.hit.id() }.filterNot { it == ids[5] },
                    checked.rows.map { it.hit.id() })
            }
        }
    }

    @Test fun nextTenCardsUseTheGlobalRepeatBudgetAndKeepEvictedPrefix() {
        val context = RuntimeEnvironment.getApplication()
        for (engine in listOf(false, true)) {
            val name = "rec10-repeat-prefix-$engine.db"
            context.deleteDatabase(name)
            LibraryDb(context, name).use { db ->
                db.recSetting("languages", "en")
                db.recSetting("engine2", engine.toString())
                val epoch = db.policy().epoch
                val initial = (1..58).map(::hit)
                initial.chunked(30).forEachIndexed { index, batch -> db.writeCache("public:initial$index", batch, now) }
                val prefix = db.recommendations(now = now).rows
                assertEquals(58, prefix.size)
                db.execute("DELETE FROM rec_cache")
                val repeated = hit(100)
                db.watched(repeated, now)
                db.saveViewing(repeated, view("first", epoch), now)
                db.saveViewing(repeated, view("second", epoch), now + 1)
                db.writeCache("public:next", (60..70).map(::hit) + repeated, now + 1)
                val oldIds = prefix.map { it.hit.id() }
                val extended = db.recommendations(now = now + 2, retainedHomeRows = prefix,
                    homeSeenIds = oldIds.toSet(), homeAppendLimit = 10).rows
                assertEquals(68, extended.size)
                assertEquals(oldIds, extended.take(58).map { it.hit.id() })
                assertEquals(repeated.id(), extended[58].hit.id()) // Unused earlier slots remain available.
                assertEquals(68, extended.map { it.hit.id() }.toSet().size)
                assertTrue(extended.indices.all { end -> extended.take(end + 1).count { it.repeatWatch } * 20 <= end + 1 })
            }
        }
    }

    @Test fun homeRepeatShareAndSingleExclusionInBothEngines() {
        val context = RuntimeEnvironment.getApplication()
        for (engine in listOf(false,true)) {
            LibraryDb(context,"repeat-feed-$engine.db").use { db ->
                db.recSetting("languages","en")
                db.recSetting("engine2",engine.toString())
                val epoch = db.policy().epoch
                val fresh = (1..25).map(::hit)
                val single = hit(26)
                val repeats = (27..29).map(::hit)
                val accidental = hit(30)
                for (h in listOf(single,accidental) + repeats) db.watched(h,now)
                db.saveViewing(single,view("single",epoch),now)
                for (h in repeats) {
                    db.saveViewing(h,view(h.id()+"a",epoch),now)
                    db.saveViewing(h,view(h.id()+"b",epoch),now+1)
                }
                db.saveViewing(accidental,view("accidental", epoch, coverage = 1_000),now)
                db.writeCache("public:overview",fresh.take(15) + single + repeats,now)
                db.writeCache("public:second",fresh.drop(15) + accidental,now)
                // Fixtures must satisfy the real language gate in both engines.
                for (h in fresh + single + repeats + accidental) {
                    assertEquals("en", ContentLanguages.recommendationTitle(h.title()))
                }
                val feed = db.recommendations(now=now+2)
                assertEquals(engine,feed.engine2Used)
                val rows = feed.rows
                assertEquals("engine=$engine, ids=${rows.map { it.hit.id() }}",27,rows.size)
                assertFalse(rows.any { it.hit.id() == single.id() })
                assertTrue(rows.any { it.hit.id() == accidental.id() })
                assertEquals(listOf(19),rows.mapIndexedNotNull { i,r -> i.takeIf { r.repeatWatch } })
                assertEquals(1,rows.count { it.hit.id() in repeats.map { h -> h.id() } })
                val repeatId = rows[19].hit.id()
                val excluded = db.recommendations(now=now+2,excludeIds=repeats.map { it.id() }.toSet())
                assertFalse(excluded.rows.any { it.repeatWatch })
                assertEquals(26,excluded.rows.size)
                assertFalse(db.homeRefreshRecommendations(setOf(repeatId),setOf(repeatId),now+2).rows.any { it.hit.id()==repeatId })
            }
        }
    }
}
