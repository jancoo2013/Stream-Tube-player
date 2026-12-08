package com.jancoo2013.videoplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSourceTest {
    @Test fun httpsDirectMediaPreservesSignedQuery() {
        val url = "https://example.org/video.mp4?signature=a%2Bb&x=1"
        assertEquals(url, PlaybackSource.network(url)?.value)
        assertEquals(SourceKind.NETWORK, PlaybackSource.network(url)?.kind)
    }

    @Test fun trimsAndNormalizesSchemeOnly() {
        assertEquals(
            "https://example.org/Live.M3U8?Token=ABC",
            PlaybackSource.network("  HTTPS://example.org/Live.M3U8?Token=ABC  ")?.value
        )
    }

    @Test fun rejectsInvalidNetworkInputs() {
        listOf("", "http://example.org/video.mp4", "file:///tmp/video.mp4",
            "content://provider/video", "https:///no-host", "https://user:pass@example.org/v",
            "https://example.org:65536/v", "https://example.org/a b", "not a URL",
            "https://example.org/%zz", "javascript:alert(1)").forEach {
            assertNull(it, PlaybackSource.network(it))
        }
    }

    @Test fun acceptsLocalDocumentUriOnly() {
        val value = "content://com.example.documents/document/123%3Afile.mp4"
        assertEquals(value, PlaybackSource.local(value)?.value)
        assertEquals(SourceKind.LOCAL, PlaybackSource.local(value)?.kind)
        assertNull(PlaybackSource.local("file:///sdcard/movie.mp4"))
        assertNull(PlaybackSource.local("content:///missing-provider"))
        assertNull(PlaybackSource.local("https://example.org/video.mp4"))
    }

    @Test fun manifestReadsStayWithinSelectedDocumentOrHttps() {
        val local = PlaybackSource.local("content://example/document/one")!!
        val remote = PlaybackSource.network("https://example.org/manifest.mpd")!!
        assertEquals(true, local.permitsRead(local.value))
        assertEquals(false, local.permitsRead("content://example/document/two"))
        assertEquals(false, remote.permitsRead(local.value))
        assertEquals(false, remote.permitsRead("file:///media/local"))
        assertEquals(true, remote.permitsRead("https://cdn.example.org/segment"))
    }

    @Test fun savedStateRevalidatesKindAndValue() {
        val url = "https://example.org/video.mpd"
        assertEquals(PlaybackSource.network(url), PlaybackSource.restore("NETWORK", url))
        assertEquals(PlaybackSource.local("content://p/v"), PlaybackSource.restore("LOCAL", "content://p/v"))
        assertNull(PlaybackSource.restore("LOCAL", url))
        assertNull(PlaybackSource.restore("NETWORK", "http://example.org/v"))
        assertNull(PlaybackSource.restore("UNKNOWN", url))
        assertNull(PlaybackSource.restore("NETWORK", null))
    }
}
