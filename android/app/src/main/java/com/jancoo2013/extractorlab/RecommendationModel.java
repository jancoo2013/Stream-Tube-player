package com.jancoo2013.extractorlab;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Pure JVM model. All timestamps come from the caller. */
final class RecommendationModel {
    /** Weighted draws with a soft increase after an unusually long absence. */
    static final class TopicSchedule {
        private final Map<String, Double> weights = new TreeMap<>();
        private final Map<String, Double> saturationMultipliers;
        private final Map<String, Integer> last = new HashMap<>();
        private final Random random;
        private int position;

        TopicSchedule(Map<String, Double> weights, long seed) {
            this(weights, seed, Map.of());
        }

        TopicSchedule(Map<String, Double> weights, long seed, Map<String, Double> saturationMultipliers) {
            this.saturationMultipliers = saturationMultipliers;
            random = new Random(seed);
            weights.forEach((topic, weight) -> {
                if (!topic.isEmpty() && Double.isFinite(weight) && weight > 0) this.weights.put(topic, weight);
            });
            if (!this.weights.isEmpty()) {
                double total = this.weights.values().stream().mapToDouble(Double::doubleValue).sum();
                this.weights.put("", total / (4 * this.weights.size()));
            }
        }

        boolean active() { return !weights.isEmpty(); }

        String next(Collection<String> available) {
            double total = 0;
            for (String topic : available) total += weights.getOrDefault(topic, 0.0);
            if (total == 0) return null;
            // Exponential races sample proportionally and make draws independent of hash iteration order.
            String first = null;
            double earliest = Double.POSITIVE_INFINITY;
            for (var entry : weights.entrySet()) {
                String topic = entry.getKey();
                if (!available.contains(topic)) continue;
                double weight = entry.getValue();
                int gap = position - last.getOrDefault(topic, 0);
                double pressure = topic.isEmpty() ? 0 : Math.max(0, gap * weight / total - 2);
                double multiplier = saturationMultipliers.getOrDefault(topic, 1.0);
                double arrival = -Math.log1p(-random.nextDouble()) / (weight * (1 + Math.min(3, pressure)) * multiplier);
                if (arrival < earliest) {
                    first = topic;
                    earliest = arrival;
                }
            }
            return first;
        }

        void advance(String topic) {
            position++;
            if (topic != null) last.put(topic, position);
        }
    }

    /** Ranking context from already admitted cards, shared by both home rankers. */
    static final class HomeRankContext {
        private static final int WINDOW = 12;
        private final ArrayDeque<String> recentChannels = new ArrayDeque<>();
        private final Map<String, Integer> channels = new HashMap<>();
        private int total;
        private int repeats;

        HomeRankContext(List<String> prefixChannels, int total, int repeats) {
            this.total = total;
            this.repeats = repeats;
            prefixChannels.stream().skip(Math.max(0, prefixChannels.size() - WINDOW)).forEach(this::remember);
        }

        boolean hasRepeatRoom() { return repeats < (total + 1) / 20; }

        double channelPenalty(String channel) {
            if (channel.isEmpty()) return 0;
            return 0.14 * Math.min(4, channels.getOrDefault(channel, 0)) +
                (channel.equals(recentChannels.peekLast()) ? 0.12 : 0);
        }

        void advance(String channel, boolean repeat) {
            total++;
            if (repeat) repeats++;
            remember(channel);
        }

        private void remember(String channel) {
            recentChannels.addLast(channel);
            channels.merge(channel, 1, Integer::sum);
            if (recentChannels.size() > WINDOW)
                channels.computeIfPresent(recentChannels.removeFirst(), (key, count) -> count == 1 ? null : count - 1);
        }
    }

    static final long DAY = 86_400_000L;
    static final int MAX_RESULTS = 60;
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern NUMBER = Pattern.compile("\\p{N}+");
    private static final Set<String> STOP = Set.of(("the a an as at on for from is be to of with in by how and or this that are " +
        "и в во по для как что это из на не с со от за к о об у а или но который " +
        "de la le les en et el los las un una und der die das mit zu").split(" "));

    record Item(String id, String channel, Map<String, Double> words, String language,
                String length, long published, String script, Set<String> titleTokens, Map<String,Double> topics) {}
    record Evidence(Item item, double strength, long time) {}
    record Candidate(Item item, boolean subscription, boolean seen, boolean related) {}
    record Score(Candidate candidate, Map<String, Double> parts, double total, String reason) {}
    record Selection(List<Score> rows, int excluded, int duplicates) {}

    static Map<String, Double> words(String title, String extra) {
        Map<String, Double> out = new LinkedHashMap<>();
        tokenize(title, 1, out, 32);
        tokenize(extra, .38, out, 48);
        return out;
    }
    private static void tokenize(String input, double weight, Map<String, Double> out, int limit) {
        if (input == null) return;
        String text = Normalizer.normalize(input.substring(0, Math.min(input.length(), 2048)), Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replace('ё', 'е');
        Matcher matcher = WORD.matcher(text);
        String previous = null;
        for (int i = 0; i < limit && matcher.find(); i++) {
            String token = matcher.group();
            if (token.length() > 48 || NUMBER.matcher(token).matches() || STOP.contains(token)) { previous = null; continue; }
            out.merge(token, weight, Math::max);
            if (previous != null) out.merge(previous + " " + token, .65 * weight, Math::max);
            previous = token;
        }
    }
    static Item item(String id, String channel, String title, String extra, String language, long duration, long published) {
        return item(id, channel, title, extra, language, duration, published, null);
    }
    static Item item(String id, String channel, String title, String extra, String language, long duration, long published, String uploader) {
        Map<String,Double> tokens = words(title,extra);
        tokenize(uploader,.18,tokens,8);
        Map<Character.UnicodeScript,Integer> scripts = new EnumMap<>(Character.UnicodeScript.class);
        if (title != null) title.codePoints().limit(256).filter(Character::isLetter).forEach(cp ->
            scripts.merge(Character.UnicodeScript.of(cp),1,Integer::sum));
        String script = scripts.entrySet().stream().filter(e -> e.getValue() >= 3)
            .max(Map.Entry.comparingByValue()).map(e -> e.getKey().name()).orElse("");
        String bucket = duration <= 0 ? "" : duration < 300 ? "short" : duration < 1800 ? "medium" : "long";
        Set<String> titleTokens = new HashSet<>();
        tokens.forEach((token,weight) -> { if (weight == 1.) titleTokens.add(token); });
        return new Item(id, Objects.toString(channel,""), tokens, Objects.toString(language,""), bucket, published, script, titleTokens, Map.of());
    }
    static Item withTopicTags(Item item, Map<String, Double> topics) {
        return topics.isEmpty() ? item : new Item(item.id, item.channel, item.words, item.language,
            item.length, item.published, item.script, item.titleTokens, topics);
    }
    static double decay(long now, long time, double halfLife) {
        return Math.exp(-Math.log(2) * Math.max(0., (double) now - time) / (DAY * halfLife));
    }
    enum ViewingLevel {
        NEUTRAL, WEAK, MODERATE, STRONG, VERY_STRONG;

        boolean meaningful() { return ordinal() >= MODERATE.ordinal(); }
    }

    record ViewingSignal(ViewingLevel level, double strength) {}

    static ViewingSignal viewingSignal(long active, long unique, long duration) {
        if (duration < 5_000) return new ViewingSignal(ViewingLevel.NEUTRAL, 0.);
        boolean shortVideo = duration <= 60_000;
        long minimumCoverage = shortVideo ? Math.max(5_000, Math.min(8_000, duration / 4))
            : Math.max(10_000, Math.min(20_000, duration / 50));
        // Active wall time independently guards against incidental high-speed playback.
        if (active < (shortVideo ? 5_000 : 10_000) || unique < minimumCoverage)
            return new ViewingSignal(ViewingLevel.NEUTRAL, 0.);

        double coverage = (double) Math.min(unique, duration) / duration;
        if (coverage < 1. / 3.)
            return new ViewingSignal(ViewingLevel.WEAK, .03 + .09 * coverage);
        ViewingLevel level = coverage < .50 ? ViewingLevel.MODERATE
            : coverage < .80 ? ViewingLevel.STRONG : ViewingLevel.VERY_STRONG;
        // Experimental reinforcement curve, continuous across meaningful levels.
        double strength = .36 + .84 * ((coverage - 1. / 3.) / (2. / 3.));
        return new ViewingSignal(level, strength);
    }

    static double watchStrength(long active, long unique, long duration, boolean repeat) {
        var signal = viewingSignal(active, unique, duration);
        return signal.level().meaningful() ? signal.strength() * (repeat ? .60 : 1.) : 0.;
    }

    static final class Profile {
        final Map<String,Double> recent = new HashMap<>(), longTerm = new HashMap<>();
        final Map<String,Double> importedRecent = new HashMap<>(), importedLongTerm = new HashMap<>();
        Profile(List<Evidence> evidence, long now) {
            for (Evidence e : evidence) {
                if (e.strength == 0.) continue;
                accumulate(recent, e.item, e.strength * decay(now, e.time, 7));
                accumulate(longTerm, e.item, e.strength * decay(now, e.time, 60));
            }
        }
        private static void accumulate(Map<String,Double> weights, Item item, double amount) {
            double norm = Math.sqrt(Math.max(1., item.words.values().stream().mapToDouble(w -> w*w).sum()));
            item.words.forEach((k,v) -> weights.merge("t:" + k, amount * v / norm, Double::sum));
            add(weights,"c:",item.channel,amount);
            add(weights,"l:",item.language,amount);
            add(weights,"s:",item.script,amount);
            add(weights,"d:",item.length,amount);
        }
        private static void add(Map<String,Double> map,String prefix,String value,double amount) {
            if (!value.isEmpty()) map.merge(prefix + value,amount,Double::sum);
        }
        double affinity(String key) {
            return .55 * squash(recent.getOrDefault(key,0.)) + .45 * squash(longTerm.getOrDefault(key,0.));
        }
        List<String> top(String prefix, int limit) {
            return longTerm.keySet().stream().filter(k -> k.startsWith(prefix))
                .sorted(Comparator.<String>comparingDouble(this::affinity).reversed().thenComparing(k -> k))
                .limit(limit).map(k -> k.substring(prefix.length())).collect(java.util.stream.Collectors.toList());
        }
    }
    private static double squash(double x) { return Math.tanh(x / 3.); }
    private static double topic(Map<String,Double> profile, Item item) {
        double sum = 0, total = 0;
        for (var token : item.words.entrySet()) {
            sum += token.getValue() * squash(profile.getOrDefault("t:" + token.getKey(),0.));
            total += token.getValue();
        }
        return total == 0 ? 0 : sum / total;
    }
    private static double importedTopic(Map<String,Double> profile, Item item) {
        double best = 0.;
        for (var match : item.topics.entrySet()) {
            best = Math.max(best, match.getValue() * squash(profile.getOrDefault(match.getKey(), 0.)));
        }
        return best;
    }
    static double similarity(Item a, Item b) {
        var small = a.words.size() <= b.words.size() ? a.words : b.words;
        var large = small == a.words ? b.words : a.words;
        double intersection = 0;
        for (var e : small.entrySet()) intersection += Math.min(e.getValue(), large.getOrDefault(e.getKey(),0.));
        double union = a.words.values().stream().mapToDouble(Double::doubleValue).sum()
            + b.words.values().stream().mapToDouble(Double::doubleValue).sum() - intersection;
        return union > 0 ? intersection / union : 0;
    }
    static Score score(Candidate c, Profile p, Item context, boolean personalized, long now) {
        Item v = c.item;
        Map<String,Double> parts = new LinkedHashMap<>();
        if (personalized) {
            double recent = topic(p.recent, v);
            double established = topic(p.longTerm, v);
            double importedRecent = importedTopic(p.importedRecent, v);
            double importedEstablished = importedTopic(p.importedLongTerm, v);
            parts.put("recent", .28 * recent);
            parts.put("established", .22 * established);
            // Both profiles share the existing topic-score budget.
            double imported = .28 * Math.max(0., importedRecent - recent)
                + .22 * Math.max(0., importedEstablished - established);
            if (imported > 0.) parts.put("imported", imported);
            parts.put("channel", .14 * p.affinity("c:" + v.channel));
            parts.put("language", .025 * p.affinity("l:" + v.language) + .020 * p.affinity("s:" + v.script));
            parts.put("duration", .035 * p.affinity("d:" + v.length));
            parts.put("subscription", c.subscription ? .09 : 0.);
            parts.put("history", c.seen ? -.22 : .035);
        }
        if (context != null) parts.put("similar", .25 * similarity(context,v));
        if (c.related) parts.put("related", .10);
        parts.put("fresh", v.published > 0 ? .075 * decay(now, v.published, 45) : 0.);
        String reason = parts.entrySet().stream().filter(e -> e.getValue() >= .055)
            .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("");
        return new Score(c,parts,parts.values().stream().mapToDouble(Double::doubleValue).sum(),reason);
    }
    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit) {
        return select(pool,p,context,personal,dismissed,blocked,now,explore,limit,Map.of(),Map.of(),Map.of());
    }
    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit, Map<String,Double> languagePriority, Map<String,Integer> languageRanks) {
        return select(pool,p,context,personal,dismissed,blocked,now,explore,limit,languagePriority,languageRanks,Map.of());
    }
    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit, Map<String,Double> languagePriority,
            Map<String,Integer> languageRanks, Map<String,Double> manualPriority) {
        return select(pool,p,context,personal,dismissed,blocked,now,explore,limit,languagePriority,
                languageRanks,manualPriority,Map.of(),new TopicSchedule(Map.of(),0));
    }

    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit, Map<String,Double> languagePriority,
            Map<String,Integer> languageRanks, Map<String,Double> manualPriority, Map<String,String> topicByVideo,
            TopicSchedule topicSchedule) {
        return select(pool,p,context,personal,dismissed,blocked,now,explore,limit,languagePriority,languageRanks,
                manualPriority,topicByVideo,topicSchedule,Set.of());
    }

    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit,
            Map<String,Double> languagePriority, Map<String,Integer> languageRanks, Map<String,Double> manualPriority,
            Map<String,String> topicByVideo, TopicSchedule topicSchedule, Set<String> repeatIds) {
        return select(pool,p,context,personal,dismissed,blocked,now,explore,limit,languagePriority,
                languageRanks,manualPriority,topicByVideo,topicSchedule,repeatIds,null);
    }

    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit,
            Map<String,Double> languagePriority, Map<String,Integer> languageRanks, Map<String,Double> manualPriority,
            Map<String,String> topicByVideo, TopicSchedule topicSchedule, Set<String> repeatIds, HomeRankContext home) {
        return select(pool, p, context, personal, dismissed, blocked, now, explore, limit, languagePriority,
                languageRanks, manualPriority, topicByVideo, topicSchedule, repeatIds, home, Map.of());
    }

    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit,
            Map<String,Double> languagePriority, Map<String,Integer> languageRanks, Map<String,Double> manualPriority,
            Map<String,String> topicByVideo, TopicSchedule topicSchedule, Set<String> repeatIds, HomeRankContext home,
            Map<String,Double> sessionBonuses) {
        return select(pool, p, context, personal, dismissed, blocked, now, explore, limit, languagePriority,
                languageRanks, manualPriority, topicByVideo, topicSchedule, repeatIds, home, sessionBonuses, Map.of());
    }

    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit,
            Map<String,Double> languagePriority, Map<String,Integer> languageRanks, Map<String,Double> manualPriority,
            Map<String,String> topicByVideo, TopicSchedule topicSchedule, Set<String> repeatIds, HomeRankContext home,
            Map<String,Double> sessionBonuses, Map<String,Double> rejectionPenalties) {
        return select(pool, p, context, personal, dismissed, blocked, now, explore, limit, languagePriority,
                languageRanks, manualPriority, topicByVideo, topicSchedule, repeatIds, home, sessionBonuses,
                rejectionPenalties, Map.of());
    }

    static Selection select(List<Candidate> pool, Profile p, Item context, boolean personal,
            Set<String> dismissed, Set<String> blocked, long now, double explore, int limit,
            Map<String,Double> languagePriority, Map<String,Integer> languageRanks, Map<String,Double> manualPriority,
            Map<String,String> topicByVideo, TopicSchedule topicSchedule, Set<String> repeatIds, HomeRankContext home,
            Map<String,Double> sessionBonuses, Map<String,Double> rejectionPenalties,
            Map<String,Double> saturationAdjustments) {
        List<Score> remaining = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int excluded = 0, duplicates = 0;
        for (Candidate c : pool) {
            Item v = c.item;
            if (dismissed.contains(v.id) || blocked.contains(v.channel) || (context != null && v.id.equals(context.id))) { excluded++; continue; }
            if (!ids.add(v.id)) { duplicates++; continue; }
            Score base = score(c,p,context,personal,now);
            double bonus = Math.max(0., Math.min(.24, languagePriority.getOrDefault(v.id,0.)));
            double manual = personal ? Math.max(-1.6, Math.min(1.6, manualPriority.getOrDefault(v.id,0.))) : 0.;
            // Home supplies this map only when session personalization is enabled.
            double session = sessionBonuses.getOrDefault(v.id, 0.);
            // The caller supplies calibrated penalties only when learning and personalization are enabled.
            double rejection = rejectionPenalties.getOrDefault(v.id, 0.);
            double saturation = home != null ? saturationAdjustments.getOrDefault(v.id, 0.) : 0.;
            if (bonus > 0. || manual != 0. || session > 0. || rejection > 0. || saturation < 0.) {
                Map<String,Double> parts = new LinkedHashMap<>(base.parts);
                if(bonus>0.) parts.put("languagePriority",bonus);
                if(manual!=0.) parts.put("manualPriority",manual);
                if (session > 0.) parts.put("session", session);
                if (rejection > 0.) parts.put("rejection", -rejection);
                if (saturation < 0.) parts.put("saturation", saturation);
                remaining.add(new Score(c, parts, base.total + bonus + manual + session - rejection + saturation,
                        manual > .055 ? "manual" : session > .055 ? "session" : base.reason));
            } else remaining.add(base);
        }
        remaining.sort(Comparator.comparing(s -> s.candidate.item.id));
        List<Score> selected = new ArrayList<>();
        Map<String,Integer> counts = new HashMap<>();
        Map<String,Double> overlap = new HashMap<>();
        Map<Integer,Integer> languageCounts = new HashMap<>();
        while (!remaining.isEmpty() && selected.size() < Math.min(MAX_RESULTS,limit)) {
            int n = selected.size();
            // One repeat slot per twenty rows; when unavailable use a fresh video.
            boolean repeatSlot = (home == null ? (n+1)%20 == 0 : home.hasRepeatRoom()) && remaining.stream()
                    .anyMatch(s -> repeatIds.contains(s.candidate.item.id));
            List<Score> available = new ArrayList<>();
            for (Score s : remaining) if (repeatIds.contains(s.candidate.item.id) == repeatSlot) available.add(s);
            if (available.isEmpty()) break;
            boolean slot = personal && Math.floor((n+1)*explore) > Math.floor(n*explore);
            // Weighted round-robin: primary language has twice the weight of second, three times third.
            int targetRank = -1;
            long nextSlot = Long.MAX_VALUE;
            if (!languageRanks.isEmpty()) for (Score s : available) {
                int rank = languageRanks.getOrDefault(s.candidate.item.id,Integer.MAX_VALUE);
                long slotCost = rank == Integer.MAX_VALUE ? Long.MAX_VALUE-1 : (long)(languageCounts.getOrDefault(rank,0)+1)*(rank+1L);
                if(slotCost < nextSlot || (slotCost == nextSlot && rank < targetRank)) { nextSlot = slotCost; targetRank = rank; }
            }
            int language = targetRank;
            String topic = null;
            if (topicSchedule.active()) {
                Set<String> availableTopics = new HashSet<>();
                for (Score s : available) {
                    String id = s.candidate.item.id;
                    if (language < 0 || languageRanks.getOrDefault(id,Integer.MAX_VALUE) == language)
                        availableTopics.add(topicByVideo.getOrDefault(id,""));
                }
                topic = topicSchedule.next(availableTopics);
            }
            Score best = null;
            double maximum = -Double.MAX_VALUE;
            for (Score s : available) {
                Item v = s.candidate.item;
                if (topic != null && !topic.equals(topicByVideo.getOrDefault(v.id,""))) continue;
                if(targetRank >= 0 && languageRanks.getOrDefault(v.id,Integer.MAX_VALUE) != targetRank) continue;
                int count = v.channel.isEmpty() ? 0 : counts.getOrDefault(v.channel,0);
                double channelPenalty = home == null ? (.12 + .35*explore)*Math.min(count,4) :
                    home.channelPenalty(v.channel);
                double adjusted = s.total - channelPenalty
                    - (.19 + .35*explore)*overlap.getOrDefault(v.id,0.);
                if (slot && !s.candidate.seen && count == 0 && p.affinity("c:" + v.channel) < .25) adjusted += .14;
                if (adjusted > maximum) { maximum = adjusted; best = s; }
            }
            topicSchedule.advance(topicByVideo.getOrDefault(best.candidate.item.id, ""));
            selected.add(best);
            remaining.remove(best);
            Item chosen = best.candidate.item;
            counts.merge(chosen.channel,1,Integer::sum);
            if (home != null) home.advance(chosen.channel, repeatSlot);
            if(targetRank>=0) languageCounts.merge(targetRank,1,Integer::sum);
            for (var it = remaining.iterator(); it.hasNext();) {
                Item other = it.next().candidate.item;
                double sim = similarity(chosen,other);
                int common = 0;
                for (String token : chosen.titleTokens) if (other.titleTokens.contains(token)) common++;
                int union = chosen.titleTokens.size() + other.titleTokens.size() - common;
                if (sim >= .85 || (union > 0 && common >= .85 * union)) { it.remove(); duplicates++; }
                else overlap.merge(other.id,sim,Math::max);
            }
        }
        return new Selection(selected, excluded, duplicates);
    }
}
