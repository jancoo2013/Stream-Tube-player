package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class QualityOrderTest {
    @Test fun ordersKnownResolutionsWithoutInventingQuality() {
        val input = listOf("360p · MP4", "1080p60 · MP4 + AAC", "720p · MP4", "unknown")
        assertEquals(listOf(input[1], input[2], input[0], input[3]), input.sortedByDescending(QualityOrder::height))
        assertEquals(0, QualityOrder.height("99999999999999999999p"))
    }

    @Test fun choosesActualDefaultStream() {
        assertEquals(2, QualityOrder.defaultIndex(listOf("2160p", "720p", "1080p60", "360p")))
        assertEquals(1, QualityOrder.defaultIndex(listOf("360p", "720p")))
        assertEquals(1, QualityOrder.defaultIndex(listOf("2160p", "1440p")))
        assertEquals(0, QualityOrder.defaultIndex(listOf("unknown")))
        assertEquals(-1, QualityOrder.defaultIndex(emptyList()))
    }
}
