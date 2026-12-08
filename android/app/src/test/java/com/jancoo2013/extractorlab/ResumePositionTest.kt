package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePositionTest {
    @Test fun fillMissingFieldsWithoutLosingSearchMetadata() {
        val id = "aaaaaaaaaaa"
        val sparse = LabProvider.Hit(id,"Result",null,null,-1,100,null,null,null)
        val details = LabProvider.Hit(id,"","Channel",null,45,-1,"01.02.2025",null,123L)
        val saved = sparse.enrich(details)
        assertEquals("Result",saved.title())
        assertEquals("Channel",saved.channel())
        assertEquals(45L,saved.duration())
        assertEquals(100L,saved.views())
        assertEquals("01.02.2025",saved.date())
    }
    @Test fun completionUnknownDurationAndInvalidValues() {
        assertEquals(0L, ResumePosition.clamp(7, 10, true))
        assertEquals(0L, ResumePosition.clamp(10, 10, false))
        assertEquals(7L, ResumePosition.clamp(7, -1, false))
        assertEquals(0L, ResumePosition.clamp(-10, 10, false))
        assertEquals(9L, ResumePosition.clamp(9, 10, false))
    }
}
