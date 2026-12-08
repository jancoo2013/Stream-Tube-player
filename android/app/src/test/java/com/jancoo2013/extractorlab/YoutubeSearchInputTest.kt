// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Test

class YoutubeSearchInputTest {
    private val id = "Abcde_12-34"
    private val result = SearchInput.Video(id)

    @Test fun standardWatchLink() {
        assertEquals(result, YoutubeSearchInput.classify("https://www.youtube.com/watch?v=$id"))
        assertEquals(result, YoutubeSearchInput.classify("HTTPS://YouTube.com:443/watch?v=$id"))
    }

    @Test fun shortenedLink() {
        assertEquals(result, YoutubeSearchInput.classify("https://youtu.be/$id"))
    }

    @Test fun shortsLink() {
        assertEquals(result, YoutubeSearchInput.classify("https://youtube.com/shorts/$id"))
    }

    @Test fun liveLink() {
        assertEquals(result, YoutubeSearchInput.classify("https://www.youtube.com/live/$id"))
    }

    @Test fun mobileHost() {
        assertEquals(result, YoutubeSearchInput.classify("https://m.youtube.com/watch?v=$id"))
    }

    @Test fun trackingParametersDoNotChangeTheId() {
        assertEquals(result, YoutubeSearchInput.classify("https://youtube.com/watch?utm_source=share&v=$id&si=abc%2Fdef&t=12"))
        assertEquals(result, YoutubeSearchInput.classify("https://youtu.be/$id?si=share"))
    }

    @Test fun preservesPlaylistAndStartingVideoFromSupportedHttpsLinks() {
        val playlist = "PL_very-long-playlist-id"
        assertEquals(SearchInput.Playlist(playlist, null),
            YoutubeSearchInput.classify("https://www.youtube.com/playlist?list=$playlist"))
        assertEquals(SearchInput.Playlist(playlist, id),
            YoutubeSearchInput.classify("https://www.youtube.com/watch?v=$id&list=$playlist&index=3"))
        assertEquals(SearchInput.Playlist(playlist, id),
            YoutubeSearchInput.classify("https://youtu.be/$id?list=$playlist"))
        assertEquals(result, YoutubeSearchInput.classify("https://youtu.be/$id?list=short"))
        invalid("https://www.youtube.com/playlist?list=$playlist&%6Cist=$playlist",
            "https://www.youtube.com/playlist?list=$playlist%26v%3D$id")
    }

    @Test fun recognizesAUrlPastedWithSurroundingText() {
        assertEquals(result, YoutubeSearchInput.classify("Посмотри\nhttps://youtu.be/$id\nВидео о космосе"))
    }

    @Test fun rejectsIncompleteIdsAndAmbiguousParameters() {
        invalid("https://youtu.be/$id" + "x", "https://youtube.com/watch?v=short",
            "https://youtu.be/Abcde_12+34", "https://youtube.com/watch?v=",
            "https://youtube.com/watch?v=$id&v=$id", "https://youtube.com/watch?v=$id&%76=$id",
            "https://youtube.com/watch?%76=$id", "https://youtube.com/watch?v=%41bcde_12-34")
    }

    @Test fun rejectsUnsupportedYoutubePathsAndMissingHttps() {
        invalid("https://youtube.com/channel/$id", "https://youtube.com/playlist?list=short",
            "https://youtube.com/embed/$id", "https://youtu.be/$id/more",
            "https://youtube.com/%77atch?v=$id", "m.youtube.com/watch?v=$id", "//youtu.be/$id")
    }

    @Test fun rejectsLookalikeHostsAndRedirects() {
        invalid("https://youtube.com.evil.example/watch?v=$id", "https://sub.youtube.com/watch?v=$id",
            "https://youtu.be.evil.example/$id", "https://example.org/?next=https://youtu.be/$id",
            "https://www.youtube.com./watch?v=$id")
    }

    @Test fun rejectsUnsupportedSchemesCredentialsPortsAndMalformedUris() {
        invalid("http://youtu.be/$id", "javascript:void(0)", "file:///test", "intent://youtu.be/$id",
            "https://user@www.youtube.com/watch?v=$id", "https://www.youtube.com:8443/watch?v=$id",
            "https://www.youtube.com:/watch?v=$id", "https://youtu.be/$id#t=25",
            "https://youtu.be/$id?x=%", "https://", "https:/youtu.be/$id")
    }

    @Test fun rejectsMultipleUrlsAndBareExternalLinks() {
        invalid("https://youtu.be/$id https://youtu.be/$id", "example.org/video", "https://youtu.be/$id http://example.org")
    }

    @Test fun ordinaryTextRemainsASearch() {
        assertEquals(SearchInput.Query("YouTube космология"), YoutubeSearchInput.classify(" YouTube космология "))
        assertEquals(SearchInput.Query("YouTube: советы"), YoutubeSearchInput.classify("YouTube: советы"))
        assertEquals(SearchInput.Query("A.I. documentary"), YoutubeSearchInput.classify("A.I. documentary"))
        assertEquals(SearchInput.Empty, YoutubeSearchInput.classify(" "))
        assertEquals(SearchInput.TooLong, YoutubeSearchInput.classify("а".repeat(201)))
        assertEquals(SearchInput.TooLong, YoutubeSearchInput.classify("https://youtu.be/$id?t=" + "x".repeat(4096)))
    }

    private fun invalid(vararg values: String) {
        for (value in values) assertEquals(value, SearchInput.UnsupportedUrl, YoutubeSearchInput.classify(value))
    }
}
