package com.jancoo2013.extractorlab;

import org.junit.Test;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.Assert.*;

public class WeightedTopicDiversityTest {
    private static Map<String, Double> weights() {
        Map<String, Double> weights = new LinkedHashMap<>();
        weights.put("zero", 0.0);
        weights.put("strong", 95.0);
        weights.put("medium", 40.0);
        for (int i = 0; i < 28; i++) weights.put("weak" + i, 5.0 + 5.0 * (i % 3));
        return weights;
    }

    @Test public void weightedTurnsCoverAllThirtyTopicsAcrossSuccessivePortions() {
        var scheduler = new RecommendationModel.TopicSchedule(weights(), 42);
        double totalRate = weights().values().stream().mapToDouble(Double::doubleValue).sum();
        // Rolls through successive portions of the same ranked sequence.
        var counts = new HashMap<String, Integer>();
        var last = new HashMap<String, Integer>();
        for (int i = 0; i < 6000; i++) {
            String next = scheduler.next(weights().keySet());
            assertNotNull(next);
            int gap = i - last.getOrDefault(next, -1);
            double share = weights().get(next) / totalRate;
            assertTrue("Unexpected starvation for " + next + ": " + gap, gap * share < 8);
            last.put(next, i);
            counts.merge(next, 1, Integer::sum);
            scheduler.advance(next);
        }
        assertEquals(30, counts.size());
        assertFalse(counts.containsKey("zero"));
        assertTrue(counts.get("strong") > counts.get("medium"));
        assertTrue(counts.get("medium") > counts.get("weak2"));
        assertTrue(counts.get("weak2") > counts.get("weak0"));
        counts.forEach((id, count) ->
                assertEquals(6000 * weights().get(id) / totalRate, count, Math.max(30, 1200 * weights().get(id) / totalRate)));
    }

    @Test public void proportionsHoldAcrossVariablePagesWithRetainedContext() {
        Map<String, Double> weights = Map.of("science", 30.0, "history", 40.0, "cooking", 15.0);
        var history = new ArrayList<String>();
        var counts = new HashMap<String, Integer>();
        var pageCounts = new HashSet<Integer>();
        for (int page = 0; page < 1000; page++) {
            var schedule = new RecommendationModel.TopicSchedule(weights, 44L + page);
            history.subList(Math.max(0, history.size() - 256), history.size()).forEach(schedule::advance);
            int cooking = 0;
            for (int slot = 0; slot < 10; slot++) {
                String next = schedule.next(weights.keySet());
                schedule.advance(next);
                history.add(next);
                counts.merge(next, 1, Integer::sum);
                if (next.equals("cooking")) cooking++;
            }
            pageCounts.add(cooking);
        }
        weights.forEach((topic, weight) -> assertEquals(weight / 85.0, counts.get(topic) / 10000.0, 0.025));
        assertTrue(pageCounts.contains(0));
        assertTrue(pageCounts.size() >= 5);
    }

    @Test public void irrelevantOrExhaustedBucketsAreSkipped() {
        var scheduler = new RecommendationModel.TopicSchedule(weights(), 42);
        assertEquals("weak0", scheduler.next(List.of("weak0", "zero")));
        scheduler.advance("weak0");
        assertNull(scheduler.next(List.of("zero")));
        assertEquals("weak1", scheduler.next(List.of("weak1", "zero")));
    }

    @Test public void rankingInterleavesEvenWhenOneTopicHasMuchHigherVideoScores() {
        var topics = new HashMap<String, String>();
        var bonuses = new HashMap<String, Double>();
        var pool = new ArrayList<RecommendationModel.Candidate>();
        for (String topic : weights().keySet()) {
            if (topic.equals("zero")) continue; // The production topic gate removes these before ranking.
            for (int n = 0; n < 14; n++) {
                String id = topic + "-" + n;
                topics.put(id, topic);
                bonuses.put(id, topic.equals("strong") ? 1.6 : -1.6);
                pool.add(candidate(id));
            }
        }
        var mixed = RecommendationModel.select(pool, new RecommendationModel.Profile(List.of(), 0), null, true,
                Set.of(), Set.of(), 0, 0, 60, Map.of(), Map.of(), bonuses, topics,
                new RecommendationModel.TopicSchedule(weights(), 42)).rows();
        assertEquals(60, mixed.size());
        assertTrue(mixed.stream().map(row -> topics.get(row.candidate().item().id())).distinct().count() >= 15);
        assertEquals(60, mixed.stream().map(row -> row.candidate().item().id()).distinct().count());
    }

    @Test public void channelDiversityPersistsAcrossPageBoundaries() {
        var byChannel = List.of(
                new RecommendationModel.Candidate(
                    RecommendationModel.item("a", "popular", "first science result", "", "", 100, 0), false, false, false),
                new RecommendationModel.Candidate(
                    RecommendationModel.item("b", "alternative", "second history result", "", "", 100, 0), false, false, false));
        var profile = new RecommendationModel.Profile(List.of(), 0);
        var prefix = new RecommendationModel.HomeRankContext(List.of("popular", "popular"), 2, 0);
        var withoutPrefix = RecommendationModel.select(byChannel, profile, null, true, Set.of(), Set.of(),
                0, 0, 1, Map.of(), Map.of(), Map.of(), Map.of(),
                new RecommendationModel.TopicSchedule(Map.of(), 42), Set.of()).rows();
        var withPrefix = RecommendationModel.select(byChannel, profile, null, true, Set.of(), Set.of(),
                0, 0, 1, Map.of(), Map.of(), Map.of(), Map.of(),
                new RecommendationModel.TopicSchedule(Map.of(), 42), Set.of(), prefix).rows();
        assertEquals("popular", withoutPrefix.get(0).candidate().item().channel());
        assertEquals("alternative", withPrefix.get(0).candidate().item().channel());
    }

    @Test public void monomodeRanksOnlyItsAdmittedPool() {
        var pool = IntStream.range(0, 14).mapToObj(n -> candidate("strong-" + n)).toList();
        var rows = RecommendationModel.select(pool, new RecommendationModel.Profile(List.of(), 0), null, true,
                Set.of("strong-0"), Set.of(), 0, 0, 60, Map.of(), Map.of(), Map.of(), Map.of(),
                new RecommendationModel.TopicSchedule(Map.of(), 42)).rows();
        assertEquals(13, rows.size());
        assertTrue(rows.stream().allMatch(row -> row.candidate().item().id().startsWith("strong-")));
    }

    private static RecommendationModel.Candidate candidate(String id) {
        // Separate synthetic titles prevent title deduplication from masking scheduling.
        String title = "sample" + id.replace("-", "variant");
        return new RecommendationModel.Candidate(
                RecommendationModel.item(id, id, title, "", "", 100, 0), false, false, false);
    }
}
