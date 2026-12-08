// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.util.regex.Pattern;

/** Untouched bounded plain-text fields from one successful video inspection.
 * Not proof of video content or of upstream extractor completeness. */
final class Rec06FullMetadata {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private final String videoId;
    private final String title;
    private final String description;

    private Rec06FullMetadata(String videoId, String title, String description) {
        this.videoId = videoId;
        this.title = title;
        this.description = description;
    }

    static Rec06FullMetadata capture(String requestedId, String returnedId,
                                     String title, String description, boolean plainText) {
        if (!plainText || requestedId == null || !ID.matcher(requestedId).matches()
            || !requestedId.equals(returnedId)
            || title == null || title.isBlank() || title.length() > 240
            || description == null || description.isBlank() || description.length() > 10_000) {
            return null;
        }
        // No substring, tag concatenation, normalization or HTML conversion here.
        return new Rec06FullMetadata(requestedId, title, description);
    }

    String videoId() { return videoId; }
    String title() { return title; }
    String description() { return description; }
}
