// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Operation-scoped counters. No URLs, video IDs, headers, query strings or exception messages. */
final class LabDiagnostics {
    final PlaybackTrace.Session playbackTrace;
    static final int MAX_REQUESTS = 20;
    static final long MAX_NANOS = TimeUnit.SECONDS.toNanos(45);
    private final long started;
    private final int maxRequests;
    private final java.util.function.BooleanSupplier cancelled;
    private javax.net.ssl.HttpsURLConnection connection;
    private int requests;
    private int lastStatus;
    private String stopped;
    LabDiagnostics(long started) { this(started, () -> false); }
    LabDiagnostics(long started, java.util.function.BooleanSupplier cancelled) {
        this(started,cancelled,MAX_REQUESTS);
    }
    LabDiagnostics(long started, java.util.function.BooleanSupplier cancelled, int maxRequests) {
        this(started, cancelled, maxRequests, null);
    }
    LabDiagnostics(long started, java.util.function.BooleanSupplier cancelled, int maxRequests,
                   PlaybackTrace.Session playbackTrace) {
        this.started = started; this.cancelled = cancelled; this.maxRequests = maxRequests;
        this.playbackTrace = playbackTrace;
    }

    synchronized void attach(javax.net.ssl.HttpsURLConnection current) throws IOException {
        if (halted()) throw new IOException("CANCELLED");
        connection = current;
    }

    synchronized void detach() { connection = null; }

    void yieldToForeground() {
        javax.net.ssl.HttpsURLConnection current;
        synchronized (this) {
            if (maxRequests == MAX_REQUESTS) return;
            stop("CANCELLED");
            current = connection;
        }
        if (current != null) current.disconnect();
    }

    synchronized void before(long now) throws IOException {
        if (cancelled.getAsBoolean()) stop("CANCELLED");
        if (stopped != null) throw new IOException(stopped);
        if (now - started >= MAX_NANOS) { stopped = "DEADLINE"; throw new IOException(stopped); }
        if (requests >= maxRequests) { stopped = "REQUEST_LIMIT"; throw new IOException(stopped); }
        requests++;
    }

    synchronized void response(int code) throws IOException {
        lastStatus = code;
        if (code == 401 || code == 403 || code == 429) {
            stopped = "HTTP_" + code;
            throw new IOException(stopped);
        }
        if (code >= 300 && code < 400) {
            stopped = "REDIRECT";
            throw new IOException(stopped);
        }
    }

    synchronized boolean halted() {
        if (cancelled.getAsBoolean()) stop("CANCELLED");
        return stopped != null;
    }

    synchronized void stop(String code) { if (stopped == null) stopped = code; }

    synchronized String failure(String fallback) {
        if (stopped != null) return stopped;
        if (lastStatus >= 400) return "HTTP_" + lastStatus;
        return fallback;
    }

    synchronized String report(long now) {
        return "Запросов: " + requests + " / " + maxRequests
            + "; HTTP: " + (lastStatus == 0 ? "—" : Integer.toString(lastStatus))
            + "; время: " + TimeUnit.NANOSECONDS.toMillis(Math.max(0, now - started)) + " мс"
            + "; остановка: " + (stopped == null ? "—" : stopped);
    }
}
