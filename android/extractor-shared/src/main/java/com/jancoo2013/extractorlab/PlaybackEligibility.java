// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.schabi.newpipe.extractor.stream.ContentAvailability;
import org.schabi.newpipe.extractor.stream.StreamExtractor;
import org.schabi.newpipe.extractor.stream.StreamType;

final class PlaybackEligibility {
    static final String RECORDED_CC_TEST_ID = "M4gD1WSo5mA";
    private PlaybackEligibility() {}

    // License metadata does not determine ordinary public playback eligibility.
    static String rejection(StreamType type, int age, StreamExtractor.Privacy privacy,
                            ContentAvailability availability) {
        if (type != StreamType.VIDEO_STREAM) return "NOT_VOD";
        if (age != 0) return "AGE_LIMIT_OR_UNKNOWN";
        if (privacy != StreamExtractor.Privacy.PUBLIC) return "NOT_PUBLIC";
        // Upstream documents UNKNOWN as distinct from restricted availability.
        // Keep all actual access checks; never treat
        // membership, paid, upcoming or null as eligible.
        if (availability != ContentAvailability.AVAILABLE && availability != ContentAvailability.UNKNOWN)
            return "AVAILABILITY_" + availability;
        return null;
    }
}
