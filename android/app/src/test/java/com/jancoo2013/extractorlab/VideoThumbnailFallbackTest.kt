// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VideoThumbnailFallbackTest {
    private val id = "abcdefghijk"
    private val base = "https://i.ytimg.com/vi/$id/"
    private val supplied = base + "custom.jpg"

    @Test fun suppliedImageWinsWithoutExtraRequests() = runBlocking {
        val calls = mutableListOf<String>()
        val result = VideoThumbnailFallback.resolve(id, supplied) {
            calls += it.url
            "image"
        }
        assertEquals("image", result)
        assertEquals(listOf(supplied), calls)
    }

    @Test fun missingImageUsesStandardVideoThumbnail() = runBlocking {
        val calls = mutableListOf<String>()
        val result = VideoThumbnailFallback.resolve(id, null) {
            calls += it.url
            it.url
        }
        assertEquals(base + "hqdefault.jpg", result)
        assertEquals(listOf(result), calls)
    }

    @Test fun failedSuppliedAndHighResolutionImagesFallBackToVideoFrame() = runBlocking {
        val calls = mutableListOf<VideoThumbnailFallback.Candidate>()
        val result = VideoThumbnailFallback.resolve(id, supplied) {
            calls += it
            if (it.url.endsWith("/1.jpg")) "frame" else null
        }
        assertEquals("frame", result)
        assertEquals(listOf(supplied, base + "hqdefault.jpg", base + "mqdefault.jpg",
            base + "0.jpg", base + "1.jpg"), calls.map { it.url })
        assertTrue(calls.subList(1,4).all { it.minimumWidth == 320 })
    }

    @Test fun duplicateAndUnsafeUrlsAreNotRequested() {
        val candidates = VideoThumbnailFallback.candidates(id, base + "hqdefault.jpg")
        assertEquals(6, candidates.size)
        assertEquals(320, candidates.first().minimumWidth)
        assertTrue(VideoThumbnailFallback.candidates(id, "https://evil.example/img").all {
            it.url.startsWith(base)
        })
        assertTrue(VideoThumbnailFallback.candidates("../bad", null).isEmpty())
        assertTrue(VideoThumbnailFallback.candidates(id, "http://i.ytimg.com/unsafe").none {
            it.url.startsWith("http:")
        })
    }

    @Test fun exhaustedFallbackIsBoundedAndReturnsNull() = runBlocking {
        var calls = 0
        val result = VideoThumbnailFallback.resolve<String>(id, supplied) { calls++; null }
        assertNull(result)
        assertEquals(7, calls)
    }

    @Test fun cancellationDoesNotTriggerMoreRequests() = runBlocking {
        var calls = 0
        try {
            VideoThumbnailFallback.resolve<String>(id, supplied) {
                calls++
                throw CancellationException("cancelled card")
            }
            fail("Cancellation swallowed")
        } catch (_: CancellationException) {
            assertEquals(1, calls)
        }
    }
}
