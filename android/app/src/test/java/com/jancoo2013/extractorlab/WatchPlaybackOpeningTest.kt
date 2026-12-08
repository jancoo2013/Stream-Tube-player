// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPlaybackOpeningTest {
    @Test fun autoplayWaitsForReadinessAndRestoresTheSavedPositionOnlyOnce() {
        val opening = WatchPlaybackOpening(autoplay = true)
        assertNull(opening.takeStart(ready = false, savedPositionMs = 18_000, durationMs = 65_000))
        assertTrue(opening.pending)

        assertEquals(18_000L, opening.takeStart(ready = true, savedPositionMs = 18_000, durationMs = 65_000))
        assertTrue(opening.autoplay)
        assertFalse(opening.pending)

        assertNull(opening.takeStart(ready = true, savedPositionMs = 18_000, durationMs = 65_000))
    }

    @Test fun invalidPositionsStartFromZeroUsingTheInspectedDuration() {
        for (saved in listOf(-1L, 0L, 65_000L, 66_000L)) {
            val opening = WatchPlaybackOpening(autoplay = true)
            assertEquals(0L, opening.takeStart(ready = true, savedPositionMs = saved, durationMs = 65_000))
        }
    }

    @Test fun returningToAPausedWatchRestoresPositionWithoutAutoplay() {
        val returning = WatchPlaybackOpening(autoplay = false)
        assertEquals(18_000L, returning.takeStart(ready = true, savedPositionMs = 18_000, durationMs = 65_000))
        assertFalse(returning.autoplay)
        assertNull(returning.takeStart(ready = true, savedPositionMs = 18_000, durationMs = 65_000))

        val nextVideo = WatchPlaybackOpening(autoplay = true)
        assertEquals(0L, nextVideo.takeStart(ready = true, savedPositionMs = 0, durationMs = 25_000))
        assertTrue(nextVideo.autoplay)
    }
}
