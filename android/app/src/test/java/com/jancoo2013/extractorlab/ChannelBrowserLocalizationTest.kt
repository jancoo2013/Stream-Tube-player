// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.localization.Localization

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelBrowserLocalizationTest {
    private val firstChannel = "UC" + "a".repeat(22)
    private val secondChannel = "UC" + "b".repeat(22)

    private fun channel(id: String, languages: List<String>) =
        LabProvider.Channel(id, "Test channel", null, null, "Test description", 12_500, null, false,
            Localization(languages.first()), null)

    private fun video(n: Int, title: String?, time: Long) =
        LabProvider.Hit(n.toString().padStart(11, '0'), title, "Test channel", null,
            90, 200, "05.11.2026", firstChannel, time)

    private fun page(vararg hits: LabProvider.Hit, next: Page? = null) =
        LabProvider.SearchResult(hits.toList(), hits.size, hits.size, 0, null, next)

    @Test fun preferenceChangeAppliesOnRefreshAndReplacesTheContinuation() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var preferences = listOf("ru", "en")
            val russian = Page("russian-cursor")
            val english = Page("english-cursor")
            val metadataRequests = mutableListOf<List<String>>()
            val calls = mutableListOf<Pair<String, Page?>>()
            val originalVideo = video(1, "Космические орбиты", 2_000)
            val localizedVideo = video(1, "Space orbits", 2_000)
            val newer = video(2, "Следующая запись", 3_000)
            val browser = ChannelBrowser(scope, { preferences }, { id, selected ->
                metadataRequests += selected
                channel(id, selected)
            }, { profile, cursor ->
                val locale = profile.uploadsLocale().languageCode
                calls += locale to cursor
                when (cursor) {
                    russian -> page(originalVideo, newer)
                    english -> page(video(3, "Next upload", 1_000))
                    else -> if (locale == "ru") page(originalVideo, next = russian)
                        else page(localizedVideo, next = english)
                }
            })
            browser.open(firstChannel)
            preferences = listOf("en", "ru")
            assertEquals(listOf("ru" to null), calls)
            browser.videos.next()
            assertEquals(listOf(originalVideo, newer), browser.videos.items)
            assertEquals(listOf(newer, originalVideo), ChannelVideoOrder.newestFirst(browser.videos.items))
            assertEquals("Test description", browser.profile?.description())
            browser.videos.refresh()
            assertEquals(originalVideo.id(), browser.videos.items.single().id())
            assertEquals("Space orbits", browser.videos.items.single().title())
            browser.videos.next()
            assertEquals(listOf("ru" to null, "ru" to russian, "en" to null, "en" to english), calls)
            assertEquals(listOf(listOf("ru", "en"), listOf("en", "ru")), metadataRequests)
        } finally {
            scope.cancel()
        }
    }

    @Test fun failedLocalizedRefreshRetainsThePreviousChannelAndCursor() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var preferences = listOf("ru", "en")
            val russian = Page("russian-cursor")
            val first = video(1, "Первая запись", 2_000)
            val next = video(2, "Вторая запись", 1_000)
            val browser = ChannelBrowser(scope, { preferences }, ::channel, { channel, cursor ->
                when {
                    channel.uploadsLocale().languageCode == "en" ->
                        LabProvider.SearchResult(listOf(video(3, "Partial", 3_000)), 1, 1, 1, "PARSING", Page("discard"))
                    cursor == null -> page(first, next = russian)
                    else -> {
                        assertSame(russian, cursor)
                        page(next)
                    }
                }
            })
            browser.open(firstChannel)
            preferences = listOf("en", "ru")
            browser.videos.refresh()
            assertEquals("PARSING", browser.videos.error)
            assertEquals("ru", browser.profile?.uploadsLocale()?.languageCode)
            assertEquals(listOf(first), browser.videos.items)
            browser.videos.next()
            assertEquals(listOf(first, next), browser.videos.items)
            assertFalse(browser.videos.loading)
        } finally {
            scope.cancel()
        }
    }

    @Test fun missingTitlesOnRefreshKeepOnlyKnownSameIdTitles() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var preferences = listOf("ru", "en")
            val browser = ChannelBrowser(scope, { preferences }, ::channel, { channel, _ ->
                if (channel.uploadsLocale().languageCode == "ru") {
                    page(video(1, "Первое видео", 2_000), video(2, "Второе видео", 1_000))
                } else {
                    page(video(1, null, 2_100), video(2, "  ", 1_100), video(3, null, 900))
                }
            })
            browser.open(firstChannel)
            preferences = listOf("en", "ru")
            browser.videos.refresh()
            assertEquals(listOf("Первое видео", "Второе видео", null), browser.videos.items.map { it.title() })
            assertEquals(listOf(2_100L, 1_100L, 900L), browser.videos.items.map { it.publishedMs() })
        } finally {
            scope.cancel()
        }
    }

    @Test fun obsoleteRequestCannotPublishItsProfileOrVideos() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val obsolete = CompletableDeferred<Unit>()
        try {
            val nextVideo = video(2, "Next channel", 2_000)
            val browser = ChannelBrowser(scope, { listOf("ru", "en") }, ::channel, { channel, _ ->
                if (channel.id() == firstChannel) {
                    withContext(NonCancellable) { obsolete.await() }
                    page(video(1, "Obsolete page", 1_000))
                } else {
                    page(nextVideo)
                }
            })
            browser.open(firstChannel)
            assertTrue(browser.videos.loading)
            browser.open(secondChannel)
            obsolete.complete(Unit)
            assertEquals(secondChannel, browser.id)
            assertEquals(secondChannel, browser.profile?.id())
            assertEquals(listOf(nextVideo), browser.videos.items)
            assertFalse(browser.videos.loading)
            browser.close()
            assertNull(browser.profile)
            assertTrue(browser.videos.items.isEmpty())
        } finally {
            obsolete.complete(Unit)
            scope.cancel()
        }
    }
}
