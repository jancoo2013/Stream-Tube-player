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
class CandidateCatalogIntegrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val now = 300 * DAY_MS
    private val channel = "UC" + "c".repeat(22)
    private fun hit(n: Int) = LabProvider.Hit(n.toString().padStart(11, '0'),
        "Science astronomy orbit $n", "Science", null, 300, -1, null, channel, now)

    @Test fun expandedCatalogPersistsAndKeepsPublicSourceAcrossPersonalChurn() {
        val name = "rec05a-expanded.db"
        context.deleteDatabase(name)
        val relatedSources = REC_CATALOG_MAX_ROWS / REC_CATALOG_SOURCE_LIMIT + 3
        LibraryDb(context, name).use { db ->
            db.transaction {
                db.writeCache("public:overview", (1..40).map(::hit), now)
                for (source in 1..relatedSources) {
                    db.writeCache("related:$source", (1..40).map { hit(source * 100 + it) }, now + source)
                }
            }
            assertEquals(REC_CATALOG_MAX_ROWS, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
            assertEquals(40, db.rows("SELECT count(*) FROM rec_cache WHERE source='public:overview'") { it.getInt(0) }.single())
            assertEquals(relatedSources + 1, db.rows("SELECT count(DISTINCT source) FROM rec_cache") { it.getInt(0) }.single())
            val snapshot = db.recommendations(now = now + relatedSources)
            assertEquals(REC_CATALOG_MAX_ROWS, snapshot.cached)
            assertTrue(snapshot.rows.all { it.hit.id().toLong() in 1L..40L })
            assertTrue(snapshot.rows.isNotEmpty())
        }
        LibraryDb(context, name).use { db ->
            assertEquals(REC_CATALOG_MAX_ROWS, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
            db.resetProfile()
            assertEquals(40, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
        }
        context.deleteDatabase(name)
    }

    @Test fun sourceRefreshDeduplicatesPreservesOnEmptyAndExpiresOldAssociations() {
        val name = "rec05a-refresh.db"
        context.deleteDatabase(name)
        LibraryDb(context, name).use { db ->
            db.writeCache("public:overview", (1..55).map(::hit) + hit(1), now)
            assertEquals(40, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
            db.writeCache("public:overview", emptyList(), now + 1)
            assertEquals(40, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
            db.writeCache("topic:science", listOf(hit(1), hit(1), hit(2)), now + 1)
            assertEquals(42, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
            assertEquals(40, db.rows("SELECT count(DISTINCT video_id) FROM rec_cache") { it.getInt(0) }.single())
            db.writeCache("public:overview", listOf(hit(60)), now + 2)
            assertEquals(3, db.rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single())
            db.writeCache("public:new", listOf(hit(61)), now + 15 * DAY_MS)
            assertEquals(listOf("public:new"), db.rows("SELECT source FROM rec_cache") { it.getString(0) })
            assertEquals(1, db.rows("SELECT count(*) FROM videos") { it.getInt(0) }.single())
        }
        context.deleteDatabase(name)
    }
}
