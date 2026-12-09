package com.jancoo2013.extractorlab;

import java.util.Map;
import java.util.TreeMap;

/** One intentional session. Split intervals at every transport discontinuity. */
final class ViewingMeter {
    long active, media, unique, background, foregroundActive, foregroundUnique, lastClock, lastPosition;
    int seeks, skips, pauses;
    boolean running, inBackground, ended;
    float speed = 1;
    private final Coverage coverage = new Coverage();
    private final Coverage foregroundCoverage = new Coverage();

    void sample(long clock, long position) {
        long elapsed = Math.max(0, clock - lastClock);
        long advance = Math.max(0, position - lastPosition);
        long expected = Math.round(elapsed * (double) speed);
        // Transport callbacks normally re-anchor first. Discard a large unexplained jump
        // if a sample observes the new position before that callback is delivered.
        if (running && advance > 0 && elapsed > 0 && advance - expected <= 500) {
            long content = Math.min(advance, expected);
            long wall = Math.min(elapsed, Math.round(content / (double) speed));
            media += content;
            active += wall;
            if (inBackground) {
                background += wall;
            } else {
                foregroundActive += wall;
                foregroundUnique = foregroundCoverage.add(lastPosition, lastPosition + content);
            }
            unique = coverage.add(lastPosition, lastPosition + content);
        }
        anchor(clock, position);
    }
    void anchor(long clock, long position) {
        lastClock = clock;
        lastPosition = Math.max(0, position);
    }
    private static final class Coverage {
        private final TreeMap<Long, Long> intervals = new TreeMap<>();
        private long unique;

        long add(long start, long end) {
            if (end <= start) return unique;
            Map.Entry<Long, Long> prior = intervals.floorEntry(start);
            if (prior != null && prior.getValue() >= start) start = prior.getKey();
            Map.Entry<Long, Long> next;
            while ((next = intervals.ceilingEntry(start)) != null && next.getKey() <= end) {
                end = Math.max(end, next.getValue());
                unique -= next.getValue() - next.getKey();
                intervals.remove(next.getKey());
            }
            // Pathological scrubbing can undercount subsequent disjoint fragments.
            if (intervals.size() < 256) {
                intervals.put(start, end);
                unique += end - start;
            }
            return unique;
        }
    }
}
