// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.Test;
import static com.jancoo2013.extractorlab.PlaybackTrace.Event.*;
import static org.junit.Assert.*;

public class PlaybackTraceTest {
    private final AtomicLong clock = new AtomicLong(8_000);
    private final PlaybackTrace trace = new PlaybackTrace(clock::get, 2, 6);

    @Test public void reportUsesMonotonicOriginAndOrdersDelayedCallbacks() {
        trace.setEnabled(true);
        var session = trace.begin(VIDEO_OPENED);
        clock.set(8_130);
        session.add(EXTRACTION_STARTED);
        session.addAt(8_020, RESUME_LOOKUP_START);
        clock.set(28_250);
        session.add(EXTRACTION_FINISHED, 1);
        assertTrue(report().endsWith("+0 ms VIDEO_OPENED\n+20 ms RESUME_LOOKUP_START\n"
            + "+130 ms EXTRACTION_STARTED\n+20250 ms EXTRACTION_FINISHED success=1\n"));
    }

    @Test public void windowStartsAtPlaybackAndStopsAt120Seconds() {
        trace.setEnabled(true);
        var session = trace.begin(VIDEO_OPENED);
        clock.addAndGet(25_000);
        session.playing();
        clock.addAndGet(119_999);
        session.add(BUFFER, 42);
        clock.incrementAndGet();
        session.add(BUFFER, 43);
        assertFalse(session.recording());
        assertTrue(report().contains("window_complete=true"));
        assertTrue(report().contains("+144999 ms BUFFER buffer_ms=42\n+145000 ms CAPTURE_WINDOW_COMPLETE"));
        assertFalse(report().contains("buffer_ms=43"));
    }

    @Test public void storageBoundsEventsAndSessionsAndRejectsOldProducers() {
        trace.setEnabled(true);
        var first = trace.begin(VIDEO_OPENED);
        var second = trace.begin(VIDEO_OPENED);
        var third = trace.begin(VIDEO_OPENED);
        first.add(BUFFER, 9001);
        second.add(BUFFER, 9002);
        for (int i = 0; i < 8; i++) third.add(BUFFER, i);
        String report = report();
        assertFalse(report.contains("Session 1"));
        assertTrue(report.contains("Session 2"));
        assertTrue(report.contains("Session 3 | dropped=3"));
        assertTrue(report.contains("buffer_ms=4"));
        assertFalse(report.contains("buffer_ms=5"));
        assertFalse(report.contains("9001"));
        assertFalse(report.contains("9002"));
    }

    @Test public void disabledAndClearedSessionsRejectLateEvents() {
        assertFalse(trace.enabled());
        assertNull(trace.begin(VIDEO_OPENED));
        assertFalse(trace.copyTo(ignored -> fail("Empty report should not be copied")));
        trace.setEnabled(true);
        var first = trace.begin(VIDEO_OPENED);
        first.close();
        assertTrue(report().contains("PLAYER_CLOSED"));
        var second = trace.begin(VIDEO_OPENED);
        trace.setEnabled(false);
        second.add(WATCHDOG_TRIGGERED);
        assertFalse(report().contains("WATCHDOG_TRIGGERED"));
        trace.setEnabled(true);
        second.add(WATCHDOG_TRIGGERED);
        assertFalse(report().contains("WATCHDOG_TRIGGERED"));
        trace.clear();
        assertFalse(trace.copyTo(ignored -> fail("Cleared report should not be copied")));
        assertNotNull(trace.begin(VIDEO_OPENED));
    }

    @Test public void transportCallbacksKeepTimingAndExcludeSensitiveInputs() throws Exception {
        trace.setEnabled(true);
        var session = trace.begin(VIDEO_OPENED);
        var call = new OkHttpClient().newCall(new Request.Builder()
            .url("https://private.example/video/video_history_id?token=secret_token")
            .header("Cookie", "account=secret_cookie").header("Authorization", "Bearer secret_auth").build());
        var events = new MediaRequestTrace(session, 1, 0);
        events.callStart(call);
        clock.addAndGet(3);
        events.dnsStart(call, "private.example");
        clock.addAndGet(7);
        events.dnsEnd(call, "private.example", List.of(InetAddress.getByAddress(new byte[] { (byte) 192, 0, 2, 1 })));
        events.requestHeadersStart(call);
        clock.addAndGet(10_000);
        events.callFailed(call, new SocketTimeoutException("private.example/192.0.2.1 account=secret_cookie"));
        String report = report();
        assertTrue(report.contains("+3 ms MEDIA_DNS_START request=1"));
        assertTrue(report.contains("+10010 ms MEDIA_CALL_ERROR request=1 timeout=1 phase=4"));
        for (String secret : List.of("https://", "private.example", "192.0.2.1", "secret_token",
                "secret_cookie", "secret_auth", "video_history_id")) {
            assertFalse(secret, report.contains(secret));
        }
    }

    private String report() {
        var output = new AtomicReference<String>();
        assertTrue(trace.copyTo(output::set));
        return output.get();
    }
}
