package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoViewportTest {
    @Test fun portraitKeepsDetailsBelowVideo() {
        val b = VideoViewport.compute(720, 1100, 600, 12, false)
        assertEquals(405, b.videoHeight)
        assertEquals(b.videoHeight, b.detailsY)
        assertEquals(695, b.detailsHeight)
    }

    @Test fun narrowPortraitKeepsTimelineAndDetailsBelowVideo() {
        val b = VideoViewport.compute(320, 650, 600, 12, false, timelineHeight = 74)
        assertEquals(180, b.videoHeight)
        assertEquals(254, b.detailsY)
        assertEquals(396, b.detailsHeight)
    }

    @Test fun wideLayoutFitsTimelineInVideoColumn() {
        val b = VideoViewport.compute(1200, 600, 600, 12, false, timelineHeight = 74)
        assertEquals(588, b.videoY + b.videoHeight + 74)
        assertTrue(b.videoX + b.videoWidth < b.detailsX)
        assertEquals(576, b.detailsHeight)
    }

    @Test fun fullscreenDoesNotReserveTimelineSpace() {
        val b = VideoViewport.compute(1100, 720, 600, 12, true, timelineHeight = 74)
        assertEquals(VideoViewport(0, 0, 1100, 720, 0, 0, 0, 0), b)
    }

    @Test fun landscapeAllocatesDisjointRegions() {
        val b = VideoViewport.compute(1200, 600, 600, 12, false)
        assertTrue(b.videoX + b.videoWidth < b.detailsX)
        assertEquals(1188, b.detailsX + b.detailsWidth)
        assertEquals(576, b.videoHeight)
    }

    @Test fun fullscreenRoundTripRestoresOriginalBounds() {
        val initial = VideoViewport.compute(720, 1100, 600, 12, false)
        assertEquals(VideoViewport(0, 0, 1100, 720, 0, 0, 0, 0),
            VideoViewport.compute(1100, 720, 600, 12, true))
        assertEquals(initial, VideoViewport.compute(720, 1100, 600, 12, false))
    }

    @Test fun tinyHeightDoesNotProduceNegativeBounds() {
        val b = VideoViewport.compute(720, 20, 600, 12, false)
        assertEquals(20, b.videoHeight)
        assertEquals(0, b.detailsHeight)
    }
}
