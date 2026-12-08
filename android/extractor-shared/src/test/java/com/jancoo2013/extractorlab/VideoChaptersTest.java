// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class VideoChaptersTest {
    @Test public void plainAlbumAndHourTimestamps() {
        var chapters = VideoChapters.parse("0:00 Intro\n05:03 First song\n1:02:03 - Finale\n", false, 4_000_000);
        assertEquals(List.of(new VideoChapters.Chapter(0, "Intro"),
            new VideoChapters.Chapter(303_000, "First song"), new VideoChapters.Chapter(3_723_000, "Finale")), chapters);
    }
    @Test public void htmlAnchorLabelsAndLineBreaks() {
        var chapters = VideoChapters.parse("<a href='https://youtu.be/test?t=0'>00:00</a> Intro<br/>"
            + "<a href='https://youtu.be/test?t=122'>02:02</a> Song &amp; chorus", true, 200_000);
        assertEquals(2, chapters.size());
        assertEquals("Song & chorus", chapters.get(1).title());
        assertEquals(122_000, chapters.get(1).startMs());
    }
    @Test public void boundedMalformedAndDuplicateTimestamps() {
        var chapters = VideoChapters.parse("3:00 Later\n0:00 Start\n0:00 Duplicate\n1:90 Bad\n"
            + "5:00 Outside\n1:00 https://example.org\n", false, 300_000);
        assertEquals(List.of(new VideoChapters.Chapter(0, "Start"), new VideoChapters.Chapter(180_000, "Later")), chapters);
        assertTrue(VideoChapters.parse("10:00 One reference", false, 900_000).isEmpty());
        assertTrue(VideoChapters.parse("0:00 Intro\n1:00 Song", false, -1).isEmpty());
        assertTrue(VideoChapters.parse("00:00 Start\n" + "1:00 Duplicate\n".repeat(201), false, 900_000).isEmpty());
        assertEquals(-1, VideoChapters.timestamp("1:60:00"));
        assertEquals(-1, VideoChapters.timestamp("1:90"));
    }
    @Test public void nativePreferredAndFallbackWhenInvalid() {
        var nativeChapters = List.of(new VideoChapters.Chapter(0, "Native"), new VideoChapters.Chapter(2000, "Next"));
        assertEquals(nativeChapters, VideoChapters.choose(nativeChapters, "0:00 Other\n0:03 Song", false, 5000));
        assertEquals(2, VideoChapters.choose(List.of(new VideoChapters.Chapter(-1, "Bad")),
            "0:00 Intro\n0:03 Song", false, 5000).size());
    }
    @Test public void navigationNeverWrapsOrLeavesVideo() {
        var chapters = List.of(new VideoChapters.Chapter(2000, "First"), new VideoChapters.Chapter(6000, "Second"),
            new VideoChapters.Chapter(9000, "Third"));
        assertEquals(-1, VideoChapters.currentIndex(chapters, 0));
        assertEquals(0, VideoChapters.currentIndex(chapters, 2000));
        assertEquals(1, VideoChapters.currentIndex(chapters, 8999));
        assertEquals(2, VideoChapters.currentIndex(chapters, 9000));
        assertEquals(2000, VideoChapters.adjacent(chapters, 0, true));
        assertEquals(6000, VideoChapters.adjacent(chapters, 2000, true));
        assertEquals(2000, VideoChapters.adjacent(chapters, 6000, false));
        assertEquals(-1, VideoChapters.adjacent(chapters, 9000, true));
        assertEquals(-1, VideoChapters.adjacent(chapters, 2000, false));
    }
    @Test public void numberedAndTrailingTimestamps() {
        var chapters = VideoChapters.parse("1. [00:00] Start\nSecond song — 03:15", false, 300_000);
        assertEquals(2, chapters.size());
        assertEquals("Second song", chapters.get(1).title());
    }
}
