// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

public class ChannelTitleLocalizationTest {
    private static final String CHANNEL = "UC" + "a".repeat(22);
    private static final String LOCALIZED = "aaaaaaaaaaa";
    private static final String ORIGINAL = "bbbbbbbbbbb";
    private static final String BLANK = "ccccccccccc";
    private static final String LATER = "ddddddddddd";
    private final ChannelDownloader fixture = new ChannelDownloader();
    private Downloader savedDownloader;
    private Localization savedLocale;
    private ContentCountry savedCountry;

    @Before public void installFixture() {
        savedDownloader = NewPipe.getDownloader();
        savedLocale = NewPipe.getPreferredLocalization();
        savedCountry = NewPipe.getPreferredContentCountry();
        NewPipe.init(fixture, Localization.DEFAULT, new ContentCountry("IL"));
    }

    @After public void restoreExtractorSettings() {
        NewPipe.init(savedDownloader, savedLocale, savedCountry);
    }

    @Test public void russianFirstUsesSourceTitleAndKeepsUnlocalizedHeader() throws Exception {
        LabProvider.Channel channel = LabProvider.channel(CHANNEL, List.of("ru", "en"));
        LabProvider.SearchResult page = LabProvider.uploads(channel, null);
        assertEquals(0, page.errors());
        assertEquals(12_500, channel.subscribers());
        assertEquals("Channel description", channel.description());
        assertEquals(CHANNEL, page.hits().get(0).channelId());
        assertEquals(LOCALIZED, page.hits().get(0).id());
        assertEquals("Космические орбиты", page.hits().get(0).title());
        assertEquals(List.of("en-GB", "ru"), fixture.languages);
        assertEquals(Localization.DEFAULT, NewPipe.getPreferredLocalization());
    }

    @Test public void englishFirstAndNoPreferenceReuseTheDefaultTab() throws Exception {
        LabProvider.SearchResult english = LabProvider.uploads(LabProvider.channel(CHANNEL, List.of("en", "ru")), null);
        LabProvider.SearchResult defaults = LabProvider.uploads(LabProvider.channel(CHANNEL, List.of()), null);
        assertEquals(0, english.errors());
        assertEquals(0, defaults.errors());
        assertEquals("Space orbits", english.hits().get(0).title());
        assertEquals(LOCALIZED, english.hits().get(0).id());
        assertEquals(english.hits(), defaults.hits());
        assertEquals(List.of("en-GB", "en-GB"), fixture.languages);
    }

    @Test public void unavailableRussianVariantPreservesReturnedTitleAndFillsOnlyBlankSameId() throws Exception {
        LabProvider.SearchResult page = LabProvider.uploads(LabProvider.channel(CHANNEL, List.of("ru", "en")), null);
        assertEquals(0, page.errors());
        assertEquals(List.of(LOCALIZED, ORIGINAL, BLANK), page.hits().stream().map(LabProvider.Hit::id)
                .collect(java.util.stream.Collectors.toList()));
        assertEquals("Original source title", page.hits().get(1).title());
        assertEquals("Known source title", page.hits().get(2).title());
        assertEquals(List.of("en-GB", "ru"), fixture.languages);
    }

    @Test public void continuationRetainsLocaleAndUsesOneRequest() throws Exception {
        LabProvider.Channel channel = LabProvider.channel(CHANNEL, List.of("ru", "en"));
        LabProvider.SearchResult first = LabProvider.uploads(channel, null);
        assertNotNull(first.next());
        LabProvider.SearchResult more = LabProvider.uploads(channel, first.next());
        assertEquals(0, more.errors());
        assertEquals(LATER, more.hits().get(0).id());
        assertEquals("Следующее видео", more.hits().get(0).title());
        assertNull(more.next());
        assertEquals(List.of("en-GB", "ru", "ru"), fixture.languages);
        assertEquals(List.of("ru-cursor"), fixture.continuations);
    }

    @Test public void nextPreferenceIsUsedWhenTheExtractorHasNoParserForTheFirst() throws Exception {
        LabProvider.Channel channel = LabProvider.channel(CHANNEL, List.of("und", "ru", "en"));
        assertEquals("Космические орбиты", LabProvider.uploads(channel, null).hits().get(0).title());
        assertEquals(List.of("en-GB", "ru"), fixture.languages);
    }

    private static class ChannelDownloader extends Downloader {
        private final List<String> languages = new ArrayList<>();
        private final List<String> continuations = new ArrayList<>();

        @Override public Response execute(Request request) {
            String body;
            if (request.url().equals("https://www.youtube.com/sw.js_data")) {
                body = "[[null,null,[[[" + "null,".repeat(16) + "\"2.20261120.00.00\"]]]]]";
            } else {
                assertTrue(request.url().contains("/youtubei/v1/browse?"));
                assertEquals("POST", request.httpMethod());
                String json = new String(request.dataToSend(), StandardCharsets.UTF_8);
                String locale = field(json, "hl");
                assertEquals(locale, request.localization().getLocalizationCode());
                assertEquals("IL", field(json, "gl"));
                languages.add(locale);
                boolean russian = locale.equals("ru");
                String cursor = field(json, "continuation");
                if (cursor != null) {
                    continuations.add(cursor);
                    assertEquals(locale + "-cursor", cursor);
                    body = """
                        {"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[%s]}}]}
                        """.formatted(video(LATER, russian ? "Следующее видео" : "Next video"));
                } else {
                    assertEquals(CHANNEL, field(json, "browseId"));
                    assertNotNull(field(json, "params"));
                    body = firstPage(locale, russian);
                }
            }
            return new Response(200, "OK", Map.of("Content-Type", List.of("application/json")), body, request.url());
        }
    }

    private static String field(String json, String name) {
        var match = Pattern.compile("\"" + name + "\":\"([^\"]+)\"").matcher(json);
        return match.find() ? match.group(1) : null;
    }

    private static String firstPage(String locale, boolean russian) {
        return """
            {"metadata":{"channelMetadataRenderer":{"title":"Test Channel","description":"Channel description"}},
             "header":{"c4TabbedHeaderRenderer":{"title":"Test Channel","subscriberCountText":{"simpleText":"%s"}}},
             "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{
               "endpoint":{"commandMetadata":{"webCommandMetadata":{"url":"/channel/%s/videos"}}},
               "content":{"richGridRenderer":{"contents":[%s,%s,%s,
                 {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"%s-cursor"}}}}
               ]}}
             }}]}}}
            """.formatted(russian ? "12,5 тыс. подписчиков" : "12.5K subscribers", CHANNEL,
                    video(LOCALIZED, russian ? "Космические орбиты" : "Space orbits"),
                    video(ORIGINAL, "Original source title"), video(BLANK, russian ? " " : "Known source title"), locale);
    }

    private static String video(String id, String title) {
        return """
            {"richItemRenderer":{"content":{"videoRenderer":{
               "videoId":"%s","title":{"simpleText":"%s"},"lengthText":{"simpleText":"1:30"},
               "viewCountText":{"simpleText":"200 views"},"thumbnail":{"thumbnails":[]}
            }}}}
            """.formatted(id, title);
    }
}
