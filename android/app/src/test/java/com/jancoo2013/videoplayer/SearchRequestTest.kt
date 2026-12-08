package com.jancoo2013.videoplayer

import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class SearchRequestTest {
    @Test fun urlEncodesQueryAndPageWithoutCredentials() {
        val u = URI(SearchRequest.url("  שלום & test+  ", "a/b+?"))
        assertEquals("https", u.scheme)
        assertEquals("www.googleapis.com", u.host)
        assertEquals("/youtube/v3/search", u.path)
        val params = u.rawQuery.split("&").associate {
            val p = it.split("=", limit = 2)
            p[0] to URLDecoder.decode(p[1], "UTF-8")
        }
        assertEquals("שלום & test+", params["q"])
        assertEquals("a/b+?", params["pageToken"])
        assertEquals("video", params["type"])
        assertEquals("10", params["maxResults"])
        assertFalse(params.containsKey("key"))
    }

    @Test fun validatesKeyAndMapsErrors() {
        assertTrue(SearchRequest.validKey("A".repeat(30)))
        assertFalse(SearchRequest.validKey("A".repeat(30) + "\n"))
        assertFalse(SearchRequest.validKey(""))
        assertEquals("QUOTA", SearchRequest.httpError(403, "quotaExceeded"))
        assertEquals("QUOTA", SearchRequest.httpError(429, null))
        assertEquals("AUTH", SearchRequest.httpError(403, null))
        assertEquals("SERVER", SearchRequest.httpError(503, null))
    }
}
