package com.jancoo2013.videoplayer

import org.junit.Assert.*
import org.junit.Test

class SplitStreamInputTest {
    @Test fun preservesSignedUrls() {
        val pair = SplitStreamInput.fromHttps(" HTTPS://example.org/v.mp4?a=%2B ", "https://example.org/a.m4a")!!
        assertEquals("https://example.org/v.mp4?a=%2B", pair.video)
        assertEquals("https://example.org/a.m4a", pair.audio)
    }
    @Test fun rejectsMalformedAndDuplicatePairs() {
        val a = "https://example.org/audio"
        for (v in listOf(a, "http://example.org/v", "https://user@example.org/v",
            "file:///video.mp4", "https://example.org/v#x", "", "https://example.org/" + "a".repeat(8192))) {
            assertNull(SplitStreamInput.fromHttps(v, a))
        }
        assertNull(SplitStreamInput.fromHttps("https://example.org/video", "content://test/audio"))
    }
}
