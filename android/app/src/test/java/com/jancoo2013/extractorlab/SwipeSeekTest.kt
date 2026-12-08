// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class SwipeSeekTest {
    @Test fun onlyClearHorizontalDragStartsSeek() {
        assertEquals(SwipeSeek.Direction.UNDECIDED, SwipeSeek.direction(4f, 2f, 16f))
        assertEquals(SwipeSeek.Direction.HORIZONTAL, SwipeSeek.direction(40f, 5f, 16f))
        assertEquals(SwipeSeek.Direction.HORIZONTAL, SwipeSeek.direction(-40f, 5f, 16f))
        assertEquals(SwipeSeek.Direction.OTHER, SwipeSeek.direction(4f, 40f, 16f))
        assertEquals(SwipeSeek.Direction.OTHER, SwipeSeek.direction(40f, 35f, 16f))
    }

    @Test fun directionAndDistanceDeterminePosition() {
        assertEquals(160_000L, SwipeSeek.target(100_000L, 600_000L, 200f, 400))
        assertEquals(40_000L, SwipeSeek.target(100_000L, 600_000L, -200f, 400))
        assertEquals(15_000L, SwipeSeek.target(10_000L, 20_000L, 100f, 400))
    }

    @Test fun targetsAreClampedAndUnknownDurationDoesNotSeek() {
        assertEquals(0L, SwipeSeek.target(2_000L, 20_000L, -500f, 400))
        assertEquals(20_000L, SwipeSeek.target(19_000L, 20_000L, 500f, 400))
        assertEquals(2_000L, SwipeSeek.target(2_000L, -1L, 500f, 400))
        assertEquals(2_000L, SwipeSeek.target(2_000L, 20_000L, Float.NaN, 400))
    }
}
