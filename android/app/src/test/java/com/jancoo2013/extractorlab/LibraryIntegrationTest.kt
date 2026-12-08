package com.jancoo2013.extractorlab

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryIntegrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun hit(id: String, name: String? = null, date: String? = null, stamp: Long? = null) =
        LabProvider.Hit(id, name, null, "https://r1.googlevideo.com/signed", -1, -1, date, null, stamp)
    private fun channel(id: String) = LabProvider.Channel("UC" + id.repeat(22), "Same name", null, null, null, -1, null, false)

    @Test fun saveSettingsPersistsDraftAndPreservesExistingProfile() = runBlocking {
        val file = "s06-settings-save.db"
        val lib = Library(context, file)
        val topic = ManualInterests.custom("Gardening", "")
        lib.change {
            recSetting("manualTopics", ManualInterests.encode(listOf(topic)))
            recSetting("languages", "en")
        }
        val before = lib.read { preferences() }
        assertFalse(before.autoplayNext)
        assertFalse(Preferences.parse(mapOf("autoplayNext" to "corrupt")).autoplayNext)
        val draft = before.copy(quality = 720, speed = 1.5f, background = false,
            sponsors = false, categories = setOf("intro", "outro"), autoplayNext = true)
        assertEquals(before, lib.read { preferences() })
        lib.saveSettings(draft, personal = false, learning = false, exploration = 0.3)
        assertEquals(draft, lib.read { preferences() })
        assertEquals(draft, lib.preferences.value)
        val saved = lib.read { policy() }
        assertFalse(saved.personal)
        assertFalse(saved.learning)
        assertEquals(0.3, saved.exploration, 0.0)
        assertEquals(listOf(topic), saved.manualTopics)
        assertEquals(listOf("en"), saved.languages)
        LibraryDb(context, file).use { reopened ->
            assertEquals(draft, reopened.preferences())
            assertEquals(saved, reopened.policy())
        }
    }

    @Test fun watchesAndShelvesSurviveReopenAndPreserveRicherMetadata() {
        val one = hit("aaaaaaaaaaa", "Original", "01.02.2025", 100L)
        val two = hit("bbbbbbbbbbb")
        val file = "library-test.db"
        LibraryDb(context, file).use { db ->
            db.toggle(Shelf.FAVORITES, one); db.toggle(Shelf.LATER, one)
            assertTrue(db.shelf(Shelf.HISTORY).isEmpty())
            db.watched(one, 1); db.watched(two, 2); db.watched(hit(one.id()), 3)
            db.savePosition(one.id(), 1200)
        }
        LibraryDb(context, file).use { db ->
            val list = db.shelf(Shelf.HISTORY)
            assertEquals(listOf(one.id(),two.id()), list.map { it.id() })
            assertEquals("Original",list.first().title())
            assertEquals("01.02.2025",list.first().date())
            assertNull(list.first().thumbnail())
            assertEquals(1200L, db.position(one.id()))
            db.remove(Shelf.HISTORY,one.id())
            db.savePosition(one.id(),3000)
            assertEquals(0L,db.position(one.id()))
            db.clearHistory()
            assertEquals(setOf("favorite","later"),db.marked(one.id()))
            db.toggle(Shelf.FAVORITES, one)
            assertEquals(setOf("later"),db.marked(one.id()))
        }
    }

    @Test fun libraryOverviewCountsMatchPersistedShelvesAndSubscriptions() {
        val file = "h2-overview-counts.db"
        val first = hit("overview001", "First saved video")
        val second = hit("overview002", "Second saved video")
        LibraryDb(context, file).use { db ->
            val empty = db.libraryCounts()
            assertEquals(Destination.libraryEntries.toSet(), empty.keys)
            assertTrue(empty.values.all { it == 0 })
            db.toggle(Shelf.FAVORITES, first)
            db.toggle(Shelf.LATER, first)
            db.toggle(Shelf.LATER, second)
            db.watched(first, 100)
            db.subscribe(channel("a"))
            db.subscribe(channel("a"))
            assertEquals(mapOf(
                Destination.HISTORY to 1,
                Destination.FAVORITES to 1,
                Destination.LATER to 2,
                Destination.SUBSCRIPTIONS to 1
            ), db.libraryCounts())
        }
        LibraryDb(context, file).use { db ->
            assertEquals(2, db.libraryCounts().getValue(Destination.LATER))
            assertEquals(setOf(first.id(), second.id()), db.shelf(Shelf.LATER).map { it.id() }.toSet())
            db.remove(Shelf.LATER, first.id())
            assertEquals(1, db.libraryCounts().getValue(Destination.LATER))
            assertEquals(1, db.libraryCounts().getValue(Destination.HISTORY))
        }
    }

    @Test fun queuedWatchActionsPersistAcrossNavigationAndReopen() = runBlocking {
        val file = "watch-actions.db"
        val library = Library(context, file)
        val video = hit("zzzzzzzzzzz", "Saved from the watch screen")
        val navigation = HomeNavigation(HomeSearch(this, {}, {}))

        library.toggleShelf(Shelf.FAVORITES, video)
        library.toggleShelf(Shelf.LATER, video)
        assertEquals(HomeBackAction.CLOSE_VIDEO, navigation.backAction(false, true, false))
        navigation.navigate(Destination.FAVORITES)
        assertEquals(listOf(video.id()), library.read { shelf(Shelf.FAVORITES).map { it.id() } })
        assertEquals(2L, library.revision.value)

        LibraryDb(context, file).use { reopened ->
            assertEquals(listOf(1), reopened.rows("PRAGMA secure_delete") { it.getInt(0) })
            assertEquals(setOf(Shelf.FAVORITES.key, Shelf.LATER.key), reopened.marked(video.id()))
            assertEquals(video.title(), reopened.shelf(Shelf.LATER).single().title())
        }
        library.toggleShelf(Shelf.FAVORITES, video)
        navigation.navigate(Destination.LATER)
        assertEquals(setOf(Shelf.LATER.key), library.read { marked(video.id()) })
        LibraryDb(context, file).use { reopened ->
            assertTrue(reopened.shelf(Shelf.FAVORITES).isEmpty())
            assertEquals(listOf(video.id()), reopened.shelf(Shelf.LATER).map { it.id() })
        }
    }

    @Test fun subscriptionsDedupeCacheAndRetainPartialResults() = runBlocking {
        val lib = Library.get(context)
        val a = channel("a"); val b = channel("b")
        lib.change { subscribe(a); subscribe(b); subscribe(a) }
        val shared = hit("ccccccccccc", stamp = 100)
        fun page(vararg hits: LabProvider.Hit) = LabProvider.SearchResult(hits.toList(), hits.size, hits.size, 0, null, null)
        assertEquals(0, refreshFeed(lib, false, { page(shared) }, { 1000L }))
        var calls = 0
        assertEquals(0, refreshFeed(lib, false, { calls++; page() }, { 1100L }))
        assertEquals(0, calls)
        val newer = hit("ddddddddddd", stamp = 200)
        assertEquals(1, refreshFeed(lib, true, { if (it == a.id()) throw ProviderFailure("TIMEOUT") else page(newer, shared) }, { 32_000L }))
        // A failure ends this bounded batch; the next eligible channel is tried after the shared cooldown.
        assertEquals(listOf(shared.id()), lib.read { feed().map { it.id() } })
        assertEquals(0, refreshFeed(lib, true, { page(newer, shared) }, { 48_000L }))
        assertEquals(listOf(newer.id(),shared.id()), lib.read { feed().map { it.id() } })
        assertEquals(0, refreshFeed(lib, false, { error("retry ran during cooldown") }, { 48_050L }))
        lib.change { unsubscribe(b.id()) }
        assertEquals(listOf(shared.id()), lib.read { feed().map { it.id() } })
    }

    @Test fun sponsorResponseFiltersVideoActionsAndUsesOfflineCache() = runBlocking {
        val lib = Library.get(context)
        val id = "aaaaaaaaaaa"
        val json = JSONArray("""[{"videoID":"bbbbbbbbbbb","segments":[]},{"videoID":"aaaaaaaaaaa","segments":[
            {"category":"sponsor","actionType":"skip","segment":[1.25,3.5]},
            {"category":"intro","actionType":"mute","segment":[0,2]},
            {"category":"sponsor","segment":[7,2]},{"category":"invented","segment":[2,3]}]}]""")
        val expected = listOf(Segment(1250,3500,"sponsor"))
        var calls = 0
        val fetched = SponsorBlock.segments(lib,id,1000) { calls++; SponsorBlock.forVideo(id,json) }
        assertEquals(expected,fetched)
        assertEquals(expected,SponsorBlock.segments(lib,id,2000) { error("unexpected request") })
        assertEquals(expected,SponsorBlock.segments(lib,id,90_000_000) { throw java.io.IOException() })
        assertEquals(1,calls)
    }
}

