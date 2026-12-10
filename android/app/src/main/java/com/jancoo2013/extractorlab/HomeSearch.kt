// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import org.schabi.newpipe.extractor.Page

internal enum class Destination(val label: String, val shelf: Shelf? = null) {
    HOME("Главная"), LIBRARY("Библиотека"), SUBSCRIPTIONS("Подписки"), HISTORY("История", Shelf.HISTORY),
    FAVORITES("Избранное", Shelf.FAVORITES), LATER("Смотреть позже", Shelf.LATER), SETTINGS("Настройки");

    companion object {
        val libraryEntries = listOf(HISTORY, FAVORITES, LATER, SUBSCRIPTIONS)
    }
}

internal enum class HomeBackAction { LEAVE_FULLSCREEN, CLOSE_VIDEO, CLOSE_CHANNEL, SHOW_LIBRARY, SHOW_RECOMMENDATIONS }

internal class HomeNavigation(private val search: HomeSearch) {
    var destination by mutableStateOf(Destination.HOME)
        private set

    fun navigate(next: Destination) {
        search.showRecommendations()
        destination = next
    }

    fun backAction(fullscreen: Boolean, watching: Boolean, channelOpen: Boolean): HomeBackAction? = when {
        fullscreen -> HomeBackAction.LEAVE_FULLSCREEN
        watching -> HomeBackAction.CLOSE_VIDEO
        channelOpen -> HomeBackAction.CLOSE_CHANNEL
        destination in Destination.libraryEntries -> HomeBackAction.SHOW_LIBRARY
        destination != Destination.HOME || search.expanded -> HomeBackAction.SHOW_RECOMMENDATIONS
        else -> null
    }
}

internal class HomeSearch(
    scope: CoroutineScope,
    private val observeQuery: (String) -> Unit,
    private val openVideo: (String) -> Unit,
    private val findVideos: suspend (String, Page?) -> LabProvider.SearchResult = { query, cursor ->
        extract { LabProvider.search(query, cursor) }
    },
    val channel: SearchChannel = SearchChannel(scope),
    private val openPlaylist: (SearchInput.Playlist) -> Unit = { it.videoId?.let(openVideo) }
) {
    val videos = VideoPages(scope)
    var expanded by mutableStateOf(false)
        private set
    var draft by mutableStateOf("")
        private set
    var submittedQuery by mutableStateOf<String?>(null)
        private set
    var inputError by mutableStateOf<String?>(null)
        private set

    fun open() { expanded = true }

    // Only a complete YouTube link may open while editing. Text searches wait for submission.
    fun edit(value: String): Boolean {
        if (value == draft) return false
        draft = value
        when (val input = classifyDraft()) {
            is SearchInput.Video -> openVideo(input.id)
            is SearchInput.Playlist -> openPlaylist(input)
            else -> return false
        }
        return true
    }

    /** Returns true when the results list should scroll to the top. */
    fun submit(): Boolean {
        when (val input = classifyDraft()) {
            SearchInput.Empty, SearchInput.UnsupportedUrl, SearchInput.TooLong -> Unit
            is SearchInput.Video -> openVideo(input.id)
            is SearchInput.Playlist -> openPlaylist(input)
            is SearchInput.Query -> {
                expanded = true
                if (input.text == submittedQuery) refresh()
                else {
                    submittedQuery = input.text
                    observeQuery(input.text)
                    videos.first { cursor -> findVideos(input.text, cursor) }
                    channel.search(input.text)
                }
                return true
            }
        }
        return false
    }

    private fun classifyDraft(): SearchInput = YoutubeSearchInput.classify(draft).also { input ->
        inputError = when (input) {
            SearchInput.UnsupportedUrl -> "Вставь поддерживаемую HTTPS-ссылку на видео или плейлист YouTube."
            SearchInput.TooLong -> "Запрос слишком длинный."
            else -> null
        }
    }

    fun refresh() {
        val query = submittedQuery ?: return
        if (videos.loading || channel.loading) return
        videos.refresh()
        channel.search(query)
    }

    fun showRecommendations() {
        expanded = false
        inputError = null
        if (submittedQuery == null) return
        submittedQuery = null
        videos.clear()
        channel.clear()
    }
}
