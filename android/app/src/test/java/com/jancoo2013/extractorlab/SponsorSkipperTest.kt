package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class SponsorSkipperTest {
    private val parts = listOf(Segment(100, 300, "sponsor"), Segment(250, 400, "intro"), Segment(500, 600, "sponsor"))
    @Test fun overlapUndoSeekAndReentry() {
        val s = SegmentSkipper()
        val categories = setOf("sponsor","intro")
        assertNull(s.next(parts,categories,99,1000))
        assertEquals(400L, s.next(parts,categories,200,1000)?.end)
        assertNull(s.next(parts,categories,200,1000))
        assertEquals(200L,s.undo())
        assertNull(s.next(parts,categories,250,1000))
        assertEquals(400L,s.nextBoundary(parts,categories,250))
        assertNull(s.next(parts,categories,400,1000))
        assertEquals(400L,s.next(parts,categories,120,1000)?.end)
    }
    @Test fun disabledCategoriesDurationAndUnknownDuration() {
        assertNull(SegmentSkipper().next(parts,emptySet(),110,-1))
        assertEquals(300L,SegmentSkipper().next(parts,setOf("sponsor"),110,-1)?.end)
        assertEquals(550L,SegmentSkipper().next(parts,setOf("sponsor"),530,550)?.end)
    }
}
