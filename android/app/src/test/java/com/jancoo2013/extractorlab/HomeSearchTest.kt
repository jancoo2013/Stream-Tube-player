// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.Page

class HomeSearchTest {
    private class Fixture : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val videoRequests = mutableListOf<Pair<String, Page?>>()
        val channelRequests = mutableListOf<String>()
        val observations = mutableListOf<String>()
        val openedVideos = mutableListOf<String>()
        var loadVideos: suspend (String, Page?) -> LabProvider.SearchResult = { _, _ -> page("aaaaaaaaaaa") }
        var findChannel: suspend (String) -> LabProvider.ChannelMatch? = { query ->
            LabProvider.ChannelMatch("UC" + "a".repeat(22), query, null, 10)
        }
        val search = HomeSearch(scope, { observations += it }, { openedVideos += it },
            findVideos = { query, cursor ->
                videoRequests += query to cursor
                loadVideos(query, cursor)
            },
            channel = SearchChannel(scope) { query ->
                channelRequests += query
                findChannel(query)
            })
        val navigation = HomeNavigation(search)

        fun submit(query: String) {
            assertFalse(search.edit(query))
            assertTrue(search.submit())
        }

        override fun close() = scope.cancel()
    }

    @Test fun launchUsesHomeAndLibraryAndSettingsAreReachable() = Fixture().use { f ->
        assertEquals(Destination.HOME, f.navigation.destination)
        assertNull(f.search.submittedQuery)
        assertNull(f.navigation.backAction(false, false, false))
        assertEquals(setOf("HOME", "LIBRARY", "SETTINGS", "SUBSCRIPTIONS", "HISTORY", "FAVORITES", "LATER"),
            Destination.entries.map { it.name }.toSet())
        assertEquals(listOf(Destination.HISTORY, Destination.FAVORITES, Destination.LATER, Destination.SUBSCRIPTIONS),
            Destination.libraryEntries)
        f.navigation.navigate(Destination.LIBRARY)
        assertEquals(HomeBackAction.SHOW_RECOMMENDATIONS, f.navigation.backAction(false, false, false))
        for (destination in Destination.libraryEntries) {
            f.navigation.navigate(destination)
            assertEquals(destination, f.navigation.destination)
            assertEquals(HomeBackAction.SHOW_LIBRARY, f.navigation.backAction(false, false, false))
            f.navigation.navigate(Destination.LIBRARY)
            assertEquals(Destination.LIBRARY, f.navigation.destination)
        }
        f.navigation.navigate(Destination.SETTINGS)
        assertEquals(HomeBackAction.SHOW_RECOMMENDATIONS, f.navigation.backAction(false, false, false))
        f.navigation.navigate(Destination.HOME)
        assertNull(f.navigation.backAction(false, false, false))
        assertTrue(f.videoRequests.isEmpty())
        assertTrue(f.channelRequests.isEmpty())
    }

    @Test fun openingSearchMakesSystemBackAvailableBeforeSubmission() = Fixture().use { f ->
        assertFalse(f.search.expanded)
        f.search.open()
        assertTrue(f.search.expanded)
        assertEquals(HomeBackAction.SHOW_RECOMMENDATIONS, f.navigation.backAction(false, false, false))
        assertTrue(f.videoRequests.isEmpty())
        assertTrue(f.channelRequests.isEmpty())
        f.search.showRecommendations()
        assertFalse(f.search.expanded)
        assertEquals(Destination.HOME, f.navigation.destination)
        assertNull(f.navigation.backAction(false, false, false))
    }

    @Test fun clearingQueryKeepsSearchOpenAndLeavesSubmittedResultsAvailable() = Fixture().use { f ->
        f.search.open()
        f.submit("Космос")
        val results = f.search.videos.items
        f.search.edit("")
        assertEquals("", f.search.draft)
        assertTrue(f.search.expanded)
        assertEquals("Космос", f.search.submittedQuery)
        assertSame(results, f.search.videos.items)
        assertTrue(f.videoRequests.size == 1 && f.channelRequests.size == 1)
    }

    @Test fun submittingTextStartsBothSearchesAndPaginatesTheSameQuery() = Fixture().use { f ->
        val cursor = Page("test-next-page")
        f.loadVideos = { _, next ->
            if (next == null) page("aaaaaaaaaaa", next = cursor) else page("aaaaaaaaaaa", "bbbbbbbbbbb")
        }
        f.submit("телескоп")
        assertEquals("телескоп", f.search.submittedQuery)
        assertEquals("телескоп", f.search.channel.match?.name())
        assertEquals(listOf("aaaaaaaaaaa"), f.search.videos.items.map { it.id() })
        f.search.videos.next()
        assertEquals(listOf("телескоп" to null, "телескоп" to cursor), f.videoRequests)
        assertEquals(listOf("телескоп"), f.channelRequests)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), f.search.videos.items.map { it.id() })
        assertFalse(f.search.videos.more)
    }

    @Test fun editingKeepsResultsAndRefreshUsesTheSubmittedQuery() = Fixture().use { f ->
        f.submit("Орбиты")
        val hits = f.search.videos.items
        val channel = f.search.channel.match
        assertFalse(f.search.edit("Другая тема"))
        assertSame(hits, f.search.videos.items)
        assertSame(channel, f.search.channel.match)
        f.search.refresh()
        assertEquals(listOf("Орбиты" to null, "Орбиты" to null), f.videoRequests)
        assertEquals(listOf("Орбиты", "Орбиты"), f.channelRequests)
        assertEquals(listOf("Орбиты"), f.observations)
        assertEquals("Другая тема", f.search.draft)
    }

    @Test fun backFromResultsReturnsHomeAndPreservesTheDraft() = Fixture().use { f ->
        f.submit("Физика")
        assertEquals(HomeBackAction.SHOW_RECOMMENDATIONS, f.navigation.backAction(false, false, false))
        f.navigation.navigate(Destination.HOME)
        assertFalse(f.search.expanded)
        assertEquals("Физика", f.search.draft)
        assertNull(f.search.submittedQuery)
        assertNull(f.search.channel.match)
        assertTrue(f.search.videos.items.isEmpty())
        assertNull(f.navigation.backAction(false, false, false))
        f.search.refresh()
        assertEquals(1, f.videoRequests.size)
    }

    @Test fun videoAndChannelBackActionsKeepTheSameResults() = Fixture().use { f ->
        f.submit("Космос")
        val hits = f.search.videos.items
        val channel = f.search.channel.match
        assertEquals(HomeBackAction.LEAVE_FULLSCREEN, f.navigation.backAction(true, true, true))
        assertEquals(HomeBackAction.CLOSE_VIDEO, f.navigation.backAction(false, true, true))
        assertEquals(HomeBackAction.CLOSE_CHANNEL, f.navigation.backAction(false, false, true))
        assertEquals(HomeBackAction.SHOW_RECOMMENDATIONS, f.navigation.backAction(false, false, false))
        assertSame(hits, f.search.videos.items)
        assertSame(channel, f.search.channel.match)
        assertEquals("Космос", f.search.submittedQuery)
        assertEquals(1, f.videoRequests.size)
    }

    @Test fun pastingAVideoUrlOpensByIdWithoutEitherSearch() = Fixture().use { f ->
        val link = "https://youtu.be/Abcde_12-34?si=share"
        assertTrue(f.search.edit(link))
        assertFalse(f.search.edit(link))
        assertEquals(listOf("Abcde_12-34"), f.openedVideos)
        assertTrue(f.videoRequests.isEmpty())
        assertTrue(f.channelRequests.isEmpty())
        assertTrue(f.observations.isEmpty())
        assertNull(f.search.submittedQuery)
        assertEquals(HomeBackAction.CLOSE_VIDEO, f.navigation.backAction(false, true, false))
        assertNull(f.navigation.backAction(false, false, false))
    }

    @Test fun directOpenFromResultsKeepsThemAndInvalidLinksNeverStartSearch() = Fixture().use { f ->
        f.submit("Космос")
        val hits = f.search.videos.items
        assertFalse(f.search.edit("https://youtube.com.evil.example/watch?v=Abcde_12-34"))
        assertNotNull(f.search.inputError)
        assertFalse(f.search.submit())
        assertTrue(f.openedVideos.isEmpty())
        assertTrue(f.search.edit("https://m.youtube.com/watch?v=Abcde_12-34"))
        assertNull(f.search.inputError)
        assertEquals(listOf("Abcde_12-34"), f.openedVideos)
        assertEquals(listOf("Космос"), f.observations)
        assertEquals(1, f.videoRequests.size)
        assertEquals(1, f.channelRequests.size)
        assertSame(hits, f.search.videos.items)
        assertEquals("Космос", f.search.submittedQuery)
    }

    @Test fun lateVideoAndChannelResponsesCannotReplaceANewerQueryOrReopenSearch() = Fixture().use { f ->
        val old = CompletableDeferred<Unit>()
        val dismissed = CompletableDeferred<Unit>()
        try {
            f.loadVideos = { query, _ ->
                when (query) {
                    "старый" -> { withContext(NonCancellable) { old.await() }; page("aaaaaaaaaaa") }
                    "закрытый" -> { withContext(NonCancellable) { dismissed.await() }; page("ccccccccccc") }
                    else -> page("bbbbbbbbbbb")
                }
            }
            f.findChannel = { query ->
                if (query == "старый") withContext(NonCancellable) { old.await() }
                if (query == "закрытый") withContext(NonCancellable) { dismissed.await() }
                LabProvider.ChannelMatch("UC" + "a".repeat(22), query, null, 10)
            }
            f.submit("старый")
            f.submit("новый")
            old.complete(Unit)
            assertEquals(listOf("bbbbbbbbbbb"), f.search.videos.items.map { it.id() })
            assertEquals("новый", f.search.channel.match?.name())
            f.submit("закрытый")
            f.navigation.navigate(Destination.SETTINGS)
            dismissed.complete(Unit)
            assertTrue(f.search.videos.items.isEmpty())
            assertNull(f.search.channel.match)
            assertNull(f.search.submittedQuery)
            assertEquals(Destination.SETTINGS, f.navigation.destination)
        } finally {
            old.complete(Unit)
            dismissed.complete(Unit)
        }
    }

    @Test fun partialPageAndFailedRefreshKeepAvailableResultsAndAllowRetry() = Fixture().use { f ->
        var requests = 0
        f.loadVideos = { _, _ ->
            when (++requests) {
                1 -> page("aaaaaaaaaaa", errors = 1)
                2 -> throw ProviderFailure("TIMEOUT")
                else -> page("bbbbbbbbbbb")
            }
        }
        f.submit("новости")
        assertTrue(f.search.videos.partial)
        assertNull(f.search.videos.error)
        f.search.refresh()
        assertEquals("TIMEOUT", f.search.videos.error)
        assertEquals(listOf("aaaaaaaaaaa"), f.search.videos.items.map { it.id() })
        f.search.videos.retry()
        assertFalse(f.search.videos.partial)
        assertNull(f.search.videos.error)
        assertEquals(listOf("bbbbbbbbbbb"), f.search.videos.items.map { it.id() })
    }

    companion object {
        private fun page(vararg ids: String, next: Page? = null, errors: Int = 0) = LabProvider.SearchResult(
            ids.map { LabProvider.Hit(it, it, null, null, -1, -1, null, null, null) },
            ids.size, ids.size, errors, if (errors == 0) null else "PARSING", next
        )
    }
}
