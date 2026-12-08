// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.util.*;
import java.util.regex.*;

/** Pure, bounded chapter parsing. No URLs are followed and no metadata is persisted. */
final class VideoChapters {
    static final int MAX_CHAPTERS = 200;
    static final int MAX_DESCRIPTION = 65_536;
    record Chapter(long startMs, String title) {}
    private static final Pattern START = Pattern.compile(
        "^\\s*(?:[-*•]\\s*|\\d{1,3}[.)]\\s*)?\\[?((?:\\d{1,3}:)?\\d{1,4}:\\d{2})\\]?(?:\\s+|\\s*[-–—|.]\\s*)(.+)$");
    private static final Pattern END = Pattern.compile(
        "^\\s*(.+?)\\s+[-–—|]\\s+\\[?((?:\\d{1,3}:)?\\d{1,4}:\\d{2})\\]?\\s*$");
    private static final Pattern BREAKS = Pattern.compile("(?i)<\\s*(?:br\\s*/?|/?(?:p|li|div)(?:\\s[^>]{0,1024})?)\\s*>");
    private static final Pattern TAGS = Pattern.compile("<[^>\\r\\n]{1,2048}>");

    static long timestamp(String text) {
        if (text == null || !text.matches("(?:\\d{1,3}:)?\\d{1,4}:\\d{2}")) return -1;
        String[] parts = text.split(":");
        long seconds = Long.parseLong(parts[parts.length - 1]);
        long minutes = Long.parseLong(parts[parts.length - 2]);
        if (seconds >= 60 || (parts.length == 3 && minutes >= 60)) return -1;
        long hours = parts.length == 3 ? Long.parseLong(parts[0]) : 0;
        return (hours * 3600 + minutes * 60 + seconds) * 1000;
    }

    private static String title(String raw) {
        if (raw == null) return "";
        String result = raw.replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
        result = result.replaceFirst("^[\\s\\-–—|]+", "").trim();
        return result.substring(0, Math.min(200, result.length()));
    }

    static List<Chapter> normalize(List<Chapter> input, long durationMs) {
        if (input == null || input.size() > MAX_CHAPTERS || durationMs <= 0) return List.of();
        TreeMap<Long, Chapter> unique = new TreeMap<>();
        for (Chapter chapter : input) {
            if (chapter == null || chapter.startMs() < 0 || chapter.startMs() >= durationMs) continue;
            String name = title(chapter.title());
            if (!name.isBlank()) unique.putIfAbsent(chapter.startMs(), new Chapter(chapter.startMs(), name));
            if (unique.size() > MAX_CHAPTERS) return List.of();
        }
        return List.copyOf(unique.values());
    }

    static List<Chapter> parse(String description, boolean html, long durationMs) {
        if (description == null || durationMs <= 0) return List.of();
        String text = description.substring(0, Math.min(MAX_DESCRIPTION, description.length()));
        if (html) {
            text = BREAKS.matcher(text).replaceAll("\n");
            text = TAGS.matcher(text).replaceAll("");
            text = text.replace("&nbsp;", " ").replace("&#160;", " ")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">");
        }
        List<Chapter> parsed = new ArrayList<>();
        for (String line : text.split("\\R")) {
            if (line.length() > 1024) continue;
            line = line.replace('\u00a0', ' ').replace('\u202f', ' ');
            Matcher first = START.matcher(line);
            Matcher last = END.matcher(line);
            long time;
            String name;
            if (first.matches()) { time = timestamp(first.group(1)); name = first.group(2); }
            else if (last.matches()) { time = timestamp(last.group(2)); name = last.group(1); }
            else continue;
            if (time < 0 || time >= durationMs || name.contains("://")) continue;
            parsed.add(new Chapter(time, name));
            if (parsed.size() > MAX_CHAPTERS) return List.of();
        }
        List<Chapter> result = normalize(parsed, durationMs);
        // A lone timestamp is often a comment/reference, not a track list.
        return result.size() >= 2 ? result : List.of();
    }

    static List<Chapter> choose(List<Chapter> nativeChapters, String description, boolean html, long durationMs) {
        List<Chapter> structured = normalize(nativeChapters, durationMs);
        return structured.isEmpty() ? parse(description, html, durationMs) : structured;
    }

    static int currentIndex(List<Chapter> chapters, long positionMs) {
        int low = 0, high = chapters.size() - 1, result = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (chapters.get(mid).startMs() <= positionMs) { result = mid; low = mid + 1; }
            else high = mid - 1;
        }
        return result;
    }

    static long adjacent(List<Chapter> chapters, long positionMs, boolean forward) {
        int current = currentIndex(chapters, positionMs);
        int target = current + (forward ? 1 : -1);
        return target >= 0 && target < chapters.size() ? chapters.get(target).startMs() : -1;
    }
}
