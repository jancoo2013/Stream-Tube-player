// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChannelVideoOrderTest {
    private fun hit(n: Int, timestamp: Long?, label: String?): LabProvider.Hit =
        LabProvider.Hit(n.toString().padStart(11, '0'), "Video $n", "Channel", null,
            300L, -1L, label, null, timestamp)

    @Test fun knownExactDatesSortNewestFirst() {
        val older = hit(1, 1_000L, "01.11.2026")
        val newest = hit(2, 3_000L, "03.11.2026")
        val middle = hit(3, 2_000L, "02.11.2026")
        assertEquals(listOf(newest, middle, older),
            ChannelVideoOrder.newestFirst(listOf(older, newest, middle)))
    }

    @Test fun approximateDatePreservesProvidedChannelTabOrder() {
        val recent = hit(1, 3_000L, "2 дня назад")
        val old = hit(2, 1_000L, "01.11.2026")
        val input = listOf(recent, old)
        assertSame(input, ChannelVideoOrder.newestFirst(input))
    }

    @Test fun missingTimestampPreservesProvidedChannelTabOrder() {
        val unknown = hit(1, null, "01.11.2026")
        val known = hit(2, 3_000L, "03.11.2026")
        val input = listOf(unknown, known)
        assertSame(input, ChannelVideoOrder.newestFirst(input))
    }

    @Test fun missingDatePreservesProvidedChannelTabOrder() {
        val unknown = hit(1, 2_000L, null)
        val known = hit(2, 3_000L, "03.11.2026")
        val input = listOf(unknown, known)
        assertSame(input, ChannelVideoOrder.newestFirst(input))
    }

    @Test fun equalTimestampsRetainProviderOrder() {
        val a = hit(1, 2_000L, "02.11.2026")
        val b = hit(2, 2_000L, "02.11.2026")
        assertEquals(listOf(a, b), ChannelVideoOrder.newestFirst(listOf(a, b)))
    }

    @Test fun appendedOlderPageKeepsRecentVideosFirst() {
        val first = listOf(hit(1, 3_000L, "03.11.2026"), hit(2, 2_000L, "02.11.2026"))
        val appended = first + hit(3, 1_000L, "01.11.2026")
        assertEquals(appended, ChannelVideoOrder.newestFirst(appended))
    }

    @Test fun sortingNeverMutatesBackingPageList() {
        val oldest = hit(1, 1_000L, "01.11.2026")
        val newest = hit(2, 2_000L, "02.11.2026")
        val source = mutableListOf(oldest, newest)
        assertEquals(listOf(newest, oldest), ChannelVideoOrder.newestFirst(source))
        assertEquals(listOf(oldest, newest), source)
    }
}
