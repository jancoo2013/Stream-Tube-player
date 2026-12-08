// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import android.os.SystemClock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

final class PlaybackTrace {
    static final PlaybackTrace LOCAL = new PlaybackTrace(SystemClock::elapsedRealtime, 3, 1536);
    private static final long PLAYBACK_WINDOW_MS = 120_000;
    private static final int MAX_SESSION_REPORT_CHARS = 100_000;

    // The recorder accepts only fixed event names and numeric measurements.
    enum Event {
        VIDEO_OPENED, AUTO_ADVANCE, RESUME_LOOKUP_START, RESUME_LOOKUP_END, PLAY_REQUESTED,
        EXTRACTION_QUEUED, EXTRACTION_STARTED,
        EXTRACTION_FINISHED("success"), EXTRACTOR_PHASES_UNAVAILABLE,
        EXTRACTOR_HTTP_START("request"), EXTRACTOR_HTTP_HEADERS("request status"),
        EXTRACTOR_FIRST_PAYLOAD("request bytes"), EXTRACTOR_HTTP_END("request"),
        EXTRACTOR_HTTP_ERROR("request timeout phase"),
        MEDIA_CALL_START("request source kind"), MEDIA_DNS_START("request"), MEDIA_DNS_END("request"),
        MEDIA_CONNECT_START("request attempt"), MEDIA_CONNECT_END("request"),
        MEDIA_TLS_START("request"), MEDIA_TLS_END("request"), MEDIA_CONNECTION_ACQUIRED("request"),
        MEDIA_HTTP_START("request exchange"), MEDIA_HTTP_HEADERS("request status"),
        MEDIA_CONNECT_ERROR("request timeout"), MEDIA_EXCHANGE_ERROR("request timeout phase"), MEDIA_CALL_ERROR("request timeout phase"),
        MEDIA_CALL_END("request"), MEDIA_FIRST_PAYLOAD("source kind bytes"),
        SOURCE_CREATION_START("source reason"), SOURCE_CREATED("source"),
        STREAM_SELECTED("source type height metadata_bps initial_estimate_bps"),
        PREPARE_START("source"), PREPARE_RETURN("source"),
        DASH_RANGE("source load range height"), LOAD_START("source load kind type reason retry_count"),
        LOAD_COMPLETE("source load bytes duration_ms"), LOAD_CANCELLED("source load"),
        LOAD_ERROR("source load timeout cancelled"),
        LOAD_RETRY_POLICY("source count delay_ms"), PLAYER_ERROR("code"),
        PLAYER_STATE("state buffer_ms"), PLAY_WHEN_READY("enabled reason"),
        SUPPRESSION("reason"), PLAYING("enabled"), RESUMED_AFTER_BUFFERING,
        FIRST_VIDEO_FRAME("source"), AUDIO_POSITION_ADVANCING("source"),
        VIDEO_TRACK_SELECTED("source height format_bps reason"), VIDEO_FORMAT("source height format_bps"), AUDIO_FORMAT("source format_bps"),
        BUFFER("buffer_ms payload_bps"), BANDWIDTH_ESTIMATE("bps bytes"),
        QUALITY_WINDOW("payload_bps buffer_growth_ms buffering_ms"),
        ADAPTIVE_LIMIT("payload_bps buffer_ms buffering"),
        PROGRESSIVE_SWITCH("from_height to_height payload_bps buffer_ms buffering_ms cap estimate_bps upgrade_bps speed_x1000"),
        WATCHDOG_ARMED("delay_ms buffer_ms"), WATCHDOG_CANCELLED,
        WATCHDOG_CHECK("advanced buffer_ms"), WATCHDOG_TRIGGERED,
        REFRESH_START("reason"), REFRESH_RETRY("delay_ms"), REFRESH_RESULT("success"),
        CAPTURE_WINDOW_COMPLETE, PLAYER_CLOSED;

        private final String fields;
        Event() { this(""); }
        Event(String fields) { this.fields = fields; }
    }

    private record Entry(long elapsed, Event event, long[] values) {}

    private final LongSupplier clock;
    private final int sessionLimit;
    private final int eventLimit;
    private final ArrayDeque<Session> sessions = new ArrayDeque<>();
    private volatile boolean enabled;
    private Session newest;
    private int nextSession;

    PlaybackTrace(LongSupplier clock, int sessionLimit, int eventLimit) {
        this.clock = clock;
        this.sessionLimit = sessionLimit;
        this.eventLimit = eventLimit;
    }

    boolean enabled() { return enabled; }

    synchronized void setEnabled(boolean value) {
        enabled = value;
        if (!value && newest != null) newest.stop();
    }

    synchronized Session begin(Event origin) {
        if (!enabled) return null;
        if (newest != null) newest.stop();
        newest = new Session(++nextSession);
        newest.add(origin);
        if (sessions.size() == sessionLimit) sessions.removeFirst();
        sessions.addLast(newest);
        return newest;
    }

    synchronized void clear() {
        if (newest != null) newest.stop();
        newest = null;
        sessions.clear();
    }

    boolean copyTo(Consumer<String> clipboard) {
        List<Session> snapshot;
        synchronized (this) { snapshot = new ArrayList<>(sessions); }
        if (snapshot.isEmpty()) return false;
        StringBuilder text = new StringBuilder("Stream Tube PLAY-04C | elapsed monotonic ms\n");
        text.append("Load events and first video frame use Media3 timestamps. Other events use callback or observation time. ")
            .append("BANDWIDTH_ESTIMATE and initial_estimate_bps are estimates. ")
            .append("AUDIO_POSITION_ADVANCING observes advancement in the audio sink. -1 = unavailable.\n");
        for (Session session : snapshot) session.appendReport(text);
        clipboard.accept(text.toString());
        return true;
    }

    final class Session {
        private final int number;
        private final long openedAt = clock.getAsLong();
        private final ReentrantLock lock = new ReentrantLock();
        private final List<Entry> entries = new ArrayList<>();
        private final AtomicInteger request = new AtomicInteger();
        private final AtomicInteger dropped = new AtomicInteger();
        private volatile boolean stopped;
        private volatile long playbackAt = -1;
        private boolean windowComplete;

        private Session(int number) { this.number = number; }

        boolean recording() { return enabled && !stopped; }
        int requestId() { return request.incrementAndGet(); }
        void stop() { stopped = true; }
        void close() {
            add(Event.PLAYER_CLOSED);
            stop();
        }

        // Playback start is published even if a producer currently owns the event buffer.
        void playing() {
            if (!recording()) return;
            long at = clock.getAsLong();
            if (playbackAt < 0) playbackAt = at;
            addAt(at, Event.PLAYING, 1);
        }

        void add(Event event, long... values) {
            if (recording()) addAt(clock.getAsLong(), event, values);
        }

        void addAt(long at, Event event, long... values) {
            if (!recording() || at < openedAt) return;
            if (!lock.tryLock()) {
                dropped.incrementAndGet();
                return;
            }
            try {
                if (!recording()) return;
                long beganPlayback = playbackAt;
                if (beganPlayback >= 0 && at - beganPlayback >= PLAYBACK_WINDOW_MS) {
                    if (entries.size() < eventLimit) {
                        entries.add(new Entry(beganPlayback + PLAYBACK_WINDOW_MS - openedAt,
                            Event.CAPTURE_WINDOW_COMPLETE, new long[0]));
                    }
                    windowComplete = true;
                    stopped = true;
                } else if (entries.size() < eventLimit) {
                    entries.add(new Entry(at - openedAt, event, values));
                } else {
                    dropped.incrementAndGet();
                }
            } finally {
                lock.unlock();
            }
        }

        private void appendReport(StringBuilder text) {
            List<Entry> snapshot;
            boolean complete;
            lock.lock();
            try {
                snapshot = new ArrayList<>(entries);
                complete = windowComplete;
            } finally {
                lock.unlock();
            }
            snapshot.sort(java.util.Comparator.comparingLong(Entry::elapsed));
            text.append("\nSession ").append(number).append(" | dropped=").append(dropped.get())
                .append(" | window_complete=").append(complete).append('\n');
            int reportStart = text.length();
            for (Entry entry : snapshot) {
                if (text.length() - reportStart >= MAX_SESSION_REPORT_CHARS) {
                    text.append("Remaining events omitted from clipboard report.\n");
                    break;
                }
                text.append('+').append(entry.elapsed).append(" ms ").append(entry.event);
                String[] names = entry.event.fields.split(" ");
                for (int i = 0; i < entry.values.length; i++) {
                    text.append(' ').append(names[i]).append('=').append(entry.values[i]);
                }
                text.append('\n');
            }
        }
    }
}
