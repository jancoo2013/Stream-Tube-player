package com.jancoo2013.videoplayer

import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class MetadataRequestTest {
    @Test fun usesFixedEndpointAndNoCredentialInUrl() {
        val u = URI(MetadataRequest.url("abc_def-123"))
        assertEquals("https",u.scheme)
        assertEquals("www.googleapis.com",u.host)
        assertEquals("/youtube/v3/videos",u.path)
        val p = u.rawQuery.split("&").associate {
            val kv=it.split("=",limit=2)
            kv[0] to URLDecoder.decode(kv[1],"UTF-8")
        }
        assertEquals("abc_def-123",p["id"])
        assertEquals("snippet,contentDetails,statistics,status",p["part"])
        assertFalse(p.containsKey("key"))
    }
    @Test fun rejectsMalformedIds() {
        for (id in listOf("", "a", "abcdefghijkl", "abc/def-123", "abc def-123", "абвгдежзийк")) {
            assertFalse(MetadataRequest.validId(id))
            try { MetadataRequest.url(id); fail("invalid ID accepted") } catch (_: IllegalArgumentException) {}
        }
    }
}
