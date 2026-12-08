// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;
import org.junit.Test;
import org.schabi.newpipe.extractor.stream.*;
import static org.junit.Assert.*;
public class PlaybackEligibilityTest {
    @Test public void publicVodDoesNotDependOnLicenseLabel() {
        assertNull(PlaybackEligibility.rejection(StreamType.VIDEO_STREAM,0,StreamExtractor.Privacy.PUBLIC,ContentAvailability.AVAILABLE));
        assertNull(PlaybackEligibility.rejection(StreamType.VIDEO_STREAM,0,StreamExtractor.Privacy.PUBLIC,ContentAvailability.UNKNOWN));
        assertTrue(NetworkPolicy.validId(PlaybackEligibility.RECORDED_CC_TEST_ID));
    }
    @Test public void actualRestrictionsRemainRejected() {
        for (ContentAvailability a : new ContentAvailability[]{ContentAvailability.MEMBERSHIP,ContentAvailability.PAID,ContentAvailability.UPCOMING,null})
            assertEquals("AVAILABILITY_"+a,PlaybackEligibility.rejection(StreamType.VIDEO_STREAM,0,StreamExtractor.Privacy.PUBLIC,a));
        assertEquals("AGE_LIMIT_OR_UNKNOWN",PlaybackEligibility.rejection(StreamType.VIDEO_STREAM,18,StreamExtractor.Privacy.PUBLIC,ContentAvailability.AVAILABLE));
        assertEquals("AGE_LIMIT_OR_UNKNOWN",PlaybackEligibility.rejection(StreamType.VIDEO_STREAM,-1,StreamExtractor.Privacy.PUBLIC,ContentAvailability.UNKNOWN));
        assertEquals("NOT_VOD",PlaybackEligibility.rejection(StreamType.LIVE_STREAM,0,StreamExtractor.Privacy.PUBLIC,ContentAvailability.AVAILABLE));
        assertEquals("NOT_PUBLIC",PlaybackEligibility.rejection(StreamType.VIDEO_STREAM,0,null,ContentAvailability.AVAILABLE));
    }
}
