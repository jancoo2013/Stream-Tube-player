// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeRefreshTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = 300 * DAY_MS
    private fun hit(n: Int, title: String = "The quantum physics lecture $n") =
        LabProvider.Hit(n.toString().padStart(11,'0'), title, "Channel $n", null, 300, -1,
            null, "UC" + n.toString().padStart(22,'0'), now)
    private fun db(name: String): LibraryDb {
        context.deleteDatabase(name)
        return LibraryDb(context, name, requireCurrentEngine = true)
    }
    private fun FeedSnapshot.ids() = rows.map { it.hit.id() }

    @Test fun completeReplacementAcrossSeveralManualRefreshesWithCachedAlternatives() {
        db("home-refresh-alternatives.db").use { db ->
            db.writeCache("public:overview", (1..40).map { hit(it) }, now)
            var page = db.recommendations(now = now).ids().take(HOME_REFRESH_PAGE)
            assertEquals(HOME_REFRESH_PAGE, page.size)
            var history = emptyList<String>()
            repeat(3) {
                history = rememberRefreshedIds(history, page)
                val updated = db.homeRefreshRecommendations(page.toSet(), history.toSet(), now).ids().take(HOME_REFRESH_PAGE)
                assertEquals(HOME_REFRESH_PAGE, updated.size)
                assertTrue(updated.none { it in history })
                page = updated
            }
            assertEquals(40, (history + page).toSet().size)
        }
    }

    @Test fun shortageUsesEarlierPagesBeforeRepeatingImmediatelyPreviousPage() {
        db("home-refresh-relax.db").use { db ->
            db.writeCache("public:overview", (1..25).map { hit(it) }, now)
            val initial = db.recommendations(now = now).ids()
            val previous = initial.take(10).toSet()
            val older = initial.drop(10).take(12).toSet()
            val new = initial.drop(22).toSet()
            val updated = db.homeRefreshRecommendations(previous, older + previous, now).ids()
            assertTrue(updated.take(3).all { it in new })
            assertEquals(15, updated.size)
            assertTrue(updated.none { it in previous })
        }
    }

    @Test fun scarcePoolShowsEveryDifferentVideoBeforeSafeRepeats() {
        db("home-refresh-scarce.db").use { db ->
            db.writeCache("public:overview", (1..13).map { hit(it) }, now)
            val initial = db.recommendations(now = now).ids()
            val previous = initial.take(10).toSet()
            val updated = db.homeRefreshRecommendations(previous, previous, now).ids()
            assertEquals(13, updated.size)
            assertEquals(initial.drop(10).toSet(), updated.take(3).toSet())
            assertEquals(updated.size, updated.toSet().size)
        }
    }

    @Test fun refreshDoesNotBypassAbsoluteSlidersOrExclusions() {
        db("home-refresh-policy.db").use { db ->
            db.recSetting("manualTopics", ManualInterests.encode(listOf(
                ManualTopic("science", "Science", 100), ManualTopic("cooking", "Cooking", 0))))
            val eligible = (1..15).map { hit(it) }
            val forbidden = hit(16, "The cooking recipe")
            db.writeCache("public:overview", eligible + forbidden, now)
            db.exclude("video", eligible.last().id(), "Hidden")
            val first = db.recommendations(now = now).ids().take(10).toSet()
            val after = db.homeRefreshRecommendations(first, first, now).ids()
            assertTrue(after.isNotEmpty())
            assertFalse(forbidden.id() in after)
            assertFalse(eligible.last().id() in after)
            assertTrue(after.all { id -> eligible.any { it.id() == id } })
            assertEquals(100, db.policy().manualTopics.first { it.id == "science" }.weight)
        }
    }

    @Test fun recentHistoryIsBoundedUniqueAndMostRecentWins() {
        val history = (1..180).map { it.toString() }
        val updated = rememberRefreshedIds(history, listOf("1","181","182"))
        assertEquals(HOME_REFRESH_MEMORY, updated.size)
        assertEquals(updated.size, updated.toSet().size)
        assertEquals(listOf("1","181","182"), updated.takeLast(3))
        assertFalse("2" in updated)
    }
}
