package com.jancoo2013.extractorlab
import org.junit.Assert.*
import org.junit.Test
class VideoDurationTest {
    @Test fun formatsOnlyKnownPositiveDurations() {
        assertNull(VideoDuration.format(-1))
        assertNull(VideoDuration.format(0))
        assertEquals("0:09", VideoDuration.format(9))
        assertEquals("59:59", VideoDuration.format(3599))
        assertEquals("1:01:01", VideoDuration.format(3661))
    }
}
