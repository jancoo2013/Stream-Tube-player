// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HomeScrollControlsTest {
    @Test fun returnControlAppearsAroundTwoAndAHalfViewports() {
        assertFalse(showHomeScrollTop(firstIndex = 0, firstOffset = 0, itemStride = 300, viewport = 600))
        assertFalse(showHomeScrollTop(firstIndex = 5, firstOffset = 299, itemStride = 300, viewport = 600))
        assertTrue(showHomeScrollTop(firstIndex = 6, firstOffset = 0, itemStride = 300, viewport = 600))
        assertTrue(showHomeScrollTop(firstIndex = 500, firstOffset = 0, itemStride = 300, viewport = 600))
        assertTrue(showHomeScrollTop(firstIndex = 4, firstOffset = 0, itemStride = 300, viewport = 600, alreadyVisible = true))
        assertFalse(showHomeScrollTop(firstIndex = 1, firstOffset = 20, itemStride = 300, viewport = 600, alreadyVisible = true))
    }

    @Test fun distantReturnJumpsOnceAndRejectsRepeatedActivation() = runBlocking {
        val motion = HomeScrollToTop(HomeImpressions())
        val calls = mutableListOf<String>()
        motion.scroll(firstIndex = 500, jump = {
            assertTrue(motion.active)
            calls += "jump $it"
            motion.scroll(500, { fail("duplicate jump") }, { fail("duplicate animation") })
        }, animate = {
            assertTrue(motion.active)
            calls += "animate $it"
        })
        assertFalse(motion.active)
        assertEquals(listOf("jump 2", "animate 0"), calls)
    }

    @Test fun returnDiscardsUnqualifiedDwellAndSuppressesPassingCards() = runBlocking {
        val impressions = HomeImpressions().apply { setScope("scope") }
        val motion = HomeScrollToTop(impressions)
        val firstCard = VisibleHomeCard("aaaaaaaaaaa", null)
        val passingCard = VisibleHomeCard("bbbbbbbbbbb", null)
        fun sample(time: Long, card: VisibleHomeCard) {
            if (!motion.active) impressions.sample(1, time, listOf(card))
        }
        for (time in 0L..700L step 100) sample(time, firstCard)
        assertTrue(impressions.recent(700L).isEmpty())
        motion.scroll(firstIndex = 6, jump = { fail("nearby return should animate directly") }, animate = {
            for (time in 710L..1510L step 100) sample(time, passingCard)
        })
        assertTrue(impressions.recent(1510L).isEmpty())

        // Also verify a quick return discards dwell even before the maximum sample gap elapses.
        for (time in 1600L..2300L step 100) sample(time, firstCard)
        motion.scroll(firstIndex = 6, jump = { fail("unexpected jump") }, animate = {})
        sample(2400L, firstCard)
        assertTrue(impressions.recent(2400L).isEmpty())
        for (time in 2500L..3200L step 100) sample(time, firstCard)
        assertEquals(listOf(firstCard.videoId), impressions.recent(3200L).map { it.videoId })
    }

    @Test fun interruptedAnimationRestoresViewportObservation() = runBlocking {
        val motion = HomeScrollToTop(HomeImpressions())
        try {
            motion.scroll(firstIndex = 6, jump = { fail("unexpected jump") },
                animate = { throw CancellationException() })
            fail("expected interrupted animation")
        } catch (_: CancellationException) {
            assertFalse(motion.active)
        }
    }
}
