// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.util.*;

/** Pure deterministic scheduling policy. SQLite ownership/claims live in SubscriptionDiscovery.kt. */
final class SubscriptionSchedule {
    static final long MINUTE = 60_000L, HOUR = 60 * MINUTE;
    static final int BATCH = 3, HOURLY = 48, CACHE_PER_CHANNEL = 8;
    static final long REQUEST_TIMEOUT = 6_000L, CYCLE_TIMEOUT = 12_000L;

    record State(String id, long attempt, long success, long due, int failures,
                 int quiet, long turns, long latency) {
        static State fresh(String id) { return new State(id, -1, -1, 0, 0, 0, 0, 0); }
        boolean eligible(long now, boolean manual) {
            // Clock rollback allows a retry but never bypasses the global budget.
            if (attempt < 0) return true;
            if (now < attempt) return true;
            return failures > 0 ? now >= due : manual ? now - attempt >= 30_000 : now >= due;
        }
        State claim(long now) {
            // Persist a provisional failure before I/O: process death/cancellation cannot hot-loop.
            return new State(id, now, success, now + backoff(failures + 1),
                Math.min(8, failures + 1), quiet, turns + 1, latency);
        }
        State complete(long now, boolean ok, boolean fresh, long elapsed, double preference) {
            if (!ok) return new State(id, attempt, success, now + backoff(failures),
                failures, quiet, turns, elapsed);
            int nextQuiet = fresh ? 0 : Math.min(4, quiet + 1);
            long interval = Math.min(24 * HOUR, (2 * HOUR) * (1L << nextQuiet));
            if (preference >= .5) interval = Math.max(HOUR, interval / 2);
            if (elapsed >= 3_000) interval = Math.min(24 * HOUR, interval * 2);
            return new State(id, attempt, now, now + interval, 0, nextQuiet, turns, elapsed);
        }
    }
    record Window(long start, int used) {
        Window current(long now) {
            // On clock rollback retain usage until time catches up (no reset loophole).
            return now >= start && now - start >= HOUR ? new Window(now, 0) : this;
        }
        Window consume(long now) { Window w = current(now); return new Window(w.start, w.used + 1); }
        int remaining(long now) { return Math.max(0, HOURLY - current(now).used); }
    }
    static long backoff(int failures) {
        return Math.min(6 * HOUR, 5 * MINUTE * (1L << Math.max(0, Math.min(7, failures - 1))));
    }
    static List<State> plan(Collection<State> states, Map<String, Double> preferences,
                            long now, boolean manual, int budget) {
        List<State> eligible = new ArrayList<>();
        for (State s : states) if (s.eligible(now, manual)) eligible.add(s);
        // Persistent least-served rounds guarantee priority cannot starve an eligible channel.
        eligible.sort(Comparator.comparingLong(State::turns)
            .thenComparing(Comparator.<State>comparingDouble(s -> priority(s, preferences, now)).reversed())
            .thenComparingLong(State::success).thenComparing(State::id));
        return List.copyOf(eligible.subList(0, Math.min(eligible.size(), Math.max(0, Math.min(BATCH, budget)))));
    }
    private static double priority(State s, Map<String, Double> preferences, long now) {
        double age = s.success < 0 ? 24 : Math.max(0, Math.min(24, (now - s.success) / (double) HOUR));
        return 4 * Math.max(0, Math.min(1, preferences.getOrDefault(s.id, 0.0)))
            + age / 24 + 1.0 / (1 + s.quiet);
    }
}
