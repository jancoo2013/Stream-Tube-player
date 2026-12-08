// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class CaptionExportTest {
    private fun g(start: Long, end: Long?, vararg text: String) =
        ExportCueGroup(start * 1000, end?.times(1000), text.toList())

    @Test fun rollingGroupsKeepNewLinesAndMergeIdenticalIntervals() {
        val r = CaptionExport.format(listOf(g(0, 1000, "Привет"), g(1000, 2000, "Привет"),
            g(2000, 3000, "Привет", "мир"), g(3000, 4000, "мир")))
        assertEquals("Привет\nмир", r.text)
        assertTrue(r.srt.startsWith("1\n00:00:00,000 --> 00:00:02,000\nПривет\n\n"))
        assertTrue(r.srt.contains("00:00:02,000 --> 00:00:03,000\nПривет\nмир"))
    }

    @Test fun repeatedSpeechAfterGapIsNotRemoved() {
        assertEquals("да\nда", CaptionExport.format(listOf(g(0, 100, "да"), g(200, 300, "да"))).text)
    }

    @Test fun missingEndUsesNextBoundaryButNeverInventsFinalEnd() {
        val r = CaptionExport.format(listOf(g(100, null, "one"), g(200, null, "two")))
        assertEquals("one\ntwo", r.text)
        assertEquals("1\n00:00:00,100 --> 00:00:00,200\none\n\n", r.srt)
    }

    @Test fun sortingEmptyAndHourTimestamps() {
        val r = CaptionExport.format(listOf(g(3_601_234, 3_602_345, "  שלום  "), g(0, 10, ""), g(-1, 1, "bad")))
        assertEquals("שלום", r.text)
        assertTrue(r.srt.contains("01:00:01,234 --> 01:00:02,345"))
    }

    @Test fun longTextCanBeSavedButNotSentThroughBinder() {
        assertFalse(CaptionExport.format(listOf(g(0, 1000, "я".repeat(70_000)))).canSendText)
        assertTrue(CaptionExport.format(listOf(g(0, 1000, "hello"))).canSendText)
    }

    @Test fun filenameCannotContainPathSeparators() {
        assertEquals("youtube-abc_ru-ru_auto-auto.srt", CaptionExport.filename("abc/ru", "ru/auto", true, "srt"))
    }

    @Test fun emptyInputProducesEmptyOutput() {
        assertEquals(ExportedCaptions("", ""), CaptionExport.format(emptyList()))
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsOversizedResultInsteadOfTruncating() {
        CaptionExport.format(listOf(g(0, 1000, "a".repeat(4_000_001))))
    }
}
