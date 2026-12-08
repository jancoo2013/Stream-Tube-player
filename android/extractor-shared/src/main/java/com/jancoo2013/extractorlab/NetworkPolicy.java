// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.net.URI;
import java.util.Locale;

final class NetworkPolicy {
    private NetworkPolicy() {}
    static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{11}");
    }
    static boolean validPlaylistId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{10,128}");
    }
    static boolean validChannelId(String id) {
        return id != null && id.matches("UC[A-Za-z0-9_-]{22}");
    }
    static String channelId(String url) {
        try {
            URI uri = new URI(url);
            if (!secure(uri) || !"www.youtube.com".equalsIgnoreCase(uri.getHost())
                    || uri.getRawQuery() != null || !uri.getRawPath().startsWith("/channel/")) return null;
            String id = uri.getRawPath().substring("/channel/".length());
            return validChannelId(id) ? id : null;
        } catch (Exception ignored) { return null; }
    }
    static String videoId(String url) {
        try {
            URI uri = new URI(url);
            if (!secure(uri) || !"www.youtube.com".equalsIgnoreCase(uri.getHost())
                    || !"/watch".equals(uri.getPath())) return null;
            String id = null;
            if (uri.getRawQuery() == null) return null;
            for (String part : uri.getRawQuery().split("&")) {
                if (part.startsWith("v=")) {
                    if (id != null) return null;
                    id = part.substring(2);
                }
            }
            return validId(id) ? id : null;
        } catch (Exception ignored) { return null; }
    }
    static boolean secure(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
            && uri.getRawUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)
            && uri.getRawFragment() == null;
    }
    static boolean hostIn(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }
    static boolean extractionUrl(String raw) {
        try {
            URI uri = new URI(raw);
            if (!secure(uri)) return false;
            String h = uri.getHost().toLowerCase(Locale.ROOT);
            return hostIn(h,"youtube.com") || hostIn(h,"ytimg.com")
                || h.equals("youtubei.googleapis.com") || h.equals("www.googleapis.com")
                || hostIn(h,"googlevideo.com");
        } catch (Exception ignored) { return false; }
    }
    static boolean captionUrl(String raw) {
        try {
            URI uri = new URI(raw);
            return secure(uri) && hostIn(uri.getHost().toLowerCase(Locale.ROOT), "youtube.com")
                && "/api/timedtext".equals(uri.getPath());
        } catch (Exception ignored) { return false; }
    }
    static boolean thumbnailUrl(String raw) {
        try {
            URI uri = new URI(raw);
            if (!secure(uri)) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return hostIn(host, "ytimg.com") || host.equals("yt3.ggpht.com")
                || host.equals("yt3.googleusercontent.com");
        } catch (Exception ignored) { return false; }
    }
    static boolean mediaUrl(String raw) {
        try {
            URI uri = new URI(raw);
            return secure(uri) && hostIn(uri.getHost().toLowerCase(Locale.ROOT),"googlevideo.com");
        } catch (Exception ignored) { return false; }
    }
}
