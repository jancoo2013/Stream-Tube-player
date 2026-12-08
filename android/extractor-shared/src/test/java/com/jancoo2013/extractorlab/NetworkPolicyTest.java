// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;
import org.junit.Test;
import static org.junit.Assert.*;
public class NetworkPolicyTest {
    @Test public void canonicalChannelsAndArt() {
        String id = "UCabcdefghijklmnopqrstuv";
        assertEquals(id, NetworkPolicy.channelId("https://www.youtube.com/channel/" + id));
        assertNull(NetworkPolicy.channelId("https://www.youtube.com/@Uploader"));
        assertNull(NetworkPolicy.channelId("https://www.youtube.com/channel/" + id + "?x=1"));
        assertNull(NetworkPolicy.channelId("https://www.youtube.com.evil.org/channel/" + id));
        assertTrue(NetworkPolicy.thumbnailUrl("https://yt3.ggpht.com/avatar"));
        assertFalse(NetworkPolicy.thumbnailUrl("https://evil.ggpht.com/avatar"));
    }
    @Test public void captionHostsAndPaths() {
        assertTrue(NetworkPolicy.captionUrl("https://www.youtube.com/api/timedtext?v=abcdefghijk"));
        assertFalse(NetworkPolicy.captionUrl("https://www.youtube.com/other"));
        assertFalse(NetworkPolicy.captionUrl("https://youtube.com.evil.org/api/timedtext"));
        assertFalse(NetworkPolicy.captionUrl("http://www.youtube.com/api/timedtext"));
        assertFalse(NetworkPolicy.captionUrl("https://a@www.youtube.com/api/timedtext"));
        assertFalse(NetworkPolicy.captionUrl(null));
    }
    @Test public void thumbnailHosts() {
        assertTrue(NetworkPolicy.thumbnailUrl("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"));
        assertFalse(NetworkPolicy.thumbnailUrl("https://ytimg.com.evil.org/x"));
        assertFalse(NetworkPolicy.thumbnailUrl("http://i.ytimg.com/x"));
        assertFalse(NetworkPolicy.thumbnailUrl("https://user@i.ytimg.com/x"));
        assertFalse(NetworkPolicy.thumbnailUrl(null));
    }
    @Test public void idsAndHosts() {
        assertEquals("M4gD1WSo5mA",NetworkPolicy.videoId("https://www.youtube.com/watch?v=M4gD1WSo5mA"));
        assertNull(NetworkPolicy.videoId("https://www.youtube.com/watch?v=M4gD1WSo5mA&v=abcdefghijk"));
        assertNull(NetworkPolicy.videoId("https://www.youtube.com.evil.org/watch?v=M4gD1WSo5mA"));
        assertTrue(NetworkPolicy.extractionUrl("https://youtubei.googleapis.com/youtubei/v1/search"));
        assertFalse(NetworkPolicy.extractionUrl("http://www.youtube.com"));
        assertFalse(NetworkPolicy.extractionUrl("https://user@www.youtube.com"));
        assertFalse(NetworkPolicy.extractionUrl("https://www.youtube.com:8443"));
        assertTrue(NetworkPolicy.mediaUrl("https://r1.googlevideo.com/videoplayback?x=abc"));
        assertFalse(NetworkPolicy.mediaUrl("https://googlevideo.com.evil.org/videoplayback"));
        assertFalse(NetworkPolicy.mediaUrl("https://www.youtube.com/watch?v=M4gD1WSo5mA"));
    }
}
