// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.stream.*;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.linkhandler.ReadyChannelTabListLinkHandler;
import org.schabi.newpipe.extractor.localization.Localization;
import java.util.*;

final class LabProvider {
    private static String bounded(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
    record Hit(String id, String title, String channel, String thumbnail, long duration, long views, String date,
               String channelId, Long publishedMs, String shortDescription) {
        Hit {
            title = bounded(title, 1024);
            channel = bounded(channel, 512);
            date = bounded(date, 128);
            shortDescription = bounded(shortDescription, 400);
        }
        Hit(String id,String title,String channel,String thumbnail,long duration,long views,String date,String channelId,Long publishedMs) {
            this(id,title,channel,thumbnail,duration,views,date,channelId,publishedMs,null);
        }
        private boolean hasTitle() {
            return title != null && !title.isBlank();
        }
        private Hit withTitle(String replacement) {
            return new Hit(id, replacement, channel, thumbnail, duration, views, date, channelId,
                    publishedMs, shortDescription);
        }
    }
    record Candidate(String label, String video, String audio, String audioKey, String audioLanguage,
                     String audioName, String audioType, VideoIndex index, long mediaBitrate) {
        Candidate(String label, String video, String audio, String audioKey, String audioLanguage,
                  String audioName, String audioType, VideoIndex index) {
            this(label, video, audio, audioKey, audioLanguage, audioName, audioType, index, 0);
        }
        Candidate(String label, String video, String audio, String audioKey, String audioLanguage,
                  String audioName, String audioType) {
            this(label, video, audio, audioKey, audioLanguage, audioName, audioType, null);
        }
        Candidate(String label, String video, String audio) {
            this(label, video, audio, audio == null ? "embedded" : "legacy", "", "", "");
        }
    }
    // A direct MP4 URL may still be an indexed, fragmented DASH representation.
    record VideoIndex(int width, int height, int bitrate, String codec, long durationMs,
                      int initStart, int initEnd, int indexStart, int indexEnd) {
        static VideoIndex from(VideoStream video) {
            var itag = video.getItagItem();
            if (itag == null || video.getInitStart() != 0 || video.getInitEnd() <= 0
                    || video.getIndexStart() <= video.getInitEnd() || video.getIndexEnd() <= video.getIndexStart()
                    || video.getWidth() <= 0 || video.getHeight() <= 0 || video.getBitrate() <= 0
                    || itag.getApproxDurationMs() <= 0 || video.getCodec() == null
                    || !video.getCodec().startsWith("avc1.")) return null;
            return new VideoIndex(video.getWidth(), video.getHeight(), video.getBitrate(), video.getCodec(),
                    itag.getApproxDurationMs(), video.getInitStart(), video.getInitEnd(),
                    video.getIndexStart(), video.getIndexEnd());
        }
    }
    private static String audioLanguage(AudioStream stream) {
        Locale locale = stream.getAudioLocale();
        if (locale == null) return "";
        String code = locale.getLanguage().toLowerCase(Locale.ROOT);
        if (code.equals("iw")) code = "he";
        return code.matches("[a-z]{2,3}") && !Set.of("und", "mul", "zxx").contains(code) ? code : "";
    }
    private static String audioKey(AudioStream stream) {
        String id = stream.getAudioTrackId();
        if (id != null && !id.isBlank()) return "track:" + bounded(id, 256);
        return "locale:" + audioLanguage(stream) + ":" + Objects.toString(stream.getAudioTrackType(), "")
            + ":" + bounded(Objects.toString(stream.getAudioTrackName(), ""), 256);
    }
    record Caption(String url, String language, String label, boolean automatic) {}
    record Inspection(String summary, List<Candidate> candidates, String date, List<Caption> captions, Hit metadata, String audioOnly,
                      List<Hit> related, String featureText, String language, List<VideoChapters.Chapter> chapters,
                      Rec06FullMetadata topicMetadata) {
        Inspection(String summary,List<Candidate> candidates,String date,List<Caption> captions,Hit metadata,String audioOnly,
                   List<Hit> related,String featureText,String language,List<VideoChapters.Chapter> chapters) {
            this(summary,candidates,date,captions,metadata,audioOnly,related,featureText,language,chapters,null);
        }
        Inspection(String summary,List<Candidate> candidates,String date,List<Caption> captions,Hit metadata,String audioOnly) {
            this(summary,candidates,date,captions,metadata,audioOnly,List.of(),"","",List.of());
        }
        Inspection(String summary,List<Candidate> candidates,String date,List<Caption> captions,Hit metadata,String audioOnly,
                   List<Hit> related,String featureText,String language) {
            this(summary,candidates,date,captions,metadata,audioOnly,related,featureText,language,List.of());
        }
    }

    record Result<T>(T value, String error, String diagnostic) {}
    private static boolean initialized;
    private static final java.util.concurrent.atomic.AtomicInteger foreground = new java.util.concurrent.atomic.AtomicInteger();
    private static final Object OPERATION_LOCK = new Object();
    static synchronized void init() {
        if (!initialized) {
            org.schabi.newpipe.extractor.utils.JavaScript.setExternalJavaScriptInterpreter(PlayerScript::run);
            NewPipe.init(new LabDownloader());
            initialized = true;
        }
    }
    static <T> Result<T> runDiagnostic(java.util.concurrent.Callable<T> action, java.util.function.BooleanSupplier cancelled) {
        return runDiagnostic(action, cancelled, null);
    }
    static <T> Result<T> runDiagnostic(java.util.concurrent.Callable<T> action,
            java.util.function.BooleanSupplier cancelled, PlaybackTrace.Session trace) {
        foreground.incrementAndGet();
        LabDiagnostics background = LabDownloader.scope;
        if (background != null) background.yieldToForeground();
        try {
            synchronized (OPERATION_LOCK) { return runLocked(action, cancelled, LabDiagnostics.MAX_REQUESTS, trace); }
        } finally { foreground.decrementAndGet(); }
    }
    static <T> Result<T> runDiscovery(java.util.concurrent.Callable<T> action, java.util.function.BooleanSupplier cancelled) {
        synchronized (OPERATION_LOCK) {
            return runLocked(action, () -> cancelled.getAsBoolean() || foreground.get() > 0, 8, null);
        }
    }
    private static <T> Result<T> runLocked(java.util.concurrent.Callable<T> action, java.util.function.BooleanSupplier cancelled, int maxRequests, PlaybackTrace.Session trace) {
        LabDiagnostics d = new LabDiagnostics(System.nanoTime(), cancelled, maxRequests, trace);
        LabDownloader.scope = d;
        boolean success = false;
        if (trace != null) {
            trace.add(PlaybackTrace.Event.EXTRACTION_STARTED);
            trace.add(PlaybackTrace.Event.EXTRACTOR_PHASES_UNAVAILABLE);
        }
        try {
            if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
                d.stop("CANCELLED");
                return new Result<>(null, "CANCELLED", d.report(System.nanoTime()));
            }
            T value = action.call();
            Result<T> result = new Result<>(d.halted() ? null : value,
                d.halted() ? d.failure("REQUEST_STOPPED") : null, d.report(System.nanoTime()));
            success = result.value() != null && result.error() == null;
            return result;
        } catch (Exception | LinkageError e) {
            return new Result<>(null, d.failure(e.getClass().getSimpleName()), d.report(System.nanoTime()));
        } finally {
            if (trace != null) trace.add(PlaybackTrace.Event.EXTRACTION_FINISHED, success ? 1 : 0);
            d.stop("OPERATION_FINISHED");
            LabDownloader.scope = null;
        }
    }
    record SearchResult(List<Hit> hits, int total, int videos, int errors, String firstError, Page next) {
        SearchResult withMissingTitlesFrom(List<Hit> source) {
            if (source.isEmpty() || hits.stream().allMatch(Hit::hasTitle)) return this;
            Map<String, String> titles = new HashMap<>();
            for (Hit hit : source) {
                if (hit.hasTitle()) titles.putIfAbsent(hit.id(), hit.title());
            }
            List<Hit> restored = new ArrayList<>(hits.size());
            for (Hit hit : hits) {
                String fallback = titles.get(hit.id());
                restored.add(hit.hasTitle() || fallback == null ? hit : hit.withTitle(fallback));
            }
            return new SearchResult(List.copyOf(restored), total, videos, errors, firstError, next);
        }
    }
    record ChannelMatch(String id, String name, String avatar, long subscribers) {}

    static Optional<ChannelMatch> searchChannel(String query) throws Exception {
        if (query.isBlank() || query.length() > 200) throw new IllegalArgumentException("QUERY");
        var handler = ServiceList.YouTube.getSearchQHFactory().fromQuery(query,
            List.of(org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.CHANNELS), "");
        SearchInfo info = SearchInfo.getInfo(ServiceList.YouTube, handler);
        var match = bestChannel(query, info.getRelatedItems());
        if (match.isEmpty() && !info.getErrors().isEmpty()) throw new java.io.IOException("CHANNEL_SEARCH");
        return match;
    }

    private static String normalizedName(String name) {
        return java.text.Normalizer.normalize(Objects.toString(name, ""), java.text.Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static Optional<ChannelMatch> bestChannel(String query, List<? extends InfoItem> items) {
        String term = normalizedName(query);
        if (term.isEmpty()) return Optional.empty();
        ChannelMatch best = null;
        int bestScore = 0;
        for (InfoItem item : items) {
            if (!(item instanceof org.schabi.newpipe.extractor.channel.ChannelInfoItem channel)) continue;
            String id = NetworkPolicy.channelId(channel.getUrl());
            if (id == null) continue;
            String displayName = bounded(channel.getName(), 512);
            String name = normalizedName(displayName);
            int score = name.equals(term) ? 3 : name.startsWith(term + " ") ? 2
                : (" " + name + " ").contains(" " + term + " ") ? 1 : 0;
            if (score <= bestScore) continue;
            best = new ChannelMatch(id, displayName, image(channel.getThumbnails(), 160), channel.getSubscriberCount());
            bestScore = score;
        }
        return Optional.ofNullable(best);
    }

    static SearchResult search(String query) throws Exception {
        if (query.isBlank() || query.length() > 200) throw new IllegalArgumentException("QUERY");
        // This overload performs fetchPage() before parsing. The SearchExtractor overload does not.
        SearchInfo info = SearchInfo.getInfo(ServiceList.YouTube, ServiceList.YouTube.getSearchQHFactory().fromQuery(query));
        return mapSearch(info);
    }
    static SearchResult search(String query, Page cursor) throws Exception {
        if (cursor == null) return search(query);
        if (query.isBlank() || query.length() > 200 || !Page.isValid(cursor)) throw new IllegalArgumentException("QUERY");
        var page = SearchInfo.getMoreItems(ServiceList.YouTube,
            ServiceList.YouTube.getSearchQHFactory().fromQuery(query), cursor);
        return results(page.getItems(), page.getErrors(), page.getNextPage(), null, null);
    }
    static SearchResult localizedSearch(String query, String language) throws Exception {
        return localizedSearch(query, language, null);
    }
    static SearchResult localizedSearch(String query, String language, Page cursor) throws Exception {
        if (query.isBlank() || query.length() > 200) throw new IllegalArgumentException("QUERY");
        var extractor = ServiceList.YouTube.getSearchExtractor(ServiceList.YouTube.getSearchQHFactory().fromQuery(query));
        extractor.forceLocalization(new org.schabi.newpipe.extractor.localization.Localization(language));
        if (cursor != null) {
            if (!Page.isValid(cursor)) throw new IllegalArgumentException("QUERY");
            var page = extractor.getPage(cursor);
            return results(page.getItems(), page.getErrors(), page.getNextPage(), null, null);
        }
        extractor.fetchPage();
        return mapSearch(SearchInfo.getInfo(extractor));
    }
    static SearchResult localizedPublicVideos(String language) throws Exception {
        var extractor = ServiceList.YouTube.getKioskList().getExtractorByUrl("https://www.youtube.com/podcasts/popularepisodes",null);
        extractor.forceLocalization(new org.schabi.newpipe.extractor.localization.Localization(language));
        extractor.fetchPage();
        var info = org.schabi.newpipe.extractor.kiosk.KioskInfo.getInfo(extractor);
        return results(info.getRelatedItems(),info.getErrors(),null,null,null);
    }
    static SearchResult publicVideos() throws Exception {
        var info = org.schabi.newpipe.extractor.kiosk.KioskInfo.getInfo(ServiceList.YouTube,
            "https://www.youtube.com/podcasts/popularepisodes");
        return results(info.getRelatedItems(),info.getErrors(),null,null,null);
    }
    static SearchResult mapSearch(SearchInfo info) {
        return results(info.getRelatedItems(), info.getErrors(), info.getNextPage(), null, null);
    }
    private static SearchResult results(List<? extends InfoItem> items, List<Throwable> errors, Page next,
                                        String fallbackId, String fallbackName) {
        List<Hit> hits = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int videos = 0;
        for (InfoItem item : items) {
            if (!(item instanceof StreamInfoItem video)) continue;
            videos++;
            String id = NetworkPolicy.videoId(video.getUrl());
            String channel = NetworkPolicy.channelId(video.getUploaderUrl());
            String description = video.getShortDescription();
            if (description != null) description = description.substring(0,Math.min(400,description.length()));
            if (id != null && seen.add(id)) hits.add(new Hit(id,video.getName(),
                video.getUploaderName() == null || video.getUploaderName().isBlank() ? fallbackName : video.getUploaderName(), image(video.getThumbnails(),480), video.getDuration(), video.getViewCount(), displayDate(video.getUploadDate(), video.getTextualUploadDate()),
                channel == null ? fallbackId : channel, video.getUploadDate() == null ? null : video.getUploadDate().offsetDateTime().toInstant().toEpochMilli(),description));
        }
        return new SearchResult(List.copyOf(hits), items.size(), videos,
            errors.size(), errors.isEmpty() ? null : errors.get(0).getClass().getSimpleName(), Page.isValid(next) ? next : null);
    }
    static String displayDate(org.schabi.newpipe.extractor.localization.DateWrapper date, String text) {
        if (date != null && !date.isApproximation())
            return date.offsetDateTime().toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT));
        return text == null || text.isBlank() ? null : text;
    }
    private static List<Caption> captions(StreamInfo info) {
        List<Caption> tracks = new ArrayList<>();
        for (SubtitlesStream s : info.getSubtitles()) {
            if (tracks.size() >= 40) break;
            if (!s.isUrl() || s.getFormat() != MediaFormat.TTML ||
                s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !NetworkPolicy.captionUrl(s.getContent())) continue;
            String label = s.getName();
            if (label == null || label.isBlank()) label = s.getDisplayLanguageName();
            tracks.add(new Caption(s.getContent(), s.getLanguageTag(), label, s.isAutoGenerated()));
        }
        return List.copyOf(tracks);
    }
    record Channel(String id, String name, String avatar, String banner, String description, long subscribers,
                   ListLinkHandler uploads, boolean uploadsUnavailable,
                   Localization uploadsLocale, ListLinkHandler prefetchedUploads) {
        Channel(String id, String name, String avatar, String banner, String description, long subscribers,
                ListLinkHandler uploads, boolean uploadsUnavailable) {
            this(id, name, avatar, banner, description, subscribers, uploads, uploadsUnavailable, null, null);
        }
    }
    static Channel channel(String id) throws Exception {
        return channel(id, List.of());
    }
    static Channel channel(String id, List<String> preferredLanguages) throws Exception {
        if (!NetworkPolicy.validChannelId(id)) throw new IllegalArgumentException("CHANNEL_ID");
        var extractor = ServiceList.YouTube.getChannelExtractor("https://www.youtube.com/channel/" + id);
        Localization metadataLocale = extractor.getExtractorLocalization();
        extractor.forceLocalization(metadataLocale);
        extractor.fetchPage();
        ChannelInfo info = ChannelInfo.getInfo(extractor);
        if (!id.equals(info.getId())) throw new IllegalArgumentException("CHANNEL_MISMATCH");
        ListLinkHandler uploads = info.getTabs().stream()
            .filter(t -> t.getContentFilters().contains(ChannelTabs.VIDEOS)).findFirst().orElse(null);
        Localization uploadsLocale = preferredUploadsLocale(preferredLanguages, metadataLocale);
        // The ready handler contains the Videos response fetched with the header locale.
        // Use a fresh tab extractor for a different locale. The header's subscriber count
        // is parsed with the default locale, whose number suffixes NewPipe understands.
        ListLinkHandler prefetched = null;
        if (uploads instanceof ReadyChannelTabListLinkHandler && !uploadsLocale.equals(metadataLocale)) {
            prefetched = uploads;
            uploads = new ListLinkHandler(uploads);
        }
        return new Channel(id, bounded(info.getName(), 512), image(info.getAvatars(),160), image(info.getBanners(),640),
            bounded(info.getDescription(), 8192), info.getSubscriberCount(), uploads,
            uploads == null && !info.getErrors().isEmpty(), uploadsLocale, prefetched);
    }
    private static Localization preferredUploadsLocale(List<String> languages, Localization fallback) {
        for (String language : languages) {
            if (language.equals(fallback.getLanguageCode())) return fallback;
            Localization candidate = new Localization(language);
            try {
                // The Videos tab asks for this parser even for items with no date.
                ServiceList.YouTube.getTimeAgoParser(candidate);
                return candidate;
            } catch (IllegalArgumentException unsupported) {
                // Try the next configured language.
            }
        }
        return fallback;
    }
    static SearchResult uploads(Channel channel, Page continuation) throws Exception {
        if (channel.uploadsUnavailable()) throw new java.io.IOException("CHANNEL_TABS_UNAVAILABLE");
        if (channel.uploads() == null) return results(List.of(),List.of(),null,channel.id(),channel.name());
        var extractor = ServiceList.YouTube.getChannelTabExtractor(channel.uploads());
        if (channel.uploadsLocale() != null) extractor.forceLocalization(channel.uploadsLocale());
        if (continuation == null) {
            extractor.fetchPage();
            if (!channel.id().equals(extractor.getId())) throw new IllegalArgumentException("CHANNEL_MISMATCH");
            ChannelTabInfo tab = ChannelTabInfo.getInfo(extractor);
            SearchResult page = results(tab.getRelatedItems(), tab.getErrors(), tab.getNextPage(), channel.id(), channel.name());
            if (channel.prefetchedUploads() == null || page.hits().stream().allMatch(Hit::hasTitle)) return page;
            // Optional title recovery must not turn a valid localized page into a failure.
            // Reuse only names from the already-fetched response for matching video IDs.
            try {
                ChannelTabInfo prefetched = ChannelTabInfo.getInfo(ServiceList.YouTube, channel.prefetchedUploads());
                return page.withMissingTitlesFrom(results(prefetched.getRelatedItems(), prefetched.getErrors(),
                        null, channel.id(), channel.name()).hits());
            } catch (Exception fallbackFailure) {
                return page;
            }
        }
        var page = extractor.getPage(continuation);
        return results(page.getItems(), page.getErrors(), page.getNextPage(), channel.id(), channel.name());
    }
    private static String image(List<Image> images, int width) {
        return images.stream()
            .filter(i -> NetworkPolicy.thumbnailUrl(i.getUrl()))
            .min(Comparator.comparingInt(i -> i.getWidth() > 0 ? Math.abs(i.getWidth() - width) : 10000))
            .map(org.schabi.newpipe.extractor.Image::getUrl).orElse(null);
    }
    static boolean eligible(Stream s) {
        return s.isUrl() && s.getDeliveryMethod() == DeliveryMethod.PROGRESSIVE_HTTP
            && NetworkPolicy.mediaUrl(s.getContent());
    }
    static SearchResult playlist(String id, String startId, Page continuation) throws Exception {
        if (!NetworkPolicy.validPlaylistId(id) || (startId != null && !NetworkPolicy.validId(startId)))
            throw new IllegalArgumentException("PLAYLIST_ID");
        String url = startId == null ? "https://www.youtube.com/playlist?list=" + id
            : "https://www.youtube.com/watch?v=" + startId + "&list=" + id;
        if (continuation == null) {
            PlaylistInfo info = PlaylistInfo.getInfo(ServiceList.YouTube, url);
            return results(info.getRelatedItems(), info.getErrors(), info.getNextPage(), null, null);
        }
        var page = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, continuation);
        return results(page.getItems(), page.getErrors(), page.getNextPage(), null, null);
    }
    static SearchResult relatedForDiscovery(String id) throws Exception {
        if (!NetworkPolicy.validId(id)) throw new IllegalArgumentException("VIDEO_ID");
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=" + id);
        String rejection = PlaybackEligibility.rejection(info.getStreamType(), info.getAgeLimit(),
            info.getPrivacy(), info.getContentAvailability());
        if (rejection != null) return new SearchResult(List.of(), 0, 0, 1, "UNAVAILABLE", null);
        return results(info.getRelatedItems(), List.of(), null, null, null);
    }
    static Inspection inspect(String id) throws Exception {
        if (!NetworkPolicy.validId(id)) throw new IllegalArgumentException("VIDEO_ID");
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=" + id);
        var uploaded = info.getUploadDate();
        Hit metadata = new Hit(id, info.getName(), info.getUploaderName(), image(info.getThumbnails(), 480),
            info.getDuration(), info.getViewCount(), displayDate(uploaded, info.getTextualUploadDate()),
            NetworkPolicy.channelId(info.getUploaderUrl()), uploaded == null ? null : uploaded.offsetDateTime().toInstant().toEpochMilli());
        String summary = metadata.title() + "\n" + metadata.channel()
            + "\nСовмещённых: " + info.getVideoStreams().size()
            + "; видео: " + info.getVideoOnlyStreams().size() + "; аудио: " + info.getAudioStreams().size()
            + "\nЛицензия: " + bounded(info.getLicence(), 512);
        summary += "\nТип: " + info.getStreamType() + "; возраст: " + info.getAgeLimit()
            + "; доступ: " + info.getPrivacy() + " / " + info.getContentAvailability();
        long mp4 = info.getVideoOnlyStreams().stream()
            .filter(v -> eligible(v) && v.getFormat() == MediaFormat.MPEG_4 && v.isVideoOnly()).count();
        long m4a = info.getAudioStreams().stream()
            .filter(a -> eligible(a) && a.getFormat() == MediaFormat.M4A).count();
        summary += "\nСовместимые раздельные MP4/M4A: " + mp4 + " / " + m4a;
        String rejection = PlaybackEligibility.rejection(info.getStreamType(), info.getAgeLimit(),
            info.getPrivacy(), info.getContentAvailability());
        if (rejection != null) {
            return new Inspection(summary + "\nВоспроизведение не разрешено условиями теста: " + rejection, List.of(), metadata.date(), List.of(), metadata, null);
        }
        if (info.getContentAvailability() == ContentAvailability.UNKNOWN) {
            summary += "\nДоступность не указана. Отказ сервера будет показан как ошибка.";
        }
        // Bound the cross product before materializing choices. Duplicate qualities cost one slot.
        Map<String, VideoStream> combinedVideos = new LinkedHashMap<>();
        Map<String, VideoStream> splitVideos = new LinkedHashMap<>();
        List<Candidate> candidates = new ArrayList<>();
        for (VideoStream v : info.getVideoStreams()) {
            if (eligible(v) && v.getFormat() == MediaFormat.MPEG_4 && !v.isVideoOnly())
                combinedVideos.putIfAbsent(bounded(v.getResolution(), 64), v);
            if (combinedVideos.size() >= 64) break;
        }
        for (VideoStream v : combinedVideos.values())
            candidates.add(new Candidate(bounded(v.getResolution(), 64)+" · MP4", v.getContent(), null,
                    "embedded", "", "", "", null, Math.max(0, v.getBitrate())));
        for (VideoStream v : info.getVideoOnlyStreams()) {
            if (eligible(v) && v.getFormat() == MediaFormat.MPEG_4 && v.isVideoOnly())
                splitVideos.putIfAbsent(bounded(v.getResolution(), 64), v);
            if (splitVideos.size() >= 64) break;
        }
        Map<String, AudioStream> tracks = new LinkedHashMap<>();
        for (AudioStream a : info.getAudioStreams()) {
            if (!eligible(a) || a.getFormat() != MediaFormat.M4A) continue;
            String key = audioKey(a);
            if (tracks.size() >= 64 && !tracks.containsKey(key)) continue;
            tracks.merge(key, a, (x,y) -> x.getAverageBitrate() >= y.getAverageBitrate() ? x : y);
        }
        AudioStream audio = tracks.values().stream()
            .max(Comparator.comparingInt(AudioStream::getAverageBitrate)).orElse(null);
        for (AudioStream track : tracks.values()) {
            long audioBitrate = track.getBitrate() > 0 ? track.getBitrate()
                    : Math.max(0, track.getAverageBitrate()) * 1_000L;
            for (VideoStream v : splitVideos.values()) {
                candidates.add(new Candidate(bounded(v.getResolution(), 64)+" · MP4 + AAC", v.getContent(), track.getContent(),
                        audioKey(track), audioLanguage(track), bounded(Objects.toString(track.getAudioTrackName(), ""), 256),
                        Objects.toString(track.getAudioTrackType(), ""), VideoIndex.from(v),
                        v.getBitrate() > 0 && audioBitrate > 0 ? v.getBitrate() + audioBitrate : 0));
            }
        }
        if (candidates.isEmpty()) summary += "\nНет совместимых прогрессивных потоков.";
        Map<String, Candidate> qualities = new LinkedHashMap<>();
        for (Candidate candidate : candidates) qualities.putIfAbsent(candidate.label() + "|" + candidate.audioKey(), candidate);
        List<Hit> related = List.of();
        String features = "", language = "";
        // Optional recommendation fields must never turn a playable response into a playback failure.
        try {
            related = results(info.getRelatedItems(), List.of(), null, null, null).hits().stream()
                .limit(30).collect(java.util.stream.Collectors.toList());
            String description = info.getDescription() == null ? "" : info.getDescription().content();
            if (description.length() > 1024) description = description.substring(0,1024);
            String text = Objects.toString(info.getCategory(),"") + " " +
                String.join(" ", info.getTags() == null ? List.of() : info.getTags()) + " " +
                Objects.toString(description,"").replaceAll("<[^>]{1,120}>", " ");
            features = text.substring(0,Math.min(768,text.length()));
            if (info.getLanguageInfo() != null) language = info.getLanguageInfo().getLanguage();
        } catch (RuntimeException ignored) { /* Missing optional extractor metadata. */ }
        List<VideoChapters.Chapter> chapters = List.of();
        // Chapter metadata is optional and must never prevent playback.
        try {
            long durationMs = info.getDuration() > 0 && info.getDuration() <= Long.MAX_VALUE / 1000
                ? info.getDuration() * 1000 : -1;
            List<VideoChapters.Chapter> structured = new ArrayList<>();
            if (info.getStreamSegments() != null) {
                for (StreamSegment segment : info.getStreamSegments()) {
                    if (segment != null) structured.add(new VideoChapters.Chapter(
                        segment.getStartTimeSeconds() * 1000L, segment.getTitle()));
                    if (structured.size() > VideoChapters.MAX_CHAPTERS) break;
                }
            }
            Description description = info.getDescription();
            chapters = VideoChapters.choose(structured, description == null ? "" : description.content(),
                description != null && description.type() == Description.Type.HTML, durationMs);
        } catch (RuntimeException ignored) { /* Missing optional chapters. */ }
        Rec06FullMetadata topicMetadata = null;
        // Separate optional evidence from the deliberately shortened feature text.
        // No additional network request and no effect on playback if absent.
        try {
            Description description = info.getDescription();
            if (!qualities.isEmpty() && description != null) {
                topicMetadata = Rec06FullMetadata.capture(id, info.getId(), info.getName(),
                    description.content(), description.type() == Description.Type.PLAIN_TEXT);
            }
        } catch (RuntimeException ignored) { /* Optional topic metadata unavailable. */ }
        return new Inspection(summary, List.copyOf(qualities.values()), metadata.date(), captions(info), metadata,
            audio == null ? null : audio.getContent(), related, features, language, chapters, topicMetadata);
    }
}
