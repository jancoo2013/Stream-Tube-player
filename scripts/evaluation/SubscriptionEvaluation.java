// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.util.*;
import com.jancoo2013.extractorlab.SubscriptionSchedule.State;
import com.jancoo2013.extractorlab.SubscriptionSchedule.Window;

/** Runs the production policy, without Android, network or a test framework dependency. */
public final class SubscriptionEvaluation {
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static Map<String, State> library(int size) {
        Map<String, State> result = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            String id = String.format(Locale.ROOT, "UC%022d", i);
            result.put(id, State.fresh(id));
        }
        return result;
    }
    private static void test() {
        for (int size : new int[]{10, 50, 100, 500}) {
            Map<String, State> states = library(size);
            String hot = states.keySet().iterator().next();
            Map<String, Double> preference = Map.of(hot, 1.0);
            Set<String> firstRound = new HashSet<>();
            for (int i = 0; i < size; i++) {
                long now = 1_000_000L + i * 31_000L;
                State selected = SubscriptionSchedule.plan(states.values(), preference, now, true, 1).get(0);
                check(firstRound.add(selected.id()), "starvation/repeated channel before complete round: " + size);
                State finished = selected.claim(now).complete(now, true, true, 100, selected.id().equals(hot) ? 1 : 0);
                states.put(selected.id(), finished);
                // Snapshot/reconstruct the exact persisted state after every request.
                states.replaceAll((id, s) -> new State(id, s.attempt(), s.success(), s.due(), s.failures(), s.quiet(), s.turns(), s.latency()));
            }
            check(firstRound.size() == size, "coverage");
            check(SubscriptionSchedule.plan(states.values(), preference, 100_000_000L, true, 500).size() <= 3, "batch bound");
        }
        long now = 10_000_000;
        State fresh = State.fresh("a");
        State claimed = fresh.claim(now);
        check(!claimed.eligible(now + 30_000, true), "cancel/crash cooldown");
        State success = claimed.complete(now, true, true, 100, 0);
        check(!success.eligible(now + 29_999, true), "manual debounce");
        check(success.eligible(now + 30_000, true), "manual meaningful refresh");
        check(!success.eligible(now + 30_000, false), "automatic cooldown");
        check(success.eligible(success.due(), false), "automatic due");
        State empty = claimed.complete(now, true, false, 100, 0);
        check(empty.due() > success.due(), "inactive channel interval");
        State engaged = claimed.complete(now, true, true, 100, 1);
        check(engaged.due() < success.due(), "engagement interval");
        State slow = claimed.complete(now, true, true, 4_000, 0);
        check(slow.due() > success.due(), "slow network adaptation");
        State failure = claimed.complete(now, false, false, 6_000, 0);
        check(!failure.eligible(now + 299_999, true), "manual respects backoff");
        check(failure.eligible(now + 300_000, false), "failure recovery");
        State twice = failure.claim(now + 300_000).complete(now + 300_000, false, false, 6_000, 0);
        check(twice.due() - twice.attempt() == 600_000, "exponential backoff");
        check(twice.claim(twice.due()).complete(twice.due(), true, false, 100, 0).failures() == 0, "backoff resets");
        check(SubscriptionSchedule.backoff(99) <= 6 * SubscriptionSchedule.HOUR, "backoff bounded");
        Window window = new Window(now, 0);
        for (int i = 0; i < 48; i++) window = window.consume(now);
        check(window.remaining(now) == 0, "hourly bound");
        check(window.remaining(now - 1_000) == 0, "clock rollback must not reset budget");
        check(window.remaining(now + SubscriptionSchedule.HOUR) == 48, "hourly recovery");
        Map<String, State> states = library(10);
        List<State> list = new ArrayList<>(states.values());
        String hot = list.get(9).id();
        check(SubscriptionSchedule.plan(states.values(), Map.of(hot, 1.0), now, true, 3).get(0).id().equals(hot), "preference tie-break");
        states.remove(hot);
        check(SubscriptionSchedule.plan(states.values(), Map.of(), now, true, 3).stream().noneMatch(s -> s.id().equals(hot)), "unsubscribe");
        check(SubscriptionSchedule.plan(states.values(), Map.of(), now, true, 0).isEmpty(), "offline/no budget");
        System.out.println("Production scheduler assertions passed: " + checks);
    }
    private static void benchmark(int size, boolean adaptive) {
        Map<String, State> states = library(size);
        List<String> ids = new ArrayList<>(states.keySet());
        Set<String> channels = new HashSet<>(), videos = new HashSet<>();
        Window window = new Window(0, 0);
        // Baseline sources() with subscription-only evidence and no selected languages:
        // first sorted channel, public overview, next three sorted channels; claim order is LRU.
        List<String> baselineSources = List.of(ids.get(0), "public", ids.get(1), ids.get(2), ids.get(3));
        Map<String, Long> baselineAttempts = new HashMap<>();
        int operations = 0, allOperations = 0;
        for (int cycle = 0; cycle < 600; cycle++) {
            long now = cycle * 150_000L;
            List<String> selected;
            if (adaptive) {
                int budget = Math.min(1, window.remaining(now));
                selected = SubscriptionSchedule.plan(states.values(), Map.of(), now, true, budget).stream().map(State::id).toList();
            } else {
                selected = baselineSources.stream()
                    .filter(id -> !baselineAttempts.containsKey(id) || now - baselineAttempts.get(id) >= 10_000)
                    .sorted(Comparator.comparingLong(id -> baselineAttempts.getOrDefault(id, Long.MIN_VALUE)))
                    .limit(3).toList();
            }
            for (String id : selected) {
                allOperations++;
                if (id.equals("public")) { baselineAttempts.put(id, now); continue; }
                operations++;
                channels.add(id);
                for (int n = 0; n < 8; n++) videos.add(id + ":" + n);
                if (adaptive) {
                    window = window.consume(now);
                    State s = states.get(id).claim(now).complete(now, true, states.get(id).success() < 0, 100, 0);
                    states.put(id, s);
                } else baselineAttempts.put(id, now);
            }
        }
        // Latency here is the deterministic fixture cost (100 ms/operation), not a YouTube measurement.
        System.out.printf(Locale.ROOT, "%s,%d,%d,%d,%.2f,%d,%d,%d,%.2f%n",
            adaptive ? "adaptive" : "vc27-model", size, channels.size(), videos.size(),
            channels.size() * 100.0 / size, operations, allOperations,
            operations * 100L, channels.size() == 0 ? 0 : videos.size() / (double) channels.size());
        if (adaptive) check(channels.size() == size, "benchmark full coverage");
    }
    public static void main(String[] args) {
        test();
        System.out.println("engine,subscriptions,unique_channels,unique_videos,coverage_pct,channel_operations,planned_operations,fixture_channel_latency_ms,videos_per_channel");
        for (int size : new int[]{10,50,100,500}) { benchmark(size, false); benchmark(size, true); }
    }
}
