package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamTrafficTest {
    @Test fun classifiesReadsAtVisibilityTransition() {
        val m = StreamTraffic()
        m.setBackground(false)
        m.add(StreamKind.VIDEO, 100, true)
        m.add(StreamKind.AUDIO, 20, true)
        m.add(StreamKind.COMBINED, 300, true)
        m.setBackground(true)
        m.add(StreamKind.VIDEO, 5, true)
        m.add(StreamKind.AUDIO, 70, true)
        m.add(StreamKind.COMBINED, 80, true)
        m.setBackground(false)
        m.add(StreamKind.VIDEO, 10, true)
        assertEquals(TrafficSnapshot(110, 20, 300, 5, 70, 80), m.snapshot())
    }

    @Test fun excludesNonNetworkAndInvalidReads() {
        val m = StreamTraffic()
        m.add(StreamKind.VIDEO, 1000, false)
        m.add(StreamKind.AUDIO, -1, true)
        m.add(StreamKind.COMBINED, 0, true)
        assertEquals(TrafficSnapshot(0, 0, 0, 0, 0, 0), m.snapshot())
    }

    @Test fun countsBeyondIntRange() {
        val m = StreamTraffic()
        repeat(3) { m.add(StreamKind.AUDIO, Int.MAX_VALUE, true) }
        assertEquals(3L * Int.MAX_VALUE, m.snapshot().backgroundAudio)
    }

    @Test fun concurrentReadsDoNotLoseBytes() {
        val m = StreamTraffic()
        val workers = List(4) { Thread { repeat(1000) { m.add(StreamKind.AUDIO, 10, true) } } }
        workers.forEach { it.start() }
        workers.forEach { it.join() }
        assertEquals(40_000L, m.snapshot().backgroundAudio)
    }
}
