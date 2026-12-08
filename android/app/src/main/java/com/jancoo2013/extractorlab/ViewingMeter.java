package com.jancoo2013.extractorlab;

import java.util.Map;
import java.util.TreeMap;

/** One intentional session. Split intervals at every transport discontinuity. */
final class ViewingMeter {
    long active, media, unique, background, lastClock, lastPosition;
    int seeks, skips, pauses;
    boolean running, inBackground, ended;
    float speed = 1;
    private final TreeMap<Long,Long> coverage = new TreeMap<>();

    void sample(long clock, long position) {
        long elapsed = Math.max(0, clock - lastClock);
        long advance = Math.max(0, position - lastPosition);
        if (running && advance > 0 && elapsed > 0) {
            long content = Math.min(advance, Math.round(elapsed * (double) speed));
            long wall = Math.min(elapsed, Math.round(content / (double) speed));
            media += content;
            active += wall;
            if (inBackground) background += wall;
            cover(lastPosition, lastPosition + content);
        }
        anchor(clock, position);
    }
    void anchor(long clock, long position) {
        lastClock = clock;
        lastPosition = Math.max(0, position);
    }
    private void cover(long start,long end) {
        if (end <= start) return;
        Map.Entry<Long,Long> prior = coverage.floorEntry(start);
        if (prior != null && prior.getValue() >= start) start = prior.getKey();
        Map.Entry<Long,Long> next;
        while ((next = coverage.ceilingEntry(start)) != null && next.getKey() <= end) {
            end = Math.max(end,next.getValue());
            unique -= next.getValue() - next.getKey();
            coverage.remove(next.getKey());
        }
        // Pathological scrubbing can undercount subsequent disjoint fragments.
        if (coverage.size() < 256) { coverage.put(start,end); unique += end-start; }
    }
}
